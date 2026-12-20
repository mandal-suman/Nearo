package com.nearo.app.security.update;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Pure-Java offline verifier for signed Nearo update manifests and APK digests (ADR-0004).
 *
 * <p>Uses {@code SHA256withECDSA} (P-256) and streaming {@code SHA-256} — supported natively on
 * API 31–37 with zero third-party libraries and zero network permissions. Never trusts any field
 * before verifying the signature against a pinned trust-root key.
 */
public final class UpdateManifestVerifier {

    public static final String SIGNATURE_ALGORITHM = "SHA256withECDSA";
    public static final long MAX_FUTURE_SKEW_MS = 5 * 60_000L;
    private static final int DIGEST_BUFFER_BYTES = 8192;

    private final Map<Integer, PublicKey> trustedKeys;

    public UpdateManifestVerifier(@NonNull Map<Integer, PublicKey> trustedKeys) {
        Objects.requireNonNull(trustedKeys);
        this.trustedKeys = Collections.unmodifiableMap(new HashMap<>(trustedKeys));
    }

    /**
     * Parses, authenticates, and validates a signed manifest envelope against freshness and
     * anti-rollback constraints.
     */
    @NonNull
    public Outcome<UpdateManifest> verifyManifest(
            @Nullable byte[] envelope,
            long nowMs,
            long installedVersionCode,
            long highestSeenVersionCode) {
        if (envelope == null || envelope.length < 21) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_truncated");
        }
        if (envelope.length > UpdateManifest.MAX_MANIFEST_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_too_large");
        }

        // 1. Structural prefix check (magic, schemaVersion, keyId) before locating signature.
        for (int i = 0; i < UpdateManifest.MAGIC.length; i++) {
            if (envelope[i] != UpdateManifest.MAGIC[i]) {
                return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_bad_magic");
            }
        }
        ByteBuffer buf = ByteBuffer.wrap(envelope).order(ByteOrder.BIG_ENDIAN);
        buf.position(UpdateManifest.MAGIC.length);

