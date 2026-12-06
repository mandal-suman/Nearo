package com.nearo.app.crypto;

import androidx.annotation.NonNull;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;
import com.southernstorm.noise.protocol.DHState;
import com.southernstorm.noise.protocol.HandshakeState;
import com.southernstorm.noise.protocol.Noise;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Objects;

/**
 * Manages the device's long-term X25519 static identity key pair.
 *
 * <p>The 32-byte private key is generated via the Noise library ({@code 25519}) and persisted only
 * in Keystore-wrapped form inside app-private storage (never in Room, never in shared storage,
 * never logged). Temporary plaintext key buffers are zeroed immediately after use.
 */
public final class IdentityManager {

    private static final String TAG = "IdentityManager";
    private static final String DH_ALGORITHM = "25519";
    public static final int KEY_LENGTH_BYTES = 32;

    private final File wrappedKeyFile;
    private final KeyWrapper keyWrapper;

    public IdentityManager(@NonNull File wrappedKeyFile, @NonNull KeyWrapper keyWrapper) {
        this.wrappedKeyFile = Objects.requireNonNull(wrappedKeyFile, "wrappedKeyFile must not be null");
        this.keyWrapper = Objects.requireNonNull(keyWrapper, "keyWrapper must not be null");
    }

    public synchronized boolean hasIdentity() {
        return wrappedKeyFile.exists() && wrappedKeyFile.length() > 0;
    }

    /**
     * Loads the existing X25519 public key, or generates and wraps a new key pair on first launch.
     */
    @NonNull
    public synchronized Outcome<byte[]> getOrCreatePublicKey() {
        DHState dh = null;
        byte[] priv = null;
        try {
            dh = Noise.createDH(DH_ALGORITHM);
            if (hasIdentity()) {
                Outcome<byte[]> unwrapped = readAndUnwrapPrivateKey();
                if (unwrapped.isFailure()) {
                    return Outcome.failure(unwrapped.getError(), unwrapped.getMessage());
                }
                priv = unwrapped.requireValue();
                dh.setPrivateKey(priv, 0);
            } else {
                dh.generateKeyPair();
                priv = new byte[dh.getPrivateKeyLength()];
                dh.getPrivateKey(priv, 0);
                Outcome<Void> writeOutcome = wrapAndWritePrivateKey(priv);
                if (writeOutcome.isFailure()) {
                    return Outcome.failure(writeOutcome.getError(), writeOutcome.getMessage());
                }
            }
            byte[] pub = new byte[dh.getPublicKeyLength()];
            dh.getPublicKey(pub, 0);
            return Outcome.success(pub);
        } catch (NoSuchAlgorithmException e) {
            NLog.e(TAG, "X25519 unavailable");
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "x25519_unavailable");
        } finally {
            if (priv != null) {
                Arrays.fill(priv, (byte) 0);
            }
            if (dh != null) {
                dh.destroy();
            }
        }
    }

    /**
     * Populates a Noise {@link HandshakeState}'s local static key pair directly from wrapped storage
     * without returning private key bytes to callers.
     */
    @NonNull
    public synchronized Outcome<Void> populateLocalKeyPair(@NonNull HandshakeState state) {
        Objects.requireNonNull(state, "state must not be null");
        byte[] priv = null;
        try {
            if (!hasIdentity()) {
                Outcome<byte[]> created = getOrCreatePublicKey();
                if (created.isFailure()) {
                    return Outcome.failure(created.getError(), created.getMessage());
                }
            }
            Outcome<byte[]> unwrapped = readAndUnwrapPrivateKey();
            if (unwrapped.isFailure()) {
                return Outcome.failure(unwrapped.getError(), unwrapped.getMessage());
            }
            priv = unwrapped.requireValue();
            state.getLocalKeyPair().setPrivateKey(priv, 0);
            return Outcome.success(null);
        } finally {
            if (priv != null) {
                Arrays.fill(priv, (byte) 0);
            }
        }
    }

    /**
     * Deletes the stored identity key (and wrapping key) and generates a fresh identity.
     */
    @NonNull
    public synchronized Outcome<byte[]> wipeAndRegenerate() {
        deleteFileQuietly(wrappedKeyFile);
        keyWrapper.deleteKey();
        return getOrCreatePublicKey();
    }

    /**
     * Deletes only the wrapped identity file without regenerating.
     */
    public synchronized void wipe() {
        deleteFileQuietly(wrappedKeyFile);
    }

    @NonNull
    private Outcome<byte[]> readAndUnwrapPrivateKey() {
        byte[] wrapped;
        try {
            wrapped = readAllBytes(wrappedKeyFile);
        } catch (IOException e) {
            NLog.e(TAG, "Failed reading wrapped identity file");
            return Outcome.failure(ErrorCode.STORAGE_ERROR, "identity_read_failed");
        }
        Outcome<byte[]> unwrapped = keyWrapper.unwrap(wrapped);
        if (unwrapped.isFailure()) {
            return unwrapped;
        }
        byte[] priv = unwrapped.requireValue();
        if (priv == null || priv.length != KEY_LENGTH_BYTES) {
            if (priv != null) {
                Arrays.fill(priv, (byte) 0);
            }
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "identity_invalid_length");
        }
        return Outcome.success(priv);
    }

    @NonNull
    private Outcome<Void> wrapAndWritePrivateKey(@NonNull byte[] priv) {
        Outcome<byte[]> wrapped = keyWrapper.wrap(priv);
        if (wrapped.isFailure()) {
            return Outcome.failure(wrapped.getError(), wrapped.getMessage());
        }
        byte[] blob = wrapped.requireValue();
        try {
            writeAtomically(wrappedKeyFile, blob);
            return Outcome.success(null);
        } catch (IOException e) {
            NLog.e(TAG, "Failed writing wrapped identity file");
            return Outcome.failure(ErrorCode.STORAGE_ERROR, "identity_write_failed");
        }
    }

    @NonNull
    static byte[] readAllBytes(@NonNull File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[256];
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
            }
            return out.toByteArray();
        }
    }

    static void writeAtomically(@NonNull File target, @NonNull byte[] data) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Failed to create directory");
        }
        File tmp = new File(parent, target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp, false)) {
            out.write(data);
            out.getFD().sync();
        }
        if (target.exists() && !target.delete()) {
            throw new IOException("Failed to replace existing file");
        }
        if (!tmp.renameTo(target)) {
            throw new IOException("Failed to rename temp file");
        }
    }

    private static void deleteFileQuietly(@NonNull File file) {
        if (file.exists() && !file.delete()) {
            NLog.w(TAG, "Could not delete key file");
        }
    }
}
