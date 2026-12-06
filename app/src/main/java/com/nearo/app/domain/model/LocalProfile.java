package com.nearo.app.domain.model;

import androidx.annotation.NonNull;

import java.util.Objects;

/**
 * Immutable local user profile persisted in app-private settings.
 */
public final class LocalProfile {

    @NonNull private final String displayName;
    private final int avatarId;
    @NonNull private final String bio;
    private final boolean onboardingCompleted;

    public LocalProfile(
            @NonNull String displayName,
            int avatarId,
            @NonNull String bio,
            boolean onboardingCompleted) {
        this.displayName = Objects.requireNonNull(displayName);
        this.avatarId = avatarId;
        this.bio = Objects.requireNonNull(bio);
        this.onboardingCompleted = onboardingCompleted;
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

    public boolean isOnboardingCompleted() {
        return onboardingCompleted;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LocalProfile)) return false;
        LocalProfile that = (LocalProfile) o;
        return avatarId == that.avatarId
                && onboardingCompleted == that.onboardingCompleted
                && displayName.equals(that.displayName)
                && bio.equals(that.bio);
    }

    @Override
    public int hashCode() {
        return Objects.hash(displayName, avatarId, bio, onboardingCompleted);
    }
}
