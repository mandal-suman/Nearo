package com.nearo.app.security.update;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.BuildConfig;
import com.nearo.app.data.prefs.LocalSettingsStore;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * Offline Storage Access Framework (SAF) helper verifying user-selected signed update manifests
 * and APK files without requesting {@code INTERNET} or storage permissions (ADR-0004).
 *
 * <p>All disk I/O and cryptographic checks must run off the main thread. Never claims silent
 * installation or trusts an APK before signature, digest, rollback, and signer-continuity checks
 * pass.
 */
public final class AndroidUpdateVerificationHelper {

    private static final String TAG = "UpdateVerifier";
    private static final int STREAM_BUFFER_BYTES = 8192;
    private static final long MAX_CANDIDATE_APK_BYTES = 250L * 1024L * 1024L;

    public static final class VerificationResult {
        @NonNull private final UpdateManifest manifest;

        public VerificationResult(@NonNull UpdateManifest manifest) {
            this.manifest = Objects.requireNonNull(manifest);
        }

        @NonNull
        public UpdateManifest getManifest() {
            return manifest;
        }
    }

    private final Context appContext;
    private final LocalSettingsStore settingsStore;
    private final Clock clock;
    private final UpdateManifestVerifier verifier;

    public AndroidUpdateVerificationHelper(
            @NonNull Context context,
            @NonNull LocalSettingsStore settingsStore,
            @NonNull Clock clock) {
        this.appContext = context.getApplicationContext();
        this.settingsStore = Objects.requireNonNull(settingsStore);
        this.clock = Objects.requireNonNull(clock);
        this.verifier = new UpdateManifestVerifier(UpdateTrustRoot.pinnedKeys());
    }

    public boolean isTrustRootConfigured() {
        return UpdateTrustRoot.isConfigured();
    }

    /**
     * Verifies a user-selected manifest file and candidate APK file completely offline.
     */
    @NonNull
    public Outcome<VerificationResult> verifyOfflineUpdate(
            @NonNull Uri manifestUri,
            @NonNull Uri apkUri) {
        if (!UpdateTrustRoot.isConfigured()) {
            return Outcome.failure(ErrorCode.UNSUPPORTED_VERSION, "no_trust_root");
        }

        byte[] manifestBytes;
        try (InputStream in = appContext.getContentResolver().openInputStream(manifestUri)) {
            if (in == null) {
                return Outcome.failure(ErrorCode.STORAGE_ERROR, "manifest_open_failed");
            }
            manifestBytes = readBoundedBytes(in, UpdateManifest.MAX_MANIFEST_BYTES);
            if (manifestBytes == null) {
                return Outcome.failure(ErrorCode.FRAME_INVALID, "manifest_too_large");
            }
        } catch (IOException | SecurityException e) {
            NLog.w(TAG, "Failed reading manifest: " + e.getClass().getSimpleName());
            return Outcome.failure(ErrorCode.STORAGE_ERROR, "manifest_read_failed");
        }

        long installedCode = BuildConfig.VERSION_CODE;
        long highestSeen = Math.max(installedCode, settingsStore.getHighestVerifiedUpdateCode());
        Outcome<UpdateManifest> manifestOut = verifier.verifyManifest(
                manifestBytes, clock.currentTimeMillis(), installedCode, highestSeen);
        if (manifestOut.isFailure()) {
            return Outcome.failure(manifestOut.getError(), manifestOut.getMessage());
        }
        UpdateManifest manifest = manifestOut.requireValue();

        File tempApk;
        try {
            tempApk = File.createTempFile("nearo_update_verify_", ".tmp", appContext.getCacheDir());
        } catch (IOException e) {
            NLog.w(TAG, "Failed creating temp verification file: " + e.getClass().getSimpleName());
            return Outcome.failure(ErrorCode.STORAGE_ERROR, "temp_file_failed");
        }
        try {
            byte[] apkDigest = copyAndHashApk(apkUri, tempApk);
            if (apkDigest == null) {
                return Outcome.failure(ErrorCode.STORAGE_ERROR, "apk_read_failed");
            }
            if (!MessageDigest.isEqual(apkDigest, manifest.getArtifactSha256())) {
                return Outcome.failure(ErrorCode.CRYPTO_ERROR, "artifact_digest_mismatch");
            }

            byte[] installedCertSha = getInstalledSignerCertSha256();
            byte[] candidateCertSha = getArchiveSignerCertSha256(tempApk.getAbsolutePath());
            if (installedCertSha == null || candidateCertSha == null) {
                return Outcome.failure(ErrorCode.CRYPTO_ERROR, "signer_cert_unavailable");
            }
            Outcome<Void> continuity = UpdateManifestVerifier.verifySignerContinuity(
                    manifest, candidateCertSha, installedCertSha);
            if (continuity.isFailure()) {
                return Outcome.failure(continuity.getError(), continuity.getMessage());
            }

            settingsStore.updateHighestVerifiedUpdateCode(manifest.getVersionCode());
            return Outcome.success(new VerificationResult(manifest));
        } catch (NoSuchAlgorithmException e) {
            return Outcome.failure(ErrorCode.CRYPTO_ERROR, "sha256_unavailable");
        } finally {
            if (tempApk.exists() && !tempApk.delete()) {
                NLog.w(TAG, "Could not delete temp verification file");
            }
        }
    }

