package com.nearo.app.crypto;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;

/**
 * Pure-Java evaluator converting raw platform observations into a {@link DeviceSecurityPosture}.
 *
 * <p>All outputs are advisory risk signals; this evaluator never throws or blocks legitimate users.
 */
public final class DevicePostureEvaluator {

    public static final class Signals {
        @NonNull private final KeySecurityLevel keySecurityLevel;
        private final boolean strongBoxAvailable;
        private final boolean debuggerAttached;
        private final boolean debuggableBuild;
        @Nullable private final String buildTags;
        @Nullable private final String buildFingerprint;
        @Nullable private final String buildModel;
        @Nullable private final String buildProduct;
        @Nullable private final String buildHardware;
        private final boolean rootBinaryPresent;
        private final long evaluatedAtMs;

        public Signals(
                @NonNull KeySecurityLevel keySecurityLevel,
                boolean strongBoxAvailable,
                boolean debuggerAttached,
                boolean debuggableBuild,
                @Nullable String buildTags,
                @Nullable String buildFingerprint,
                @Nullable String buildModel,
                @Nullable String buildProduct,
                @Nullable String buildHardware,
                boolean rootBinaryPresent,
                long evaluatedAtMs) {
            this.keySecurityLevel = Objects.requireNonNull(keySecurityLevel);
            this.strongBoxAvailable = strongBoxAvailable;
            this.debuggerAttached = debuggerAttached;
            this.debuggableBuild = debuggableBuild;
            this.buildTags = buildTags;
            this.buildFingerprint = buildFingerprint;
            this.buildModel = buildModel;
            this.buildProduct = buildProduct;
            this.buildHardware = buildHardware;
            this.rootBinaryPresent = rootBinaryPresent;
            this.evaluatedAtMs = evaluatedAtMs;
        }
    }

    private DevicePostureEvaluator() {
    }

    @NonNull
    public static DeviceSecurityPosture evaluate(@NonNull Signals signals) {
        Objects.requireNonNull(signals);
        EnumSet<DeviceRiskSignal> risks = EnumSet.noneOf(DeviceRiskSignal.class);

        if (signals.keySecurityLevel == KeySecurityLevel.SOFTWARE) {
            risks.add(DeviceRiskSignal.SOFTWARE_ONLY_KEYSTORE);
        } else if (signals.keySecurityLevel == KeySecurityLevel.UNKNOWN) {
            risks.add(DeviceRiskSignal.KEY_LEVEL_UNKNOWN);
        }

        if (signals.debuggerAttached) {
            risks.add(DeviceRiskSignal.DEBUGGER_ATTACHED);
        }
        if (signals.debuggableBuild) {
            risks.add(DeviceRiskSignal.DEBUGGABLE_BUILD);
        }
        if (containsIgnoreCase(signals.buildTags, "test-keys")) {
            risks.add(DeviceRiskSignal.TEST_KEYS_BUILD);
        }
        if (hasEmulatorIndicators(
                signals.buildFingerprint,
                signals.buildModel,
                signals.buildProduct,
                signals.buildHardware)) {
            risks.add(DeviceRiskSignal.EMULATOR_INDICATORS);
        }
        if (signals.rootBinaryPresent) {
            risks.add(DeviceRiskSignal.ROOT_BINARY_PRESENT);
        }

        return new DeviceSecurityPosture(
                signals.keySecurityLevel,
                signals.strongBoxAvailable,
                risks,
                signals.evaluatedAtMs);
    }

    static boolean hasEmulatorIndicators(
            @Nullable String fingerprint,
            @Nullable String model,
            @Nullable String product,
            @Nullable String hardware) {
        return startsWithIgnoreCase(fingerprint, "generic")
                || containsIgnoreCase(fingerprint, "unknown")
                || containsIgnoreCase(model, "google_sdk")
                || containsIgnoreCase(model, "emulator")
                || containsIgnoreCase(model, "android sdk built for")
                || containsIgnoreCase(product, "sdk_gphone")
                || containsIgnoreCase(product, "vbox86p")
                || containsIgnoreCase(product, "emulator")
                || containsIgnoreCase(hardware, "goldfish")
                || containsIgnoreCase(hardware, "ranchu");
    }

    private static boolean containsIgnoreCase(@Nullable String value, @NonNull String needle) {
        return value != null && value.toLowerCase(Locale.US).contains(needle);
    }

    private static boolean startsWithIgnoreCase(@Nullable String value, @NonNull String prefix) {
        return value != null && value.toLowerCase(Locale.US).startsWith(prefix);
    }
}
