package com.nearo.app.crypto;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import androidx.annotation.NonNull;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Wraps and unwraps local secrets using a non-exportable AES-256-GCM key stored in Android
 * Keystore. Never logs plaintext or key material.
 */
public final class KeyStoreHelper implements KeyWrapper {

    private static final String TAG = "KeyStoreHelper";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String DEFAULT_ALIAS = "nearo_master_wrap_key_v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int KEY_SIZE_BITS = 256;
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private final String keyAlias;

    public KeyStoreHelper() {
        this(DEFAULT_ALIAS);
    }

    public KeyStoreHelper(@NonNull String keyAlias) {
        this.keyAlias = keyAlias;
    }

    @NonNull
    @Override
    public synchronized Outcome<byte[]> wrap(@NonNull byte[] plaintext) {
        try {
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            if (iv == null || iv.length != GCM_IV_BYTES) {
                return Outcome.failure(ErrorCode.CRYPTO_ERROR, "unexpected_iv_length");
            }
            byte[] ciphertext = cipher.doFinal(plaintext);
            ByteBuffer out = ByteBuffer.allocate(1 + iv.length + ciphertext.length);
            out.put((byte) iv.length);
            out.put(iv);
            out.put(ciphertext);
            return Outcome.success(out.array());
        } catch (GeneralSecurityException | RuntimeException e) {
            NLog.e(TAG, "wrap failed: " + e.getClass().getSimpleName());
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "keystore_wrap_failed");
        }
    }

    @NonNull
    @Override
    public synchronized Outcome<byte[]> unwrap(@NonNull byte[] wrappedBlob) {
        if (wrappedBlob.length < 1 + GCM_IV_BYTES + 16) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "wrapped_blob_truncated");
        }
        try {
            int ivLen = wrappedBlob[0] & 0xFF;
            if (ivLen != GCM_IV_BYTES || wrappedBlob.length <= 1 + ivLen + 16) {
                return Outcome.failure(ErrorCode.CRYPTO_ERROR, "wrapped_blob_invalid_iv");
            }
            byte[] iv = new byte[ivLen];
            System.arraycopy(wrappedBlob, 1, iv, 0, ivLen);
            int ctOffset = 1 + ivLen;
            int ctLen = wrappedBlob.length - ctOffset;

            SecretKey key = getExistingKey();
            if (key == null) {
                return Outcome.failure(ErrorCode.CRYPTO_ERROR, "keystore_key_missing");
            }
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plaintext = cipher.doFinal(wrappedBlob, ctOffset, ctLen);
            return Outcome.success(plaintext);
        } catch (GeneralSecurityException | RuntimeException e) {
            NLog.e(TAG, "unwrap failed: " + e.getClass().getSimpleName());
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "keystore_unwrap_failed");
        }
    }

    @Override
    public synchronized void deleteKey() {
        try {
            KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias);
            }
        } catch (Exception e) {
            NLog.w(TAG, "deleteKey failed: " + e.getClass().getSimpleName());
        }
    }

    @NonNull
    private SecretKey getOrCreateKey() throws GeneralSecurityException {
        SecretKey existing = getExistingKey();
        if (existing != null) {
            return existing;
        }
        KeyGenerator generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .setRandomizedEncryptionRequired(true)
                .build();
        generator.init(spec);
        return generator.generateKey();
    }

    private SecretKey getExistingKey() throws GeneralSecurityException {
        try {
            KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
            ks.load(null);
            KeyStore.Entry entry = ks.getEntry(keyAlias, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
            return null;
        } catch (GeneralSecurityException e) {
            throw e;
        } catch (Exception e) {
            throw new GeneralSecurityException("Failed to load AndroidKeyStore", e);
        }
    }
}
