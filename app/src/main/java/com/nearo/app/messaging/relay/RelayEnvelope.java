package com.nearo.app.messaging.relay;

import androidx.annotation.NonNull;

import com.nearo.app.util.Hex;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable, bounded opaque-ciphertext envelope for opportunistic BLE store-carry-forward relay
 * (ADR-0008). Carries no sender identity, permanent public key, or plaintext message body.
 */
public final class RelayEnvelope {

    public static final byte VERSION_1 = 0x01;
    public static final int ENVELOPE_ID_BYTES = 16;
    public static final int RECIPIENT_TAG_BYTES = 8;
    public static final int MAX_HOPS = 5;
    public static final int MAX_CIPHERTEXT_BYTES = 2048;
    public static final long MAX_TTL_MS = 24L * 60L * 60_000L;

    private final byte version;
    private final byte[] envelopeId;
    private final byte[] recipientTag;
    private final int hopCount;
    private final int maxHops;
    private final long expiresAtMs;
    private final byte[] ciphertext;

    public RelayEnvelope(
            byte version,
            @NonNull byte[] envelopeId,
            @NonNull byte[] recipientTag,
            int hopCount,
            int maxHops,
            long expiresAtMs,
            @NonNull byte[] ciphertext) {
        if (version != VERSION_1) {
            throw new IllegalArgumentException("unsupported relay version");
        }
        if (envelopeId.length != ENVELOPE_ID_BYTES) {
            throw new IllegalArgumentException("envelopeId must be 16 bytes");
        }
        if (recipientTag.length != RECIPIENT_TAG_BYTES) {
            throw new IllegalArgumentException("recipientTag must be 8 bytes");
        }
        if (maxHops < 1 || maxHops > MAX_HOPS) {
            throw new IllegalArgumentException("maxHops out of range");
        }
        if (hopCount < 0 || hopCount > maxHops) {
            throw new IllegalArgumentException("hopCount out of range");
        }
        if (expiresAtMs <= 0L) {
            throw new IllegalArgumentException("expiresAtMs must be positive");
        }
        if (ciphertext.length == 0 || ciphertext.length > MAX_CIPHERTEXT_BYTES) {
            throw new IllegalArgumentException("ciphertext length out of range");
        }
        this.version = version;
        this.envelopeId = Arrays.copyOf(envelopeId, envelopeId.length);
        this.recipientTag = Arrays.copyOf(recipientTag, recipientTag.length);
        this.hopCount = hopCount;
        this.maxHops = maxHops;
        this.expiresAtMs = expiresAtMs;
        this.ciphertext = Arrays.copyOf(ciphertext, ciphertext.length);
    }

    public byte getVersion() {
        return version;
    }

    @NonNull
    public byte[] getEnvelopeId() {
        return Arrays.copyOf(envelopeId, envelopeId.length);
    }

    @NonNull
    public String getEnvelopeIdHex() {
        return Hex.encode(envelopeId);
    }

    @NonNull
    public byte[] getRecipientTag() {
        return Arrays.copyOf(recipientTag, recipientTag.length);
    }

    @NonNull
    public String getRecipientTagHex() {
        return Hex.encode(recipientTag);
    }

    public int getHopCount() {
        return hopCount;
    }

    public int getMaxHops() {
        return maxHops;
    }

    public long getExpiresAtMs() {
        return expiresAtMs;
    }

    @NonNull
    public byte[] getCiphertext() {
        return Arrays.copyOf(ciphertext, ciphertext.length);
    }

    public int getCiphertextLength() {
        return ciphertext.length;
    }

    public boolean isExpired(long nowWallMs) {
        return nowWallMs >= expiresAtMs;
    }

    public boolean canForward() {
        return hopCount < maxHops;
    }

    /**
     * Returns a copy with {@code hopCount + 1} for forwarding to the next hop.
     */
    @NonNull
    public RelayEnvelope withIncrementedHop() {
        if (!canForward()) {
            throw new IllegalStateException("hop limit reached");
        }
        return new RelayEnvelope(
                version,
                envelopeId,
                recipientTag,
                hopCount + 1,
                maxHops,
                expiresAtMs,
                ciphertext);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RelayEnvelope)) return false;
        RelayEnvelope that = (RelayEnvelope) o;
        return version == that.version
                && hopCount == that.hopCount
                && maxHops == that.maxHops
                && expiresAtMs == that.expiresAtMs
                && Arrays.equals(envelopeId, that.envelopeId)
                && Arrays.equals(recipientTag, that.recipientTag)
                && Arrays.equals(ciphertext, that.ciphertext);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(version, hopCount, maxHops, expiresAtMs);
        result = 31 * result + Arrays.hashCode(envelopeId);
        result = 31 * result + Arrays.hashCode(recipientTag);
        result = 31 * result + Arrays.hashCode(ciphertext);
        return result;
    }
}
