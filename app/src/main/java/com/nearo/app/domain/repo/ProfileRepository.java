package com.nearo.app.domain.repo;

import androidx.annotation.NonNull;

import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.util.Outcome;

/**
 * Repository for local user profile, identity bootstrap, and full local-data wipe.
 */
public interface ProfileRepository {

    @NonNull
    LocalProfile getProfile();

    @NonNull
    Outcome<LocalProfile> saveProfile(
            @NonNull String displayName,
            int avatarId,
            @NonNull String bio,
            boolean markOnboardingCompleted);

    @NonNull
    Outcome<byte[]> getOrCreatePublicKey();

    @NonNull
    Outcome<byte[]> deleteAllLocalData();
}
