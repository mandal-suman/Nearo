package com.nearo.app.crypto;

import androidx.annotation.NonNull;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.io.File;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;

/**
 * Generates, Keystore-wraps, and loads the 32-byte random SQLCipher database passphrase.
 * Never logs or exposes the passphrase outside the caller that opens SQLCipher.
 */
public final class PassphraseManager {

    private static final String TAG = "PassphraseManager";
    public static final int PASSPHRASE_BYTES = 32;

    private final File wrappedPassphraseFile;
    private final KeyWrapper keyWrapper;
    private final SecureRandom secureRandom;

    public PassphraseManager(
            @NonNull File wrappedPassphraseFile,
            @NonNull KeyWrapper keyWrapper) {
        this.wrappedPassphraseFile = Objects.requireNonNull(wrappedPassphraseFile);
        this.keyWrapper = Objects.requireNonNull(keyWrapper);
        this.secureRandom = new SecureRandom();
    }

    /**
     * Loads the wrapped SQLCipher passphrase or generates a fresh 32-byte random passphrase on
     * first database bootstrap. Callers must zero the returned array after passing it to SQLCipher.
     */
    @NonNull
    public synchronized Outcome<byte[]> getOrCreatePassphrase() {
        if (wrappedPassphraseFile.exists() && wrappedPassphraseFile.length() > 0) {
            try {
                byte[] wrapped = IdentityManager.readAllBytes(wrappedPassphraseFile);
                Outcome<byte[]> unwrapped = keyWrapper.unwrap(wrapped);
                if (unwrapped.isFailure()) {
                    return unwrapped;
                }
                byte[] pass = unwrapped.requireValue();
                if (pass == null || pass.length != PASSPHRASE_BYTES) {
                    if (pass != null) {
                        Arrays.fill(pass, (byte) 0);
                    }
                    return Outcome.failure(ErrorCode.CRYPTO_ERROR, "invalid_passphrase_length");
                }
                return Outcome.success(pass);
            } catch (IOException e) {
                NLog.e(TAG, "Failed reading wrapped DB passphrase");
                return Outcome.failure(ErrorCode.STORAGE_ERROR, "passphrase_read_failed");
            }
        }

        byte[] fresh = new byte[PASSPHRASE_BYTES];
        secureRandom.nextBytes(fresh);
        Outcome<byte[]> wrapped = keyWrapper.wrap(fresh);
        if (wrapped.isFailure()) {
            Arrays.fill(fresh, (byte) 0);
            return Outcome.failure(wrapped.getError(), wrapped.getMessage());
        }
        try {
            IdentityManager.writeAtomically(wrappedPassphraseFile, wrapped.requireValue());
            return Outcome.success(fresh);
        } catch (IOException e) {
            Arrays.fill(fresh, (byte) 0);
            NLog.e(TAG, "Failed writing wrapped DB passphrase");
            return Outcome.failure(ErrorCode.STORAGE_ERROR, "passphrase_write_failed");
        }
    }

    public synchronized void wipe() {
        if (wrappedPassphraseFile.exists() && !wrappedPassphraseFile.delete()) {
            NLog.w(TAG, "Could not delete wrapped DB passphrase file");
        }
    }
}
