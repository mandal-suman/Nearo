package com.nearo.app.data.prefs;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.util.Sanitizer;

/**
 * App-private {@link SharedPreferences} store for local profile fields and privacy/session flags.
 */
public final class LocalSettingsStore {

    private static final String PREFS_NAME = "nearo_settings";
    private static final String KEY_DISPLAY_NAME = "display_name";
    private static final String KEY_AVATAR_ID = "avatar_id";
    private static final String KEY_BIO = "bio";
    private static final String KEY_ONBOARDING_COMPLETED = "onboarding_completed";
    private static final String KEY_DISCOVERABLE = "discoverable";
    private static final String KEY_SESSION_TIMEOUT_MIN = "session_timeout_min";

    public static final int DEFAULT_SESSION_TIMEOUT_MIN = 10;

    private final SharedPreferences prefs;

    public LocalSettingsStore(@NonNull Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @NonNull
    public LocalProfile getProfile() {
        String name = prefs.getString(KEY_DISPLAY_NAME, "");
        int avatarId = prefs.getInt(KEY_AVATAR_ID, 0);
        String bio = prefs.getString(KEY_BIO, "");
        boolean completed = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false);
        return new LocalProfile(
                Sanitizer.sanitizeDisplayName(name),
                avatarId,
                Sanitizer.sanitizeBio(bio),
                completed);
    }

    public void saveProfile(
            @NonNull String displayName,
            int avatarId,
            @NonNull String bio,
            boolean onboardingCompleted) {
        prefs.edit()
                .putString(KEY_DISPLAY_NAME, Sanitizer.sanitizeDisplayName(displayName))
                .putInt(KEY_AVATAR_ID, avatarId)
                .putString(KEY_BIO, Sanitizer.sanitizeBio(bio))
                .putBoolean(KEY_ONBOARDING_COMPLETED, onboardingCompleted)
                .commit();
    }

    public boolean isDiscoverable() {
        return prefs.getBoolean(KEY_DISCOVERABLE, false);
    }

    public void setDiscoverable(boolean discoverable) {
        prefs.edit().putBoolean(KEY_DISCOVERABLE, discoverable).apply();
    }

    public int getSessionTimeoutMinutes() {
        return prefs.getInt(KEY_SESSION_TIMEOUT_MIN, DEFAULT_SESSION_TIMEOUT_MIN);
    }

    public void setSessionTimeoutMinutes(int minutes) {
        prefs.edit().putInt(KEY_SESSION_TIMEOUT_MIN, Math.max(1, minutes)).apply();
    }

    public void wipe() {
        prefs.edit().clear().commit();
    }
}
