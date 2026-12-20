package com.nearo.app.security.update;

import androidx.annotation.NonNull;

import java.security.PublicKey;
import java.util.Collections;
import java.util.Map;

/**
 * Pinned offline publisher public keys for verifying signed update manifests (ADR-0004).
 *
 * <p><strong>Security invariant:</strong> Never embed any private signing key in the app or
 * repository. Until the owner provisions an offline ECDSA P-256 publisher key pair and pins its
 * public key here, {@link #pinnedKeys()} intentionally remains empty so the app honestly reports
 * that no publisher update key is configured rather than trusting an unverified key.
 */
public final class UpdateTrustRoot {

    private UpdateTrustRoot() {
    }

    @NonNull
    public static Map<Integer, PublicKey> pinnedKeys() {
        return Collections.emptyMap();
    }

    public static boolean isConfigured() {
        return !pinnedKeys().isEmpty();
    }
}
