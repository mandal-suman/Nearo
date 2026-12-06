package com.nearo.app.crypto;

import androidx.annotation.NonNull;

import com.nearo.app.util.Outcome;

/**
 * Abstraction for wrapping and unwrapping sensitive key material (identity private key and DB
 * passphrase) so crypto/storage managers can be tested both on the JVM and against Android Keystore.
 */
public interface KeyWrapper {

    @NonNull
    Outcome<byte[]> wrap(@NonNull byte[] plaintext);

    @NonNull
    Outcome<byte[]> unwrap(@NonNull byte[] wrappedBlob);

    void deleteKey();
}
