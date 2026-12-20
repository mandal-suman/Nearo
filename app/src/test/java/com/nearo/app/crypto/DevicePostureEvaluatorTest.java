package com.nearo.app.crypto;

import android.security.keystore.KeyProperties;

import androidx.annotation.NonNull;

import com.nearo.app.util.Outcome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DevicePostureEvaluatorTest {

    @Test
    public void strongBoxProductionDeviceHasNoWarnings() {
        DeviceSecurityPosture posture = DevicePostureEvaluator.evaluate(
                new DevicePostureEvaluator.Signals(
                        KeySecurityLevel.STRONGBOX,
                        true,
                        false,
                        false,
                        "release-keys",
                        "google/cheetah/cheetah:15/AP2A/123:user/release-keys",
                        "Pixel 7 Pro",
                        "cheetah",
                        "cheetah",
                        false,
                        1_700_000_000_000L));

        assertEquals(KeySecurityLevel.STRONGBOX, posture.getKeySecurityLevel());
        assertTrue(posture.isStrongBoxAvailable());
        assertTrue(posture.isHardwareBacked());
        assertFalse(posture.hasWarnings());
        assertTrue(posture.getRiskSignals().isEmpty());
        assertEquals(1_700_000_000_000L, posture.getEvaluatedAtMs());
    }

    @Test
    public void teeFallbackWithoutStrongBoxIsHardwareBackedWithoutWarning() {
        DeviceSecurityPosture posture = DevicePostureEvaluator.evaluate(
                new DevicePostureEvaluator.Signals(
                        KeySecurityLevel.TRUSTED_ENVIRONMENT,
                        false,
                        false,
                        false,
                        "release-keys",
                        "samsung/a37x/a37x:17/UP1A/1:user/release-keys",
                        "SM-A376E",
                        "a37x",
                        "exynos",
                        false,
                        42L));

        assertEquals(KeySecurityLevel.TRUSTED_ENVIRONMENT, posture.getKeySecurityLevel());
        assertFalse(posture.isStrongBoxAvailable());
        assertTrue(posture.isHardwareBacked());
        assertFalse(posture.hasWarnings());
    }

    @Test
    public void softwareOnlyAndUnknownLevelsEmitDistinctSignals() {
        DeviceSecurityPosture sw = DevicePostureEvaluator.evaluate(
                new DevicePostureEvaluator.Signals(
                        KeySecurityLevel.SOFTWARE,
                        false, false, false,
                        "release-keys", "vendor/prod/dev:14/REL:user/release-keys",
                        "Phone", "prod", "qcom", false, 1L));
        assertFalse(sw.isHardwareBacked());
        assertTrue(sw.hasWarnings());
        assertTrue(sw.getRiskSignals().contains(DeviceRiskSignal.SOFTWARE_ONLY_KEYSTORE));
        assertFalse(sw.getRiskSignals().contains(DeviceRiskSignal.KEY_LEVEL_UNKNOWN));

        DeviceSecurityPosture unknown = DevicePostureEvaluator.evaluate(
                new DevicePostureEvaluator.Signals(
                        KeySecurityLevel.UNKNOWN,
                        true, false, false,
                        "release-keys", "vendor/prod/dev:14/REL:user/release-keys",
                        "Phone", "prod", "qcom", false, 2L));
        assertFalse(unknown.isHardwareBacked());
        assertTrue(unknown.hasWarnings());
        assertTrue(unknown.getRiskSignals().contains(DeviceRiskSignal.KEY_LEVEL_UNKNOWN));
        assertFalse(unknown.getRiskSignals().contains(DeviceRiskSignal.SOFTWARE_ONLY_KEYSTORE));
    }

    @Test
    public void adversarialSignalsAreReportedIndividuallyAndWithoutThrowing() {
        DeviceSecurityPosture posture = DevicePostureEvaluator.evaluate(
                new DevicePostureEvaluator.Signals(
                        KeySecurityLevel.SOFTWARE,
                        false,
                        true,
                        true,
                        "test-keys",
                        "generic/sdk_gphone64_x86_64/emu64xa:14/UE1A/1:userdebug/test-keys",
                        "sdk_gphone64_x86_64",
                        "sdk_gphone64_x86_64",
                        "ranchu",
                        true,
                        99L));

        assertTrue(posture.getRiskSignals().contains(DeviceRiskSignal.SOFTWARE_ONLY_KEYSTORE));
        assertTrue(posture.getRiskSignals().contains(DeviceRiskSignal.DEBUGGER_ATTACHED));
        assertTrue(posture.getRiskSignals().contains(DeviceRiskSignal.DEBUGGABLE_BUILD));
        assertTrue(posture.getRiskSignals().contains(DeviceRiskSignal.TEST_KEYS_BUILD));
        assertTrue(posture.getRiskSignals().contains(DeviceRiskSignal.EMULATOR_INDICATORS));
        assertTrue(posture.getRiskSignals().contains(DeviceRiskSignal.ROOT_BINARY_PRESENT));
    }

    @Test
    public void nullBuildFieldsNeverThrow() {
        DeviceSecurityPosture posture = DevicePostureEvaluator.evaluate(
                new DevicePostureEvaluator.Signals(
                        KeySecurityLevel.TRUSTED_ENVIRONMENT,
                        false, false, false,
                        null, null, null, null, null,
                        false, 0L));
        assertFalse(posture.hasWarnings());
        assertTrue(posture.isHardwareBacked());
    }

    @Test
    public void keyInfoSecurityLevelMappingNeverConflatesLevels() {
        assertEquals(KeySecurityLevel.STRONGBOX,
                KeyStoreHelper.mapKeyInfoSecurityLevel(KeyProperties.SECURITY_LEVEL_STRONGBOX));
        assertEquals(KeySecurityLevel.TRUSTED_ENVIRONMENT,
                KeyStoreHelper.mapKeyInfoSecurityLevel(KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT));
        assertEquals(KeySecurityLevel.SOFTWARE,
                KeyStoreHelper.mapKeyInfoSecurityLevel(KeyProperties.SECURITY_LEVEL_SOFTWARE));
        assertEquals(KeySecurityLevel.UNKNOWN,
                KeyStoreHelper.mapKeyInfoSecurityLevel(KeyProperties.SECURITY_LEVEL_UNKNOWN));
        assertEquals(KeySecurityLevel.UNKNOWN,
                KeyStoreHelper.mapKeyInfoSecurityLevel(KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE));
    }

    @Test
    public void defaultKeyWrapperReportsUnknownSecurityLevel() {
        KeyWrapper wrapper = new KeyWrapper() {
            @NonNull @Override public Outcome<byte[]> wrap(@NonNull byte[] plaintext) {
                return Outcome.success(plaintext);
            }
            @NonNull @Override public Outcome<byte[]> unwrap(@NonNull byte[] wrappedBlob) {
                return Outcome.success(wrappedBlob);
            }
            @Override public void deleteKey() {}
        };
        assertEquals(KeySecurityLevel.UNKNOWN, wrapper.getSecurityLevel());
    }
}
