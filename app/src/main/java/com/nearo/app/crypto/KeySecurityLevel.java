package com.nearo.app.crypto;

/**
 * Reported protection level for Nearo's Android Keystore wrapping key.
 *
 * <p>Software, TEE, and StrongBox protection are intentionally kept distinct so callers and UI
 * never overstate local key assurance.
 */
public enum KeySecurityLevel {
    /** Protection level could not be determined (e.g., key not yet generated or unsupported API). */
    UNKNOWN,
    /** Key material is protected in software only (not hardware-backed). */
    SOFTWARE,
    /** Key material is protected in a Trusted Execution Environment (TEE) or secure hardware. */
    TRUSTED_ENVIRONMENT,
    /** Key material is protected in a dedicated StrongBox Keymaster / Secure Element. */
    STRONGBOX;

    public boolean isHardwareBacked() {
        return this == TRUSTED_ENVIRONMENT || this == STRONGBOX;
    }
}
