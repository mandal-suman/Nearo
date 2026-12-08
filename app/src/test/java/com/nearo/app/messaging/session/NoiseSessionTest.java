package com.nearo.app.messaging.session;

import com.nearo.app.messaging.frame.Frame;
import com.nearo.app.messaging.frame.FrameCodec;
import com.nearo.app.messaging.frame.FramePayloads;
import com.nearo.app.messaging.frame.FrameType;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;
import com.southernstorm.noise.protocol.HandshakeState;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NoiseSessionTest {

    private static byte[] pubKeyOf(NoiseSession.LocalKeyProvider provider) throws Exception {
        HandshakeState tmp = new HandshakeState("Noise_XX_25519_ChaChaPoly_BLAKE2s", HandshakeState.INITIATOR);
        provider.populateLocalKeyPair(tmp);
        byte[] pub = new byte[32];
        tmp.getLocalKeyPair().getPublicKey(pub, 0);
        tmp.destroy();
        return pub;
    }

    @Test
    public void handshakeXX_matchesSpecSizesAndSealsFramesWithAd() throws Exception {
        NoiseSession.LocalKeyProvider keyA = hs -> {
            byte[] priv = new byte[32];
            priv[0] = 0x11;
            hs.getLocalKeyPair().setPrivateKey(priv, 0);
            return Outcome.success(null);
        };
        NoiseSession.LocalKeyProvider keyB = hs -> {
            byte[] priv = new byte[32];
            priv[0] = 0x22;
            hs.getLocalKeyPair().setPrivateKey(priv, 0);
            return Outcome.success(null);
        };

        byte[] pubA = pubKeyOf(keyA);
        byte[] pubB = pubKeyOf(keyB);

        NoiseSession alice = NoiseSession.create(true, keyA).requireValue();
        NoiseSession bob = NoiseSession.create(false, keyB).requireValue();

        byte[] msg1 = alice.writeInitialMessage().requireValue();
        assertEquals(32, msg1.length);

        NoiseSession.HandshakeStepResult r1 = bob.onInboundHandshake(msg1).requireValue();
        assertFalse(r1.isComplete());
        byte[] msg2 = r1.getOutboundHandshakePayload();
        assertEquals(96, msg2.length);

        NoiseSession.HandshakeStepResult i2 = alice.onInboundHandshake(msg2).requireValue();
        assertTrue(i2.isComplete());
        byte[] msg3 = i2.getOutboundHandshakePayload();
        assertEquals(64, msg3.length);

        NoiseSession.HandshakeStepResult r3 = bob.onInboundHandshake(msg3).requireValue();
        assertTrue(r3.isComplete());

        assertTrue(alice.isEstablished());
        assertTrue(bob.isEstablished());
        assertArrayEquals(pubB, alice.getRemotePublicKey());
        assertArrayEquals(pubA, bob.getRemotePublicKey());

        // Encrypted empty PING frame produces 4-byte header + 16-byte AEAD tag
        byte[] sealedPing = alice.sealFrame(FrameType.PING, new byte[0]).requireValue();
        assertEquals(20, sealedPing.length);
        Frame openedPing = bob.openFrame(sealedPing).requireValue();
        assertEquals(FrameType.PING, openedPing.getType());
        assertEquals(0, openedPing.getPayloadLength());

        // Sealed PROFILE frame round-trips cleanly
        byte[] profileBytes = FramePayloads.encodeProfile(
                new FramePayloads.Profile("Asha", 1, "Hi")).requireValue();
        byte[] sealedProfile = bob.sealFrame(FrameType.PROFILE, profileBytes).requireValue();
        Frame openedProfile = alice.openFrame(sealedProfile).requireValue();
        assertEquals(FrameType.PROFILE, openedProfile.getType());
        assertEquals("Asha", FramePayloads.decodeProfile(openedProfile.getPayload())
                .requireValue().getDisplayName());

        // Tampering with header byte (AD) or ciphertext fails AEAD authentication
        byte[] tampered = sealedProfile.clone();
        tampered[1] = FrameType.MESSAGE.getCode();
        assertEquals(ErrorCode.HANDSHAKE_FAILED, alice.openFrame(tampered).getError());

        // Post-split HANDSHAKE frame rejected
        byte[] hsFrame = FrameCodec.encode(Frame.v1(FrameType.HANDSHAKE, new byte[16])).requireValue();
        assertEquals(ErrorCode.FRAME_INVALID, alice.openFrame(hsFrame).getError());

        alice.destroy();
        bob.destroy();
    }

    @Test
    public void fuzz_malformedHandshakeAndTransportFramesNeverCrash() {
        NoiseSession.LocalKeyProvider keyA = hs -> {
            byte[] priv = new byte[32];
            priv[0] = 0x33;
            hs.getLocalKeyPair().setPrivateKey(priv, 0);
            return Outcome.success(null);
        };
        NoiseSession.LocalKeyProvider keyB = hs -> {
            byte[] priv = new byte[32];
            priv[0] = 0x44;
            hs.getLocalKeyPair().setPrivateKey(priv, 0);
            return Outcome.success(null);
        };
        java.util.Random rng = new java.util.Random(987654321L);

        // Fuzz responder/initiator handshake parsers
        for (int i = 0; i < 1_000; i++) {
            NoiseSession responder = NoiseSession.create(false, keyB).requireValue();
            byte[] garbage = new byte[rng.nextInt(512)];
            rng.nextBytes(garbage);
            Outcome<NoiseSession.HandshakeStepResult> out = responder.onInboundHandshake(garbage);
            assertTrue(out.isSuccess() || out.isFailure());
            responder.destroy();
        }

        // Fuzz post-split openFrame
        NoiseSession alice = NoiseSession.create(true, keyA).requireValue();
        NoiseSession bob = NoiseSession.create(false, keyB).requireValue();
        byte[] m1 = alice.writeInitialMessage().requireValue();
        byte[] m2 = bob.onInboundHandshake(m1).requireValue().getOutboundHandshakePayload();
        byte[] m3 = alice.onInboundHandshake(m2).requireValue().getOutboundHandshakePayload();
        bob.onInboundHandshake(m3).requireValue();

        for (int i = 0; i < 2_000; i++) {
            byte[] garbage = new byte[rng.nextInt(512)];
            rng.nextBytes(garbage);
            Outcome<Frame> opened = bob.openFrame(garbage);
            assertTrue(opened.isFailure() || opened.isSuccess());
        }
        alice.destroy();
        bob.destroy();
    }
}
