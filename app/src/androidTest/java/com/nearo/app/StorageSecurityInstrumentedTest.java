package com.nearo.app;

import android.content.Context;

import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.crypto.IdentityManager;
import com.nearo.app.crypto.KeyStoreHelper;
import com.nearo.app.crypto.PassphraseManager;
import com.nearo.app.data.db.AppDatabase;
import com.nearo.app.data.db.entity.ContactEntity;
import com.nearo.app.domain.model.TrustState;

import net.zetetic.database.sqlcipher.SupportOpenHelperFactory;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class StorageSecurityInstrumentedTest {

    private static final String TEST_ALIAS = "nearo_test_wrap_key";
    private static final String TEST_DB = "nearo_test_encrypted.db";

    @After
    public void cleanup() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ctx.deleteDatabase(TEST_DB);
        new KeyStoreHelper(TEST_ALIAS).deleteKey();
        new File(ctx.getFilesDir(), "test_identity.key.enc").delete();
        new File(ctx.getFilesDir(), "test_db_key.enc").delete();
    }

    @Test
    public void keystoreWrapAndIdentityPersistenceAndWipe_workEndToEnd() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        KeyStoreHelper keyStore = new KeyStoreHelper(TEST_ALIAS);
        File idFile = new File(ctx.getFilesDir(), "test_identity.key.enc");

        byte[] secret = "test-secret-32-bytes-0123456789!".getBytes(StandardCharsets.UTF_8);
        byte[] wrapped = keyStore.wrap(secret).requireValue();
        assertFalse(Arrays.equals(secret, wrapped));
        assertArrayEquals(secret, keyStore.unwrap(wrapped).requireValue());

        IdentityManager m1 = new IdentityManager(idFile, keyStore);
        byte[] pub1 = m1.getOrCreatePublicKey().requireValue();

        IdentityManager m2 = new IdentityManager(idFile, keyStore);
        byte[] pub2 = m2.getOrCreatePublicKey().requireValue();
        assertArrayEquals(pub1, pub2);

        byte[] pub3 = m2.wipeAndRegenerate().requireValue();
        assertFalse(Arrays.equals(pub1, pub3));
    }

    @Test
    public void sqlCipherDatabase_persistsWithCorrectKeyAndFailsWithWrongKey() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        KeyStoreHelper keyStore = new KeyStoreHelper(TEST_ALIAS);
        PassphraseManager passMgr = new PassphraseManager(
                new File(ctx.getFilesDir(), "test_db_key.enc"), keyStore);

        System.loadLibrary("sqlcipher");
        byte[] pass1 = passMgr.getOrCreatePassphrase().requireValue();

        AppDatabase db1 = Room.databaseBuilder(ctx, AppDatabase.class, TEST_DB)
                .openHelperFactory(new SupportOpenHelperFactory(pass1))
                .build();

        byte[] peerPub = new byte[32];
        peerPub[0] = 0x42;
        long rowId = db1.contactDao().insert(new ContactEntity(
                peerPub,
                Fingerprint.safetyNumber(peerPub),
                "Bob",
                1,
                "Nearby",
                TrustState.UNVERIFIED,
                false,
                1000L,
                1000L));
        assertTrue(rowId > 0);
        db1.close();

        // Reopen with same Keystore-unwrapped passphrase.
        byte[] pass2 = passMgr.getOrCreatePassphrase().requireValue();
        AppDatabase db2 = Room.databaseBuilder(ctx, AppDatabase.class, TEST_DB)
                .openHelperFactory(new SupportOpenHelperFactory(pass2))
                .build();
        ContactEntity loaded = db2.contactDao().findByPublicKey(peerPub);
        assertNotNull(loaded);
        assertEquals("Bob", loaded.displayName);
        db2.close();

        // Opening with wrong passphrase must fail.
        byte[] wrongPass = new byte[32];
        Arrays.fill(wrongPass, (byte) 0x7F);
        AppDatabase badDb = Room.databaseBuilder(ctx, AppDatabase.class, TEST_DB)
                .openHelperFactory(new SupportOpenHelperFactory(wrongPass))
                .build();
        assertThrows(Exception.class, () -> badDb.contactDao().findByPublicKey(peerPub));
        badDb.close();
    }
}
