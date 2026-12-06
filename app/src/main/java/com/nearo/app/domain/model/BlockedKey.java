package com.nearo.app.domain.model;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable record of a blocked peer public key.
 */
public final class BlockedKey {

    @NonNull private final byte[] publicKey;
    private final long blockedAt;

    public BlockedKey(@NonNull byte[] publicKey, long blockedAt) {
        this.publicKey = Arrays.copyOf(Objects.requireNonNull(publicKey), publicKey.length);
        this.blockedAt = blockedAt;
    }

    @NonNull
    public byte[] getPublicKey() {
        return Arrays.copyOf(publicKey, publicKey.length);
    }

    public long getBlockedAt() {
        return blockedAt;
    }
}
