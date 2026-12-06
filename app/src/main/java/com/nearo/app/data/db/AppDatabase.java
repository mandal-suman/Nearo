package com.nearo.app.data.db;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.TypeConverters;

import com.nearo.app.data.db.dao.BlockedKeyDao;
import com.nearo.app.data.db.dao.ContactDao;
import com.nearo.app.data.db.dao.ConversationDao;
import com.nearo.app.data.db.dao.MessageDao;
import com.nearo.app.data.db.entity.BlockedKeyEntity;
import com.nearo.app.data.db.entity.ContactEntity;
import com.nearo.app.data.db.entity.ConversationEntity;
import com.nearo.app.data.db.entity.MessageEntity;

import net.zetetic.database.sqlcipher.SupportOpenHelperFactory;

import java.util.Arrays;

/**
 * SQLCipher-encrypted Room database for Nearo contacts, conversations, messages, and blocked keys.
 *
 * <p>Does not permit main-thread queries; all callers must use background executors.
 */
@Database(
        entities = {
                ContactEntity.class,
                ConversationEntity.class,
                MessageEntity.class,
                BlockedKeyEntity.class
        },
        version = 1,
        exportSchema = true
)
@TypeConverters(DbConverters.class)
public abstract class AppDatabase extends RoomDatabase {

    public static final String DB_NAME = "nearo.db";

    private static volatile boolean sqlcipherLoaded = false;

    public abstract ContactDao contactDao();

    public abstract ConversationDao conversationDao();

    public abstract MessageDao messageDao();

    public abstract BlockedKeyDao blockedKeyDao();

    /**
     * Opens the encrypted Room database using {@code passphraseBytes} and zeroes the caller's
     * array copy once handed to SQLCipher.
     */
    @NonNull
    public static AppDatabase openEncrypted(
            @NonNull Context context,
            @NonNull byte[] passphraseBytes) {
        ensureSqlCipherLoaded();
        byte[] keyCopy = Arrays.copyOf(passphraseBytes, passphraseBytes.length);
        SupportOpenHelperFactory factory = new SupportOpenHelperFactory(keyCopy);
        return Room.databaseBuilder(
                        context.getApplicationContext(),
                        AppDatabase.class,
                        DB_NAME)
                .openHelperFactory(factory)
                .build();
    }

    /**
     * Deletes the SQLite database file and WAL/SHM sidecars during a full local-data wipe.
     */
    public static void deleteDatabaseFiles(@NonNull Context context) {
        context.getApplicationContext().deleteDatabase(DB_NAME);
    }

    private static void ensureSqlCipherLoaded() {
        if (!sqlcipherLoaded) {
            synchronized (AppDatabase.class) {
                if (!sqlcipherLoaded) {
                    System.loadLibrary("sqlcipher");
                    sqlcipherLoaded = true;
                }
            }
        }
    }
}
