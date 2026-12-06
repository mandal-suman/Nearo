package com.nearo.app.crypto;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;
import com.nearo.app.util.Sanitizer;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;

/**
 * Deterministic key fingerprint (safety number) and QR verification payload formatting.
 * Pure Java so all verification tests run on the JVM.
 */
public final class Fingerprint {

    private static final byte[] DOMAIN =
            "Nearo/fingerprint/v1".getBytes(StandardCharsets.US_ASCII);
    private static final String QR_PREFIX = "NEARO";
    private static final int SAFETY_GROUPS = 8;
    private static final int GROUP_MOD = 100_000;

    public static final class QrPayload {
        private final byte version;
        @NonNull private final byte[] publicKey;
        @NonNull private final String displayName;

        public QrPayload(byte version, @NonNull byte[] publicKey, @NonNull String displayName) {
            if (publicKey.length != ProtocolConstants.PUBLIC_KEY_BYTES) {
                throw new IllegalArgumentException("publicKey must be 32 bytes");
            }
            this.version = version;
            this.publicKey = Arrays.copyOf(publicKey, publicKey.length);
            this.displayName = Objects.requireNonNull(displayName);
        }

        public byte getVersion() {
            return version;
        }

        @NonNull
        public byte[] getPublicKey() {
            return Arrays.copyOf(publicKey, publicKey.length);
        }

        @NonNull
        public String getDisplayName() {
            return displayName;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof QrPayload)) return false;
            QrPayload that = (QrPayload) o;
            return version == that.version
                    && Arrays.equals(publicKey, that.publicKey)
                    && displayName.equals(that.displayName);
        }

        @Override
        public int hashCode() {
            int result = Objects.hash(version, displayName);
            result = 31 * result + Arrays.hashCode(publicKey);
            return result;
        }
    }

    private Fingerprint() {
    }

    /**
     * Derives a 40-digit human-comparable safety number (8 groups of 5 digits) from a 32-byte
     * X25519 public key.
     */
    @NonNull
    public static String safetyNumber(@NonNull byte[] publicKey) {
        if (publicKey.length != ProtocolConstants.PUBLIC_KEY_BYTES) {
            throw new IllegalArgumentException("publicKey must be 32 bytes");
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(DOMAIN);
            md.update(publicKey);
            byte[] hash = md.digest();

            // 8 x 4-byte big-endian unsigned ints mapped to 5-digit groups.
            ByteBuffer buf = ByteBuffer.wrap(hash);
            StringBuilder sb = new StringBuilder(SAFETY_GROUPS * 6);
            for (int i = 0; i < SAFETY_GROUPS; i++) {
                long unsigned = buf.getInt() & 0xFFFFFFFFL;
                int group = (int) (unsigned % GROUP_MOD);
                if (i > 0) {
                    sb.append(' ');
                }
                sb.append(String.format(Locale.US, "%05d", group));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Encodes protocol version, 32-byte public key, and sanitized display name into a QR payload.
     */
    @NonNull
    public static Outcome<String> encodeQrPayload(
            byte version,
            @NonNull byte[] publicKey,
            @NonNull String displayName) {
        if (version != ProtocolConstants.PROTOCOL_VERSION) {
            return Outcome.failure(ErrorCode.UNSUPPORTED_VERSION, "unsupported_qr_version");
        }
        if (publicKey.length != ProtocolConstants.PUBLIC_KEY_BYTES) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "invalid_public_key_length");
        }
        String sanitizedName = Sanitizer.sanitizeDisplayName(displayName);
        if (sanitizedName.isEmpty()) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "empty_display_name");
        }
        String encodedKey = Base64.getUrlEncoder().withoutPadding().encodeToString(publicKey);
        return Outcome.success(QR_PREFIX + ":" + (version & 0xFF) + ":" + encodedKey + ":" + sanitizedName);
    }

    /**
     * Parses and validates a QR verification payload.
     */
    @NonNull
    public static Outcome<QrPayload> decodeQrPayload(@Nullable String rawQr) {
        if (rawQr == null || rawQr.isEmpty() || rawQr.length() > 256) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_qr_length");
        }
        String[] parts = rawQr.split(":", 4);
        if (parts.length != 4 || !QR_PREFIX.equals(parts[0])) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_qr_prefix");
        }
        int versionInt;
        try {
            versionInt = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_qr_version");
        }
        if (versionInt != (ProtocolConstants.PROTOCOL_VERSION & 0xFF)) {
            return Outcome.failure(ErrorCode.UNSUPPORTED_VERSION, "unsupported_qr_version");
        }
        byte[] keyBytes;
        try {
            keyBytes = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_qr_key_encoding");
        }
        if (keyBytes.length != ProtocolConstants.PUBLIC_KEY_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_qr_key_length");
        }
        String name = Sanitizer.sanitizeDisplayName(parts[3]);
        if (name.isEmpty()) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_qr_display_name");
        }
        return Outcome.success(new QrPayload((byte) versionInt, keyBytes, name));
    }
}
