package com.nearo.app.ui.onboarding;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.domain.repo.ProfileRepository;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Executors;
import com.nearo.app.util.Outcome;
import com.nearo.app.util.Sanitizer;

import java.util.Objects;

/**
 * Shared ViewModel for onboarding and Phase 2 local-identity state.
 * Holds no {@code Context} or {@code View} references.
 */
public final class OnboardingViewModel extends ViewModel {

    public static final class HomeSummary {
        @NonNull public final LocalProfile profile;
        @NonNull public final String safetyNumber;

        public HomeSummary(@NonNull LocalProfile profile, @NonNull String safetyNumber) {
            this.profile = profile;
            this.safetyNumber = safetyNumber;
        }
    }

    private final ProfileRepository profileRepository;
    private final Executors executors;

    private String draftDisplayName;
    private int draftAvatarId;
    private String draftBio;

    private final MutableLiveData<Boolean> saving = new MutableLiveData<>(false);
    private final MutableLiveData<Outcome<LocalProfile>> saveResult = new MutableLiveData<>();
    private final MutableLiveData<Outcome<HomeSummary>> homeSummary = new MutableLiveData<>();

    public OnboardingViewModel(
            @NonNull ProfileRepository profileRepository,
            @NonNull Executors executors) {
        this.profileRepository = Objects.requireNonNull(profileRepository);
        this.executors = Objects.requireNonNull(executors);

        LocalProfile existing = profileRepository.getProfile();
        this.draftDisplayName = existing.getDisplayName();
        this.draftAvatarId = existing.getAvatarId();
        this.draftBio = existing.getBio();
    }

    public boolean isOnboardingCompleted() {
        return profileRepository.getProfile().isOnboardingCompleted();
    }

    @NonNull
    public String getDraftDisplayName() {
        return draftDisplayName;
    }

    public void setDraftDisplayName(@NonNull String displayName) {
        this.draftDisplayName = displayName;
    }

    public int getDraftAvatarId() {
        return draftAvatarId;
    }

    public void setDraftAvatarId(int avatarId) {
        this.draftAvatarId = avatarId;
    }

    @NonNull
    public String getDraftBio() {
        return draftBio;
    }

    public void setDraftBio(@NonNull String bio) {
        this.draftBio = bio;
    }

    @NonNull
    public LiveData<Boolean> getSaving() {
        return saving;
    }

    @NonNull
    public LiveData<Outcome<LocalProfile>> getSaveResult() {
        return saveResult;
    }

    public void clearSaveResult() {
        saveResult.setValue(null);
    }

    public void syncDraftFromSavedProfile() {
        LocalProfile existing = profileRepository.getProfile();
        this.draftDisplayName = existing.getDisplayName();
        this.draftAvatarId = existing.getAvatarId();
        this.draftBio = existing.getBio();
    }

    public void resetAfterWipe() {
        this.draftDisplayName = "";
        this.draftAvatarId = 0;
        this.draftBio = "";
        saveResult.setValue(null);
        homeSummary.setValue(null);
    }

    @NonNull
    public LiveData<Outcome<HomeSummary>> getHomeSummary() {
        return homeSummary;
    }

    public void saveProfile(
            @NonNull String rawDisplayName,
            int avatarId,
            @NonNull String rawBio) {
        this.draftDisplayName = rawDisplayName;
        this.draftAvatarId = avatarId;
        this.draftBio = rawBio;

        String cleanName = Sanitizer.sanitizeDisplayName(rawDisplayName);
        if (cleanName.isEmpty()) {
            saveResult.setValue(Outcome.failure(ErrorCode.INVALID_INPUT, "empty_display_name"));
            return;
        }
        String cleanBio = Sanitizer.sanitizeBio(rawBio);

        saving.setValue(true);
        executors.db().execute(() -> {
            Outcome<LocalProfile> outcome = profileRepository.saveProfile(
                    cleanName, avatarId, cleanBio, true);
            saving.postValue(false);
            saveResult.postValue(outcome);
        });
    }

    public void loadHomeSummary() {
        executors.db().execute(() -> {
            LocalProfile profile = profileRepository.getProfile();
            Outcome<byte[]> pubOutcome = profileRepository.getOrCreatePublicKey();
            if (pubOutcome.isFailure()) {
                homeSummary.postValue(Outcome.failure(
                        pubOutcome.getError(), pubOutcome.getMessage()));
                return;
            }
            String safetyNumber = Fingerprint.safetyNumber(pubOutcome.requireValue());
            homeSummary.postValue(Outcome.success(new HomeSummary(profile, safetyNumber)));
        });
    }

    public static final class Factory implements ViewModelProvider.Factory {
        private final ProfileRepository profileRepository;
        private final Executors executors;

        public Factory(
                @NonNull ProfileRepository profileRepository,
                @NonNull Executors executors) {
            this.profileRepository = profileRepository;
            this.executors = executors;
        }

        @SuppressWarnings("unchecked")
        @NonNull
        @Override
        public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
            if (modelClass.isAssignableFrom(OnboardingViewModel.class)) {
                return (T) new OnboardingViewModel(profileRepository, executors);
            }
            throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
        }
    }
}
