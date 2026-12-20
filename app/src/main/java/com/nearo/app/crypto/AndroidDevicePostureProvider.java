package com.nearo.app.crypto;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Debug;

import androidx.annotation.NonNull;

import com.nearo.app.BuildConfig;
import com.nearo.app.util.Clock;

import java.io.File;
import java.util.Objects;

/**
 * Collects local Android Keystore protection metadata and best-effort heuristic risk signals.
 *
 * <p>Requires zero Android permissions, spawns no shell commands, and never logs identifiers or
 * key material. Results are advisory warnings only.
 */
public final class AndroidDevicePostureProvider {

    private static final String[] COMMON_SU_PATHS = {
            "/system/app/Superuser.apk",
            "/sbin/su",
            "/system/bin/su",
            "/system/xbin/su",
            "/data/local/xbin/su",
            "/data/local/bin/su",
            "/system/sd/xbin/su",
            "/system/bin/failsafe/su",
            "/data/local/su",
            "/su/bin/su"
    };

    private final Context appContext;
    private final KeyWrapper keyWrapper;
    private final Clock clock;

    public AndroidDevicePostureProvider(
            @NonNull Context context,
            @NonNull KeyWrapper keyWrapper,
            @NonNull Clock clock) {
        this.appContext = context.getApplicationContext();
        this.keyWrapper = Objects.requireNonNull(keyWrapper);
        this.clock = Objects.requireNonNull(clock);
    }

    @NonNull
    public DeviceSecurityPosture evaluateCurrentPosture() {
        boolean strongBoxAvailable = appContext.getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE);
        DevicePostureEvaluator.Signals signals = new DevicePostureEvaluator.Signals(
                keyWrapper.getSecurityLevel(),
                strongBoxAvailable,
                Debug.isDebuggerConnected(),
                BuildConfig.DEBUG,
                Build.TAGS,
                Build.FINGERPRINT,
                Build.MODEL,
                Build.PRODUCT,
                Build.HARDWARE,
                hasCommonRootBinary(),
                clock.currentTimeMillis());
        return DevicePostureEvaluator.evaluate(signals);
    }

    private static boolean hasCommonRootBinary() {
        for (String path : COMMON_SU_PATHS) {
            if (new File(path).exists()) {
                return true;
            }
        }
        return false;
    }
}
