package com.nearo.app.messaging.relay;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Strict big-endian binary codec for {@link RelayEnvelope} (ADR-0008).
 * Rejects unsupported versions, truncation, trailing bytes, out-of-range hops, and oversized
 * ciphertexts with explicit {@link Outcome} errors.
 */
public final class RelayEnvelopeCodec {

    public static final int HEADER_BYTES =
            1 // version
            + RelayEnvelope.ENVELOPE_ID_BYTES
            + RelayEnvelope.RECIPIENT_TAG_BYTES
            + 1 // hopCount
            + 1 // maxHops
            + 8 // expiresAtMs
            + 2; // ciphertextLen

    public static final int MAX_ENCODED_BYTES = HEADER_BYTES + RelayEnvelope.MAX_CIPHERTEXT_BYTES;

    private RelayEnvelopeCodec() {
    }

    @NonNull
    public static byte[] encode(@NonNull RelayEnvelope env) {
        byte[] id = env.getEnvelopeId();
        byte[] tag = env.getRecipientTag();
        byte[] ct = env.getCiphertext();
        ByteBuffer buf = ByteBuffer.allocate(HEADER_BYTES + ct.length).order(ByteOrder.BIG_ENDIAN);
        buf.put(env.getVersion());
        buf.put(id);
        buf.put(tag);
        buf.put((byte) (env.getHopCount() & 0xFF));
        buf.put((byte) (env.getMaxHops() & 0xFF));
        buf.putLong(env.getExpiresAtMs());
        buf.putShort((short) (ct.length & 0xFFFF));
        buf.put(ct);
        return buf.array();
    }

    @NonNull
    public static Outcome<RelayEnvelope> decode(@Nullable byte[] raw) {
        if (raw == null || raw.length < HEADER_BYTES + 1) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "relay_envelope_truncated");
        }
        if (raw.length > MAX_ENCODED_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "relay_envelope_too_large");
        }
        ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        byte version = buf.get();
        if (version != RelayEnvelope.VERSION_1) {
            return Outcome.failure(ErrorCode.UNSUPPORTED_VERSION, "relay_unsupported_version");
        }
        byte[] id = new byte[RelayEnvelope.ENVELOPE_ID_BYTES];
        buf.get(id);
        byte[] tag = new byte[RelayEnvelope.RECIPIENT_TAG_BYTES];
        buf.get(tag);
        int hopCount = buf.get() & 0xFF;
        int maxHops = buf.get() & 0xFF;
        long expiresAtMs = buf.getLong();
        int ctLen = buf.getShort() & 0xFFFF;

        if (maxHops < 1 || maxHops > RelayEnvelope.MAX_HOPS) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "relay_invalid_max_hops");
        }
        if (hopCount > maxHops) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "relay_invalid_hop_count");
        }
        if (expiresAtMs <= 0L) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "relay_invalid_expiry");
        }
        if (ctLen == 0 || ctLen > RelayEnvelope.MAX_CIPHERTEXT_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "relay_invalid_ciphertext_len");
        }
        if (buf.remaining() != ctLen) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "relay_length_mismatch");
        }
        byte[] ct = new byte[ctLen];
        buf.get(ct);
        return Outcome.success(new RelayEnvelope(
                version, id, tag, hopCount, maxHops, expiresAtMs, ct));
    }
}
