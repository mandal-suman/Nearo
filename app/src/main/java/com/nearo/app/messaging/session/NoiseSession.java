package com.nearo.app.messaging.session;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.messaging.frame.Frame;
import com.nearo.app.messaging.frame.FrameCodec;
import com.nearo.app.messaging.frame.FrameType;
import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;
import com.southernstorm.noise.protocol.CipherState;
import com.southernstorm.noise.protocol.CipherStatePair;
import com.southernstorm.noise.protocol.DHState;
import com.southernstorm.noise.protocol.HandshakeState;

import java.nio.ByteBuffer;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Objects;

import javax.crypto.BadPaddingException;
import javax.crypto.ShortBufferException;

/**
 * Manages a single {@code Noise_XX_25519_ChaChaPoly_BLAKE2s} handshake and subsequent AEAD
 * transport framing ({@code docs/protocol.md} §4.3, §6).
 *
 * <p>All methods must be called from a single thread ({@code nearo-msg}) and {@link #destroy()}
 * must be called when the link closes.
 */
public final class NoiseSession {

    public interface LocalKeyProvider {
        @NonNull
        Outcome<Void> populateLocalKeyPair(@NonNull HandshakeState state);
    }

    public static final class HandshakeStepResult {
        @Nullable private final byte[] outboundHandshakePayload;
        private final boolean complete;

        public HandshakeStepResult(@Nullable byte[] outboundHandshakePayload, boolean complete) {
            this.outboundHandshakePayload = outboundHandshakePayload;
            this.complete = complete;
        }

        @Nullable
        public byte[] getOutboundHandshakePayload() {
            return outboundHandshakePayload == null
                    ? null
                    : Arrays.copyOf(outboundHandshakePayload, outboundHandshakePayload.length);
        }

        public boolean isComplete() {
            return complete;
        }
    }

    private static final int NOISE_TAG_BYTES = 16;
    private static final int MAX_HANDSHAKE_BUF_BYTES = 256;

    private final boolean initiator;
    @Nullable private HandshakeState handshakeState;
    @Nullable private CipherStatePair cipherPair;
    @Nullable private byte[] remotePublicKey;
    private boolean destroyed = false;

    private NoiseSession(boolean initiator, @NonNull HandshakeState handshakeState) {
        this.initiator = initiator;
        this.handshakeState = handshakeState;
    }

