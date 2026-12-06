package com.nearo.app.util;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.BuildConfig;

/**
 * Debug-only logging wrapper. All methods are no-ops in release builds ({@link BuildConfig#DEBUG}
 * is {@code false}). Never pass private keys, session keys, passphrases, plaintext messages,
 * raw frames, or profile text to this logger.
 */
public final class NLog {

    private static final String TAG_PREFIX = "Nearo/";

    private NLog() {
    }

    public static void v(@NonNull String tag, @NonNull String message) {
        if (BuildConfig.DEBUG) {
            Log.v(TAG_PREFIX + tag, message);
        }
    }

    public static void d(@NonNull String tag, @NonNull String message) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG_PREFIX + tag, message);
        }
    }

    public static void i(@NonNull String tag, @NonNull String message) {
        if (BuildConfig.DEBUG) {
            Log.i(TAG_PREFIX + tag, message);
        }
    }

    public static void w(@NonNull String tag, @NonNull String message) {
        if (BuildConfig.DEBUG) {
            Log.w(TAG_PREFIX + tag, message);
        }
    }

    public static void w(@NonNull String tag, @NonNull String message, @Nullable Throwable error) {
        if (BuildConfig.DEBUG) {
            Log.w(TAG_PREFIX + tag, message, error);
        }
    }

    public static void e(@NonNull String tag, @NonNull String message) {
        if (BuildConfig.DEBUG) {
            Log.e(TAG_PREFIX + tag, message);
        }
    }

    public static void e(@NonNull String tag, @NonNull String message, @Nullable Throwable error) {
        if (BuildConfig.DEBUG) {
            Log.e(TAG_PREFIX + tag, message, error);
        }
    }
}
