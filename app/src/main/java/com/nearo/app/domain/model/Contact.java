package com.nearo.app.domain.model;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable domain representation of an accepted peer contact.
 */
public final class Contact {

    private final long id;
    @NonNull private final byte[] publicKey;
    @NonNull private final String fingerprint;
    @NonNull private final String displayName;
    private final int avatarId;
    @NonNull private final String bio;
    @NonNull private final TrustState trustState;
    private final boolean blocked;
    private final long createdAt;
    private final long lastConnectedAt;

    public Contact(
            long id,
            @NonNull byte[] publicKey,
            @NonNull String fingerprint,
            @NonNull String displayName,
            int avatarId,
            @NonNull String bio,
            @NonNull TrustState trustState,
            boolean blocked,
            long createdAt,
            long lastConnectedAt) {
        this.id = id;
        this.publicKey = Arrays.copyOf(Objects.requireNonNull(publicKey), publicKey.length);
        this.fingerprint = Objects.requireNonNull(fingerprint);
        this.displayName = Objects.requireNonNull(displayName);
        this.avatarId = avatarId;
        this.bio = Objects.requireNonNull(bio);
        this.trustState = Objects.requireNonNull(trustState);
        this.blocked = blocked;
        this.createdAt = createdAt;
        this.lastConnectedAt = lastConnectedAt;
    }

    public long getId() {
        return id;
    }

    @NonNull
    public byte[] getPublicKey() {
        return Arrays.copyOf(publicKey, publicKey.length);
    }

    @NonNull
    public String getFingerprint() {
        return fingerprint;
    }

    @NonNull
    public String getDisplayName() {
        return displayName;
    }

    public int getAvatarId() {
        return avatarId;
    }

    @NonNull
    public String getBio() {
        return bio;
    }

    @NonNull
    public TrustState getTrustState() {
        return trustState;
    }

    public boolean isBlocked() {
        return blocked;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getLastConnectedAt() {
        return lastConnectedAt;
    }
}
