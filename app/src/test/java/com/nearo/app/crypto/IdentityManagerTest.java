package com.nearo.app.crypto;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;
import com.southernstorm.noise.protocol.HandshakeState;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;

import javax.crypto.Cipher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class IdentityManagerTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static final class FakeKeyWrapper implements KeyWrapper {
        byte xorMask = 0x5A;
        boolean deleted = false;
        boolean failUnwrap = false;

        @Override
        public Outcome<byte[]> wrap(byte[] plaintext) {
            byte[] out = new byte[plaintext.length];
            for (int i = 0; i < plaintext.length; i++) {
                out[i] = (byte) (plaintext[i] ^ xorMask);
            }
            return Outcome.success(out);
        }

        @Override
        public Outcome<byte[]> unwrap(byte[] wrappedBlob) {
            if (failUnwrap) {
                return Outcome.failure(ErrorCode.CRYPTO_ERROR, "unwrap_failed");
            }
            return wrap(wrappedBlob);
        }

        @Override
        public void deleteKey() {
            deleted = true;
            xorMask++;
        }
    }

    @Test
    public void identityPersistsAcrossManagersAndRegeneratesOnWipe() throws Exception {
        File keyFile = new File(tempFolder.getRoot(), "identity.key.enc");
        FakeKeyWrapper wrapper = new FakeKeyWrapper();

        IdentityManager first = new IdentityManager(keyFile, wrapper);
        assertFalse(first.hasIdentity());

        byte[] pub1 = first.getOrCreatePublicKey().requireValue();
        assertEquals(32, pub1.length);
        assertTrue(first.hasIdentity());

        // Simulate process restart with a fresh IdentityManager reading the same file.
        IdentityManager second = new IdentityManager(keyFile, wrapper);
        byte[] pub2 = second.getOrCreatePublicKey().requireValue();
        assertArrayEquals(pub1, pub2);

        // Populate Noise HandshakeState and verify matching public key.
        HandshakeState hs = new HandshakeState(
                ProtocolConstants.NOISE_PATTERN, HandshakeState.INITIATOR);
        assertTrue(second.populateLocalKeyPair(hs).isSuccess());
        byte[] hsPub = new byte[32];
        hs.getLocalKeyPair().getPublicKey(hsPub, 0);
        assertArrayEquals(pub1, hsPub);
        hs.destroy();

        // Wipe and regenerate produces a different identity.
        byte[] pub3 = second.wipeAndRegenerate().requireValue();
        assertTrue(wrapper.deleted);
        assertFalse(Arrays.equals(pub1, pub3));
    }

    @Test
    public void passphraseManager_persistsAndWipes() {
        File passFile = new File(tempFolder.getRoot(), "db_key.enc");
        FakeKeyWrapper wrapper = new FakeKeyWrapper();
        PassphraseManager manager = new PassphraseManager(passFile, wrapper);

        byte[] p1 = manager.getOrCreatePassphrase().requireValue();
        assertEquals(PassphraseManager.PASSPHRASE_BYTES, p1.length);
        byte[] p2 = manager.getOrCreatePassphrase().requireValue();
        assertArrayEquals(p1, p2);

        manager.wipe();
        byte[] p3 = manager.getOrCreatePassphrase().requireValue();
        assertNotEquals(Arrays.hashCode(p1), Arrays.hashCode(p3));
    }

    @Test
    public void noiseXX_twoPeersCompleteHandshakeAndEncryptDecrypt() throws Exception {
        File fileA = new File(tempFolder.getRoot(), "id_a.enc");
        File fileB = new File(tempFolder.getRoot(), "id_b.enc");
        FakeKeyWrapper wrapper = new FakeKeyWrapper();
        IdentityManager idA = new IdentityManager(fileA, wrapper);
        IdentityManager idB = new IdentityManager(fileB, wrapper);

        byte[] pubA = idA.getOrCreatePublicKey().requireValue();
        byte[] pubB = idB.getOrCreatePublicKey().requireValue();

        HandshakeState initiator = new HandshakeState(
                ProtocolConstants.NOISE_PATTERN, HandshakeState.INITIATOR);
        HandshakeState responder = new HandshakeState(
                ProtocolConstants.NOISE_PATTERN, HandshakeState.RESPONDER);

        idA.populateLocalKeyPair(initiator);
        idB.populateLocalKeyPair(responder);
        initiator.setPrologue(ProtocolConstants.NOISE_PROLOGUE_PREFIX, 0,
                ProtocolConstants.NOISE_PROLOGUE_PREFIX.length);
        responder.setPrologue(ProtocolConstants.NOISE_PROLOGUE_PREFIX, 0,
                ProtocolConstants.NOISE_PROLOGUE_PREFIX.length);
        initiator.start();
        responder.start();

        byte[] buf1 = new byte[256];
        byte[] buf2 = new byte[256];

        int len1 = initiator.writeMessage(buf1, 0, null, 0, 0);
        responder.readMessage(buf1, 0, len1, buf2, 0);

        int len2 = responder.writeMessage(buf1, 0, null, 0, 0);
        initiator.readMessage(buf1, 0, len2, buf2, 0);

        int len3 = initiator.writeMessage(buf1, 0, null, 0, 0);
        responder.readMessage(buf1, 0, len3, buf2, 0);

        assertEquals(HandshakeState.SPLIT, initiator.getAction());
        assertEquals(HandshakeState.SPLIT, responder.getAction());

        byte[] seenB = new byte[32];
        byte[] seenA = new byte[32];
        initiator.getRemotePublicKey().getPublicKey(seenB, 0);
        responder.getRemotePublicKey().getPublicKey(seenA, 0);
        assertArrayEquals(pubB, seenB);
        assertArrayEquals(pubA, seenA);

        var pairA = initiator.split();
        var pairB = responder.split();

        byte[] plaintext = "Nearo Noise XX test".getBytes();
        byte[] ct = new byte[plaintext.length + 16];
        int ctLen = pairA.getSender().encryptWithAd(null, plaintext, 0, ct, 0, plaintext.length);
        byte[] pt = new byte[ctLen];
        int ptLen = pairB.getReceiver().decryptWithAd(null, ct, 0, pt, 0, ctLen);

        assertArrayEquals(plaintext, Arrays.copyOf(pt, ptLen));

        initiator.destroy();
        responder.destroy();
        pairA.destroy();
        pairB.destroy();
    }
}
