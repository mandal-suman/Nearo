package com.nearo.app.data.repo;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.crypto.IdentityManager;
import com.nearo.app.crypto.PassphraseManager;
import com.nearo.app.data.db.AppDatabase;
import com.nearo.app.data.prefs.LocalSettingsStore;
import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.domain.repo.ProfileRepository;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;
import com.nearo.app.util.Sanitizer;

import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Coordinates local profile storage, encrypted database lifecycle, Keystore-wrapped identity, and
 * full local-data wipe/regeneration.
 */
public final class LocalProfileRepository implements ProfileRepository {

    public interface DbAction {
        void run(@NonNull AppDatabase db);
    }

    private final Context appContext;
    private final LocalSettingsStore settingsStore;
    private final IdentityManager identityManager;
    private final PassphraseManager passphraseManager;
    private final ReentrantReadWriteLock dbLock = new ReentrantReadWriteLock();

    @Nullable
    private AppDatabase database;

    public LocalProfileRepository(
            @NonNull Context context,
            @NonNull LocalSettingsStore settingsStore,
            @NonNull IdentityManager identityManager,
            @NonNull PassphraseManager passphraseManager) {
        this.appContext = context.getApplicationContext();
        this.settingsStore = Objects.requireNonNull(settingsStore);
        this.identityManager = Objects.requireNonNull(identityManager);
        this.passphraseManager = Objects.requireNonNull(passphraseManager);
    }

    @NonNull
    @Override
    public LocalProfile getProfile() {
        return settingsStore.getProfile();
    }

    @NonNull
    @Override
    public Outcome<LocalProfile> saveProfile(
            @NonNull String displayName,
            int avatarId,
            @NonNull String bio,
            boolean markOnboardingCompleted) {
        String cleanName = Sanitizer.sanitizeDisplayName(displayName);
        if (cleanName.isEmpty()) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "empty_display_name");
        }
        String cleanBio = Sanitizer.sanitizeBio(bio);
        if (avatarId < 0) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "invalid_avatar_id");
        }

        // Ensure cryptographic identity exists before marking onboarding complete.
        Outcome<byte[]> pubOutcome = identityManager.getOrCreatePublicKey();
        if (pubOutcome.isFailure()) {
            return Outcome.failure(pubOutcome.getError(), pubOutcome.getMessage());
        }

        settingsStore.saveProfile(cleanName, avatarId, cleanBio, markOnboardingCompleted);
        return Outcome.success(settingsStore.getProfile());
    }

    @NonNull
    @Override
    public Outcome<byte[]> getOrCreatePublicKey() {
        return identityManager.getOrCreatePublicKey();
    }

    /**
     * Opens (or returns the cached) SQLCipher-encrypted Room database on a background thread.
     */
    @NonNull
    public synchronized Outcome<AppDatabase> getDatabase() {
        if (database != null) {
            return Outcome.success(database);
        }
        Outcome<byte[]> passOutcome = passphraseManager.getOrCreatePassphrase();
        if (passOutcome.isFailure()) {
            return Outcome.failure(passOutcome.getError(), passOutcome.getMessage());
        }
        byte[] pass = passOutcome.requireValue();
        try {
            database = AppDatabase.openEncrypted(appContext, pass);
            return Outcome.success(database);
        } catch (RuntimeException e) {
            return Outcome.failure(ErrorCode.STORAGE_ERROR, "db_open_failed");
        } finally {
            if (pass != null) {
                Arrays.fill(pass, (byte) 0);
            }
        }
    }

    /**
     * Executes {@code action} against the open encrypted database under a shared read lock so
     * concurrent {@link #deleteAllLocalData()} cannot close the SQLite pool mid-query.
     */
    public boolean runWithDatabase(@NonNull DbAction action) {
        Objects.requireNonNull(action);
        dbLock.readLock().lock();
        try {
            Outcome<AppDatabase> dbOut = getDatabase();
            if (dbOut.isFailure()) {
                return false;
            }
            AppDatabase db = dbOut.requireValue();
            action.run(db);
            return true;
        } finally {
            dbLock.readLock().unlock();
        }
    }

    @NonNull
    @Override
    public Outcome<byte[]> deleteAllLocalData() {
        dbLock.writeLock().lock();
        try {
            synchronized (this) {
                if (database != null) {
                    database.close();
                    database = null;
                }
                AppDatabase.deleteDatabaseFiles(appContext);
                passphraseManager.wipe();
                settingsStore.wipe();
                return identityManager.wipeAndRegenerate();
            }
        } finally {
            dbLock.writeLock().unlock();
        }
    }
}
