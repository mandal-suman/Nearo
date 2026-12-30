package com.nearo.app.data.prefs;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;

import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.shield.ShieldPolicy;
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
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String KEY_HIGHEST_VERIFIED_UPDATE_CODE = "highest_verified_update_code";
    private static final String KEY_SHIELD_ENABLED = "shield_enabled";
    private static final String KEY_SHIELD_PROFANITY_WARN = "shield_profanity_warn";
    private static final String KEY_LAN_DISCOVERY_ENABLED = "lan_discovery_enabled";

    public static final int DEFAULT_SESSION_TIMEOUT_MIN = 10;
    public static final int THEME_SYSTEM = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;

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

    public int getThemeMode() {
        int mode = prefs.getInt(KEY_THEME_MODE, THEME_SYSTEM);
        return (mode >= THEME_SYSTEM && mode <= THEME_DARK) ? mode : THEME_SYSTEM;
    }

    public void setThemeMode(int mode) {
        int clamped = (mode >= THEME_SYSTEM && mode <= THEME_DARK) ? mode : THEME_SYSTEM;
        prefs.edit().putInt(KEY_THEME_MODE, clamped).apply();
    }

    public long getHighestVerifiedUpdateCode() {
        return Math.max(0L, prefs.getLong(KEY_HIGHEST_VERIFIED_UPDATE_CODE, 0L));
    }

    public void updateHighestVerifiedUpdateCode(long versionCode) {
        long current = getHighestVerifiedUpdateCode();
        if (versionCode > current) {
            prefs.edit().putLong(KEY_HIGHEST_VERIFIED_UPDATE_CODE, versionCode).apply();
        }
    }

    public boolean isShieldEnabled() {
        return prefs.getBoolean(KEY_SHIELD_ENABLED, false);
    }

    public void setShieldEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SHIELD_ENABLED, enabled).apply();
    }

    public boolean isShieldProfanityWarnEnabled() {
        return prefs.getBoolean(KEY_SHIELD_PROFANITY_WARN, false);
    }

    public void setShieldProfanityWarnEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SHIELD_PROFANITY_WARN, enabled).apply();
    }

    @NonNull
    public ShieldPolicy getShieldPolicy() {
        if (!isShieldEnabled()) {
            return ShieldPolicy.disabled();
        }
        return isShieldProfanityWarnEnabled()
                ? ShieldPolicy.strictWithProfanityWarn()
                : ShieldPolicy.defaultEnabled();
    }

    public boolean isLanDiscoveryEnabled() {
        return prefs.getBoolean(KEY_LAN_DISCOVERY_ENABLED, false);
    }

    public void setLanDiscoveryEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_LAN_DISCOVERY_ENABLED, enabled).apply();
    }

    public static int toNightMode(int themeMode) {
        switch (themeMode) {
            case THEME_LIGHT:
                return AppCompatDelegate.MODE_NIGHT_NO;
            case THEME_DARK:
                return AppCompatDelegate.MODE_NIGHT_YES;
            case THEME_SYSTEM:
            default:
                return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
    }

    public void wipe() {
        prefs.edit().clear().commit();
    }
}