    /**
     * Reads up to {@code maxBytes} from {@code in}; returns {@code null} if the stream exceeds
     * {@code maxBytes} (prevents OOM on attacker-supplied files).
     */
    @Nullable
    static byte[] readBoundedBytes(@NonNull InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 512));
        byte[] buf = new byte[Math.min(maxBytes + 1, 1024)];
        int total = 0;
        int read;
        while ((read = in.read(buf)) != -1) {
            total += read;
            if (total > maxBytes) {
                return null;
            }
            out.write(buf, 0, read);
        }
        return out.toByteArray();
    }

    @Nullable
    private byte[] copyAndHashApk(@NonNull Uri apkUri, @NonNull File target)
            throws NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long total = 0L;
        try (InputStream in = appContext.getContentResolver().openInputStream(apkUri);
             FileOutputStream out = new FileOutputStream(target, false)) {
            if (in == null) {
                return null;
            }
            byte[] buf = new byte[STREAM_BUFFER_BYTES];
            int read;
            while ((read = in.read(buf)) != -1) {
                total += read;
                if (total > MAX_CANDIDATE_APK_BYTES) {
                    return null;
                }
                md.update(buf, 0, read);
                out.write(buf, 0, read);
            }
            out.getFD().sync();
            return md.digest();
        } catch (IOException | SecurityException e) {
            NLog.w(TAG, "Failed streaming candidate APK: " + e.getClass().getSimpleName());
            return null;
        }
    }

    @Nullable
    private byte[] getInstalledSignerCertSha256() {
        try {
            PackageManager pm = appContext.getPackageManager();
            PackageInfo info;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                info = pm.getPackageInfo(
                        appContext.getPackageName(),
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES));
            } else {
                info = getLegacyInstalledPackageInfo(pm, appContext.getPackageName());
            }
            return extractPrimaryCertSha256(info);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return null;
        }
    }

    @Nullable
    private byte[] getArchiveSignerCertSha256(@NonNull String apkPath) {
        try {
            PackageManager pm = appContext.getPackageManager();
            PackageInfo info;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                info = pm.getPackageArchiveInfo(
                        apkPath,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES));
            } else {
                info = getLegacyArchivePackageInfo(pm, apkPath);
            }
            if (info == null || !appContext.getPackageName().equals(info.packageName)) {
                return null;
            }
            return extractPrimaryCertSha256(info);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo getLegacyInstalledPackageInfo(
            @NonNull PackageManager pm,
            @NonNull String pkgName) throws PackageManager.NameNotFoundException {
        return pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES);
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private static PackageInfo getLegacyArchivePackageInfo(
            @NonNull PackageManager pm,
            @NonNull String apkPath) {
        return pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES);
    }

    @Nullable
    private static byte[] extractPrimaryCertSha256(@Nullable PackageInfo info) {
        if (info == null) {
            return null;
        }
        SigningInfo signingInfo = info.signingInfo;
        if (signingInfo == null) {
            return null;
        }
        Signature[] signers = signingInfo.getApkContentsSigners();
        if (signers == null || signers.length == 0) {
            return null;
        }
        try {
            return MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray());
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }
}