    @NonNull
    public static Outcome<NoiseSession> create(
            boolean initiator,
            @NonNull LocalKeyProvider keyProvider) {
        Objects.requireNonNull(keyProvider);
        HandshakeState hs = null;
        try {
            hs = new HandshakeState(
                    ProtocolConstants.NOISE_PATTERN,
                    initiator ? HandshakeState.INITIATOR : HandshakeState.RESPONDER);
            Outcome<Void> keyOutcome = keyProvider.populateLocalKeyPair(hs);
            if (keyOutcome.isFailure()) {
                hs.destroy();
                return Outcome.failure(keyOutcome.getError(), keyOutcome.getMessage());
            }
            byte[] prologue = buildPrologue();
            hs.setPrologue(prologue, 0, prologue.length);
            hs.start();
            return Outcome.success(new NoiseSession(initiator, hs));
        } catch (NoSuchAlgorithmException | RuntimeException e) {
            if (hs != null) {
                hs.destroy();
            }
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "noise_init_failed");
        }
    }

    @NonNull
    public static byte[] buildPrologue() {
        ByteBuffer buf = ByteBuffer.allocate(ProtocolConstants.NOISE_PROLOGUE_PREFIX.length + 16);
        buf.put(ProtocolConstants.NOISE_PROLOGUE_PREFIX);
        buf.putLong(ProtocolConstants.SERVICE_UUID.getMostSignificantBits());
        buf.putLong(ProtocolConstants.SERVICE_UUID.getLeastSignificantBits());
        return buf.array();
    }

    public boolean isInitiator() {
        return initiator;
    }

    public boolean isEstablished() {
        return !destroyed && cipherPair != null;
    }

    @Nullable
    public byte[] getRemotePublicKey() {
        return remotePublicKey == null
                ? null
                : Arrays.copyOf(remotePublicKey, remotePublicKey.length);
    }

    /**
     * Generates the initial handshake message when acting as initiator.
     */
    @NonNull
    public Outcome<byte[]> writeInitialMessage() {
        if (destroyed || handshakeState == null || cipherPair != null) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "invalid_handshake_state");
        }
        if (handshakeState.getAction() != HandshakeState.WRITE_MESSAGE) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "expected_write_action");
        }
        return writeNextHandshakeBytes();
    }

    /**
     * Processes one inbound {@link FrameType#HANDSHAKE} payload and optionally produces the next
     * outbound handshake payload and/or transitions into transport mode.
     */
    @NonNull
    public Outcome<HandshakeStepResult> onInboundHandshake(@Nullable byte[] inboundPayload) {
        if (destroyed || handshakeState == null || cipherPair != null) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "handshake_already_finished");
        }
        if (inboundPayload == null || inboundPayload.length == 0
                || inboundPayload.length > MAX_HANDSHAKE_BUF_BYTES) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "invalid_handshake_length");
        }
        if (handshakeState.getAction() != HandshakeState.READ_MESSAGE) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "unexpected_handshake_message");
        }

        byte[] ignoredPayload = new byte[MAX_HANDSHAKE_BUF_BYTES];
        try {
            int payloadLen = handshakeState.readMessage(
                    inboundPayload, 0, inboundPayload.length, ignoredPayload, 0);
            if (payloadLen != 0) {
                // v1 specifies empty handshake payloads.
                return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "non_empty_handshake_payload");
            }
        } catch (BadPaddingException | ShortBufferException | RuntimeException e) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "handshake_read_failed");
        } finally {
            Arrays.fill(ignoredPayload, (byte) 0);
        }

        byte[] outbound = null;
        if (handshakeState.getAction() == HandshakeState.WRITE_MESSAGE) {
            Outcome<byte[]> writeOutcome = writeNextHandshakeBytes();
            if (writeOutcome.isFailure()) {
                return Outcome.failure(writeOutcome.getError(), writeOutcome.getMessage());
            }
            outbound = writeOutcome.requireValue();
        }

        if (handshakeState.getAction() == HandshakeState.SPLIT) {
            Outcome<Void> splitOutcome = finishSplit();
            if (splitOutcome.isFailure()) {
                return Outcome.failure(splitOutcome.getError(), splitOutcome.getMessage());
            }
            return Outcome.success(new HandshakeStepResult(outbound, true));
        }

        if (handshakeState.getAction() == HandshakeState.FAILED) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "noise_state_failed");
        }
        return Outcome.success(new HandshakeStepResult(outbound, false));
    }

    /**
     * Encrypts and frames a post-handshake payload using the 4-byte frame header as AEAD
     * associated data.
     */
    @NonNull
    public Outcome<byte[]> sealFrame(@NonNull FrameType type, @NonNull byte[] plaintextPayload) {
        if (destroyed || cipherPair == null) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "session_not_established");
        }
        if (type == FrameType.HANDSHAKE) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "cannot_seal_handshake");
        }
        int ctLen = plaintextPayload.length + NOISE_TAG_BYTES;
        if (ctLen > ProtocolConstants.MAX_PAYLOAD_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "sealed_frame_too_large");
        }
        byte[] header = new byte[]{
                ProtocolConstants.PROTOCOL_VERSION,
                type.getCode(),
                (byte) ((ctLen >>> 8) & 0xFF),
                (byte) (ctLen & 0xFF)
        };
        byte[] out = new byte[ProtocolConstants.FRAME_HEADER_BYTES + ctLen];
        System.arraycopy(header, 0, out, 0, ProtocolConstants.FRAME_HEADER_BYTES);
        try {
            CipherState sender = cipherPair.getSender();
            int written = sender.encryptWithAd(
                    header,
                    plaintextPayload,
                    0,
                    out,
                    ProtocolConstants.FRAME_HEADER_BYTES,
                    plaintextPayload.length);
            if (written != ctLen) {
                return Outcome.failure(ErrorCode.CRYPTO_ERROR, "unexpected_ciphertext_len");
            }
            return Outcome.success(out);
        } catch (ShortBufferException | RuntimeException e) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "aead_encrypt_failed");
        }
    }

    /**
     * Validates an inbound encoded frame, rejects unauthenticated or invalid types, and decrypts
     * the payload using the 4-byte frame header as AEAD associated data.
     */
    @NonNull
    public Outcome<Frame> openFrame(@Nullable byte[] rawFrameBytes) {
        if (destroyed || cipherPair == null) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "session_not_established");
        }
        Outcome<Frame> decoded = FrameCodec.decode(rawFrameBytes);
        if (decoded.isFailure()) {
            return decoded;
        }
        Frame outer = decoded.requireValue();
        if (outer.getType() == FrameType.HANDSHAKE) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "unexpected_handshake_post_split");
        }
        byte[] encrypted = outer.getPayload();
        if (encrypted.length < NOISE_TAG_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "ciphertext_too_short");
        }
        byte[] header = Arrays.copyOf(rawFrameBytes, ProtocolConstants.FRAME_HEADER_BYTES);
        byte[] plaintext = new byte[encrypted.length - NOISE_TAG_BYTES];
        try {
            CipherState receiver = cipherPair.getReceiver();
            int ptLen = receiver.decryptWithAd(
                    header, encrypted, 0, plaintext, 0, encrypted.length);
            byte[] exact = ptLen == plaintext.length
                    ? plaintext
                    : Arrays.copyOf(plaintext, ptLen);
            return Outcome.success(new Frame(outer.getVersion(), outer.getType(), exact));
        } catch (BadPaddingException | ShortBufferException | RuntimeException e) {
            Arrays.fill(plaintext, (byte) 0);
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "aead_auth_failed");
        }
    }

    public void destroy() {
        if (destroyed) {
            return;
        }
        destroyed = true;
        if (handshakeState != null) {
            handshakeState.destroy();
            handshakeState = null;
        }
        if (cipherPair != null) {
            cipherPair.destroy();
            cipherPair = null;
        }
    }

    @NonNull
    private Outcome<byte[]> writeNextHandshakeBytes() {
        if (handshakeState == null) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "missing_handshake_state");
        }
        byte[] out = new byte[MAX_HANDSHAKE_BUF_BYTES];
        try {
            int len = handshakeState.writeMessage(out, 0, null, 0, 0);
            return Outcome.success(Arrays.copyOf(out, len));
        } catch (ShortBufferException | RuntimeException e) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "handshake_write_failed");
        }
    }

    @NonNull
    private Outcome<Void> finishSplit() {
        if (handshakeState == null) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "missing_handshake_state");
        }
        DHState remote = handshakeState.getRemotePublicKey();
        if (remote == null || !remote.hasPublicKey() || remote.isNullPublicKey()) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "missing_remote_static_key");
        }
        byte[] pub = new byte[remote.getPublicKeyLength()];
        remote.getPublicKey(pub, 0);
        if (pub.length != ProtocolConstants.PUBLIC_KEY_BYTES) {
            return Outcome.failure(ErrorCode.HANDSHAKE_FAILED, "invalid_remote_key_length");
        }
        this.remotePublicKey = pub;
        this.cipherPair = handshakeState.split();
        handshakeState.destroy();
        handshakeState = null;
        return Outcome.success(null);
    }
}
