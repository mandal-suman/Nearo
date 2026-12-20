package com.nearo.app.security.update;

import androidx.annotation.NonNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable signed update release manifest (ADR-0004).
 *
 * <p>Instances should only be acted upon after {@link UpdateManifestVerifier#verifyManifest}
 * verifies the publisher signature, freshness, and rollback policy.
 */
public final class UpdateManifest {

    public static final byte[] MAGIC = "NEARUPD1".getBytes(StandardCharsets.US_ASCII);
    public static final byte SCHEMA_VERSION = 0x01;
    public static final int SHA256_BYTES = 32;
    public static final int MAX_MANIFEST_BYTES = 2048;
    public static final int MAX_VERSION_NAME_BYTES = 64;
    public static final int MAX_NOTES_URL_BYTES = 256;
    public static final int MAX_SIGNATURE_BYTES = 128;

    private final int keyId;
    private final long versionCode;
    private final long minSupportedVersionCode;
    @NonNull private final String versionName;
    private final int minProtocolVersion;
    private final int maxProtocolVersion;
    private final long publishedAtMs;
    private final long expiresAtMs;
    @NonNull private final byte[] artifactSha256;
    @NonNull private final byte[] apkSignerCertSha256;
    @NonNull private final String notesUrl;

    public UpdateManifest(
            int keyId,
            long versionCode,
            long minSupportedVersionCode,
            @NonNull String versionName,
            int minProtocolVersion,
            int maxProtocolVersion,
            long publishedAtMs,
            long expiresAtMs,
            @NonNull byte[] artifactSha256,
            @NonNull byte[] apkSignerCertSha256,
            @NonNull String notesUrl) {
        this.keyId = keyId;
        this.versionCode = versionCode;
        this.minSupportedVersionCode = minSupportedVersionCode;
        this.versionName = Objects.requireNonNull(versionName);
        this.minProtocolVersion = minProtocolVersion;
        this.maxProtocolVersion = maxProtocolVersion;
        this.publishedAtMs = publishedAtMs;
        this.expiresAtMs = expiresAtMs;
        if (artifactSha256.length != SHA256_BYTES) {
            throw new IllegalArgumentException("artifactSha256 must be 32 bytes");
        }
        if (apkSignerCertSha256.length != SHA256_BYTES) {
            throw new IllegalArgumentException("apkSignerCertSha256 must be 32 bytes");
        }
        this.artifactSha256 = Arrays.copyOf(artifactSha256, SHA256_BYTES);
        this.apkSignerCertSha256 = Arrays.copyOf(apkSignerCertSha256, SHA256_BYTES);
        this.notesUrl = Objects.requireNonNull(notesUrl);
    }

    /**
     * Encodes the canonical unsigned payload prefix covered by the manifest ECDSA P-256 signature.
     */
    @NonNull
    public byte[] encodeUnsignedPayload() {
        byte[] versionNameBytes = versionName.getBytes(StandardCharsets.UTF_8);
        byte[] notesUrlBytes = notesUrl.getBytes(StandardCharsets.UTF_8);
        if (versionNameBytes.length == 0 || versionNameBytes.length > MAX_VERSION_NAME_BYTES) {
            throw new IllegalArgumentException("invalid versionName length");
        }
        if (notesUrlBytes.length > MAX_NOTES_URL_BYTES) {
            throw new IllegalArgumentException("notesUrl too long");
        }
        if (versionCode <= 0 || versionCode > 0xFFFFFFFFL) {
            throw new IllegalArgumentException("invalid versionCode");
        }
        if (minSupportedVersionCode < 0 || minSupportedVersionCode > versionCode) {
            throw new IllegalArgumentException("invalid minSupportedVersionCode");
        }
        if (minProtocolVersion < 1 || minProtocolVersion > 0xFF
                || maxProtocolVersion < minProtocolVersion || maxProtocolVersion > 0xFF) {
            throw new IllegalArgumentException("invalid protocol version range");
        }
        if (publishedAtMs <= 0 || expiresAtMs <= publishedAtMs) {
            throw new IllegalArgumentException("invalid validity window");
        }

        int total = MAGIC.length + 1 + 4 + 4 + 4
                + 2 + versionNameBytes.length
                + 1 + 1 + 8 + 8
                + SHA256_BYTES + SHA256_BYTES
                + 2 + notesUrlBytes.length;

        ByteBuffer buf = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN);
        buf.put(MAGIC);
        buf.put(SCHEMA_VERSION);
        buf.putInt(keyId);
        buf.putInt((int) versionCode);
        buf.putInt((int) minSupportedVersionCode);
        buf.putShort((short) versionNameBytes.length);
        buf.put(versionNameBytes);
        buf.put((byte) (minProtocolVersion & 0xFF));
        buf.put((byte) (maxProtocolVersion & 0xFF));
        buf.putLong(publishedAtMs);
        buf.putLong(expiresAtMs);
        buf.put(artifactSha256);
        buf.put(apkSignerCertSha256);
        buf.putShort((short) notesUrlBytes.length);
        buf.put(notesUrlBytes);
        return buf.array();
    }

    public int getKeyId() {
        return keyId;
    }

    public long getVersionCode() {
        return versionCode;
    }

    public long getMinSupportedVersionCode() {
        return minSupportedVersionCode;
    }

    @NonNull
    public String getVersionName() {
        return versionName;
    }

    public int getMinProtocolVersion() {
        return minProtocolVersion;
    }

    public int getMaxProtocolVersion() {
        return maxProtocolVersion;
    }

    public long getPublishedAtMs() {
        return publishedAtMs;
    }

    public long getExpiresAtMs() {
        return expiresAtMs;
    }

    @NonNull
    public byte[] getArtifactSha256() {
        return Arrays.copyOf(artifactSha256, SHA256_BYTES);
    }

    @NonNull
    public byte[] getApkSignerCertSha256() {
        return Arrays.copyOf(apkSignerCertSha256, SHA256_BYTES);
    }

    @NonNull
    public String getNotesUrl() {
        return notesUrl;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UpdateManifest)) return false;
        UpdateManifest that = (UpdateManifest) o;
        return keyId == that.keyId
                && versionCode == that.versionCode
                && minSupportedVersionCode == that.minSupportedVersionCode
                && minProtocolVersion == that.minProtocolVersion
                && maxProtocolVersion == that.maxProtocolVersion
                && publishedAtMs == that.publishedAtMs
                && expiresAtMs == that.expiresAtMs
                && versionName.equals(that.versionName)
                && Arrays.equals(artifactSha256, that.artifactSha256)
                && Arrays.equals(apkSignerCertSha256, that.apkSignerCertSha256)
                && notesUrl.equals(that.notesUrl);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(
                keyId, versionCode, minSupportedVersionCode, versionName,
                minProtocolVersion, maxProtocolVersion, publishedAtMs, expiresAtMs, notesUrl);
        result = 31 * result + Arrays.hashCode(artifactSha256);
        result = 31 * result + Arrays.hashCode(apkSignerCertSha256);
        return result;
    }
}