        byte schemaVersion = buf.get();
        if (schemaVersion != UpdateManifest.SCHEMA_VERSION) {
            return Outcome.failure(ErrorCode.UNSUPPORTED_VERSION, "manifest_unsupported_schema");
        }
        int keyId = buf.getInt();
        PublicKey trustedKey = trustedKeys.get(keyId);
        if (trustedKey == null) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "manifest_unknown_key");
        }

        // 2. Parse field boundaries to locate the exact signed prefix and trailing signature.
        long versionCode = buf.getInt() & 0xFFFFFFFFL;
        long minSupportedVersionCode = buf.getInt() & 0xFFFFFFFFL;

        if (buf.remaining() < 2) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_truncated_version_name");
        }
        int versionNameLen = buf.getShort() & 0xFFFF;
        if (versionNameLen == 0 || versionNameLen > UpdateManifest.MAX_VERSION_NAME_BYTES
                || buf.remaining() < versionNameLen + 1 + 1 + 8 + 8 + 64 + 2) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_bad_version_name_len");
        }
        byte[] versionNameBytes = new byte[versionNameLen];
        buf.get(versionNameBytes);

        int minProto = buf.get() & 0xFF;
        int maxProto = buf.get() & 0xFF;
        long publishedAtMs = buf.getLong();
        long expiresAtMs = buf.getLong();

        byte[] artifactSha256 = new byte[UpdateManifest.SHA256_BYTES];
        buf.get(artifactSha256);
        byte[] apkSignerCertSha256 = new byte[UpdateManifest.SHA256_BYTES];
        buf.get(apkSignerCertSha256);

        int notesUrlLen = buf.getShort() & 0xFFFF;
        if (notesUrlLen > UpdateManifest.MAX_NOTES_URL_BYTES || buf.remaining() < notesUrlLen + 2) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_bad_notes_url_len");
        }
        byte[] notesUrlBytes = new byte[notesUrlLen];
        buf.get(notesUrlBytes);

        int signedPrefixEnd = buf.position();
        int sigLen = buf.getShort() & 0xFFFF;
        if (sigLen == 0 || sigLen > UpdateManifest.MAX_SIGNATURE_BYTES || buf.remaining() != sigLen) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_bad_signature_len");
        }
        byte[] sigBytes = new byte[sigLen];
        buf.get(sigBytes);

        // 3. Verify cryptographic signature BEFORE trusting any parsed field value.
        if (!verifySignature(trustedKey, envelope, signedPrefixEnd, sigBytes)) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "manifest_invalid_signature");
        }

        // 4. Semantic & freshness checks.
        if (versionCode <= 0 || minSupportedVersionCode > versionCode) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_invalid_version_range");
        }
        if (minProto < 1 || maxProto < minProto) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_invalid_protocol_range");
        }
        if (publishedAtMs <= 0 || expiresAtMs <= publishedAtMs) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_invalid_validity_window");
        }
        if (publishedAtMs > nowMs + MAX_FUTURE_SKEW_MS) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "manifest_not_yet_valid");
        }
        if (nowMs > expiresAtMs) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "manifest_expired");
        }

        // 5. Anti-rollback / downgrade checks.
        long minAcceptableVersion = Math.max(installedVersionCode, highestSeenVersionCode);
        if (versionCode < minAcceptableVersion) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "manifest_rollback_rejected");
        }

        String versionName = new String(versionNameBytes, StandardCharsets.UTF_8);
        if (containsControlChars(versionName)) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_invalid_version_name");
        }
        String notesUrl = new String(notesUrlBytes, StandardCharsets.UTF_8);
        if (containsControlChars(notesUrl)) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_invalid_notes_url");
        }

        return Outcome.success(new UpdateManifest(
                keyId,
                versionCode,
                minSupportedVersionCode,
                versionName,
                minProto,
                maxProto,
                publishedAtMs,
                expiresAtMs,
                artifactSha256,
                apkSignerCertSha256,
                notesUrl));
    }

    /**
     * Streams {@code artifactStream} through SHA-256 and compares in constant time against
     * {@code manifest.getArtifactSha256()}.
     */
    @NonNull
    public static Outcome<Void> verifyArtifactDigest(
            @NonNull UpdateManifest manifest,
            @NonNull InputStream artifactStream) {
        Objects.requireNonNull(manifest);
        Objects.requireNonNull(artifactStream);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[DIGEST_BUFFER_BYTES];
            int read;
            while ((read = artifactStream.read(buf)) != -1) {
                md.update(buf, 0, read);
            }
            byte[] actual = md.digest();
            if (!MessageDigest.isEqual(actual, manifest.getArtifactSha256())) {
                return Outcome.failure(ErrorCode.CRYPTO_ERROR, "artifact_digest_mismatch");
            }
            return Outcome.success(null);
        } catch (NoSuchAlgorithmException e) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "sha256_unavailable");
        } catch (IOException e) {
            return Outcome.failure(ErrorCode.STORAGE_ERROR, "artifact_read_failed");
        }
    }

    /**
     * Verifies signing-certificate continuity between the manifest, the downloaded APK, and the
     * currently installed app using constant-time digest comparisons.
     */
    @NonNull
    public static Outcome<Void> verifySignerContinuity(
            @NonNull UpdateManifest manifest,
            @NonNull byte[] candidateApkCertSha256,
            @NonNull byte[] installedAppCertSha256) {
        Objects.requireNonNull(manifest);
        if (candidateApkCertSha256.length != UpdateManifest.SHA256_BYTES
                || installedAppCertSha256.length != UpdateManifest.SHA256_BYTES) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "invalid_cert_digest_length");
        }
        if (!MessageDigest.isEqual(manifest.getApkSignerCertSha256(), candidateApkCertSha256)) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "apk_signer_manifest_mismatch");
        }
        if (!MessageDigest.isEqual(installedAppCertSha256, candidateApkCertSha256)) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "apk_signer_continuity_mismatch");
        }
        return Outcome.success(null);
    }

    /**
     * Packages an unsigned payload and DER signature into a signed envelope (useful for offline
     * release tooling and deterministic JVM tests).
     */
    @NonNull
    public static byte[] packEnvelope(@NonNull byte[] unsignedPayload, @NonNull byte[] signature) {
        if (signature.length == 0 || signature.length > UpdateManifest.MAX_SIGNATURE_BYTES) {
            throw new IllegalArgumentException("invalid signature length");
        }
        ByteBuffer buf = ByteBuffer.allocate(unsignedPayload.length + 2 + signature.length)
                .order(ByteOrder.BIG_ENDIAN);
        buf.put(unsignedPayload);
        buf.putShort((short) signature.length);
        buf.put(signature);
        return buf.array();
    }

    private static boolean verifySignature(
            @NonNull PublicKey key,
            @NonNull byte[] data,
            int prefixLen,
            @NonNull byte[] sigBytes) {
        try {
            Signature sig = Signature.getInstance(SIGNATURE_ALGORITHM);
            sig.initVerify(key);
            sig.update(data, 0, prefixLen);
            return sig.verify(sigBytes);
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    private static boolean containsControlChars(@NonNull String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                return true;
            }
        }
        return false;
    }
}
