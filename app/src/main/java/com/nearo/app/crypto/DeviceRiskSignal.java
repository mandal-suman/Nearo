package com.nearo.app.crypto;

/**
 * Best-effort local device-security risk signals.
 *
 * <p>These signals are <strong>heuristics for user awareness only</strong>, not cryptographic proof
 * that a device is compromised or safe. They must not be used to silently lock out legitimate
 * devices, work profiles, or OEM configurations.
 */
public enum DeviceRiskSignal {
    /** Android Keystore reports software-only protection for the wrapping key. */
    SOFTWARE_ONLY_KEYSTORE,
    /** Protection level of the wrapping key could not be verified. */
    KEY_LEVEL_UNKNOWN,
    /** A debugger is currently attached to the process. */
    DEBUGGER_ATTACHED,
    /** The running APK has {@code BuildConfig.DEBUG} enabled. */
    DEBUGGABLE_BUILD,
    /** Platform build tags contain {@code test-keys} rather than release signing tags. */
    TEST_KEYS_BUILD,
    /** Device build properties match common Android emulator signatures. */
    EMULATOR_INDICATORS,
    /** One or more common {@code su} binary paths were observed on disk (heuristic only). */
    ROOT_BINARY_PRESENT
}
