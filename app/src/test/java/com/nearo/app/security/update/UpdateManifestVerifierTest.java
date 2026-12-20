package com.nearo.app.security.update;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class UpdateManifestVerifierTest {

    private static final long NOW_MS = 1_750_000_000_000L;
    private static final long DAY_MS = 86_400_000L;

    private static KeyPair generateP256KeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        return kpg.generateKeyPair();
    }

    private static byte[] sha256(byte[] data) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }

    private static byte[] signManifest(UpdateManifest manifest, KeyPair kp) throws Exception {
        byte[] unsigned = manifest.encodeUnsignedPayload();
        Signature sig = Signature.getInstance(UpdateManifestVerifier.SIGNATURE_ALGORITHM);
        sig.initSign(kp.getPrivate());
        sig.update(unsigned);
        return UpdateManifestVerifier.packEnvelope(unsigned, sig.sign());
    }

    private static UpdateManifest sampleManifest(int keyId, long versionCode, byte[] apkDigest, byte[] certDigest) {
        return new UpdateManifest(
                keyId,
                versionCode,
                9L,
                "1.4.0",
                1,
                1,
                NOW_MS - DAY_MS,
                NOW_MS + 90 * DAY_MS,
                apkDigest,
                certDigest,
                "https://github.com/mandal-suman/Nearo/releases/tag/v1.4.0");
    }

    @Test
    public void validManifestArtifactAndSignerPassAllChecks() throws Exception {
        KeyPair kp = generateP256KeyPair();
        byte[] apkBytes = "fake-release-apk-payload".getBytes(StandardCharsets.UTF_8);
        byte[] apkDigest = sha256(apkBytes);
        byte[] certDigest = sha256("release-cert".getBytes(StandardCharsets.UTF_8));

        UpdateManifest manifest = sampleManifest(1, 14L, apkDigest, certDigest);
        byte[] envelope = signManifest(manifest, kp);

        UpdateManifestVerifier verifier = new UpdateManifestVerifier(Map.of(1, kp.getPublic()));
        Outcome<UpdateManifest> result = verifier.verifyManifest(envelope, NOW_MS, 9L, 9L);
        assertTrue(result.isSuccess());
        assertEquals(manifest, result.requireValue());

        assertTrue(UpdateManifestVerifier.verifyArtifactDigest(
                result.requireValue(), new ByteArrayInputStream(apkBytes)).isSuccess());
        assertTrue(UpdateManifestVerifier.verifySignerContinuity(
                result.requireValue(), certDigest, certDigest).isSuccess());
    }

    @Test
    public void tamperedPayloadOrSignatureOrUnknownKeyIsRejected() throws Exception {
        KeyPair kp = generateP256KeyPair();
        KeyPair other = generateP256KeyPair();
        byte[] digest = sha256(new byte[]{1, 2, 3});
        UpdateManifest manifest = sampleManifest(1, 14L, digest, digest);
        byte[] envelope = signManifest(manifest, kp);

        UpdateManifestVerifier verifier = new UpdateManifestVerifier(Map.of(1, kp.getPublic()));

        // Flip one byte in versionCode
        byte[] tamperedPayload = envelope.clone();
        tamperedPayload[16] ^= 0x01;
        assertEquals(ErrorCode.CRYPTO_ERROR,
                verifier.verifyManifest(tamperedPayload, NOW_MS, 9L, 9L).getError());

        // Flip last byte in signature
        byte[] tamperedSig = envelope.clone();
        tamperedSig[tamperedSig.length - 1] ^= 0x01;
        assertEquals(ErrorCode.CRYPTO_ERROR,
                verifier.verifyManifest(tamperedSig, NOW_MS, 9L, 9L).getError());

        // Wrong signing key
        byte[] wrongSigner = signManifest(manifest, other);
        assertEquals(ErrorCode.CRYPTO_ERROR,
                verifier.verifyManifest(wrongSigner, NOW_MS, 9L, 9L).getError());

        // Unknown keyId
        byte[] unknownId = signManifest(sampleManifest(99, 14L, digest, digest), kp);
        assertEquals(ErrorCode.CRYPTO_ERROR,
                verifier.verifyManifest(unknownId, NOW_MS, 9L, 9L).getError());
    }

    @Test
    public void expiryFutureTimestampAndRollbackAreRejected() throws Exception {
        KeyPair kp = generateP256KeyPair();
        byte[] digest = sha256(new byte[]{4, 5, 6});
        UpdateManifestVerifier verifier = new UpdateManifestVerifier(Map.of(1, kp.getPublic()));

        UpdateManifest expired = new UpdateManifest(
                1, 14L, 9L, "1.4.0", 1, 1,
                NOW_MS - 10 * DAY_MS, NOW_MS - 1_000L, digest, digest, "");
        assertEquals(ErrorCode.CRYPTO_ERROR,
                verifier.verifyManifest(signManifest(expired, kp), NOW_MS, 9L, 9L).getError());

        UpdateManifest future = new UpdateManifest(
                1, 14L, 9L, "1.4.0", 1, 1,
                NOW_MS + 60 * 60_000L, NOW_MS + DAY_MS, digest, digest, "");
        assertEquals(ErrorCode.CRYPTO_ERROR,
                verifier.verifyManifest(signManifest(future, kp), NOW_MS, 9L, 9L).getError());

        UpdateManifest valid = sampleManifest(1, 14L, digest, digest);
        byte[] env = signManifest(valid, kp);
        // Rollback below installed versionCode
        assertEquals(ErrorCode.CRYPTO_ERROR,
                verifier.verifyManifest(env, NOW_MS, 15L, 15L).getError());
        // Rollback below highestSeenVersionCode even if installed is older
        assertEquals(ErrorCode.CRYPTO_ERROR,
                verifier.verifyManifest(env, NOW_MS, 9L, 15L).getError());
    }

    @Test
    public void keyRotationAcceptsNewAndRetiresOldKey() throws Exception {
        KeyPair oldKp = generateP256KeyPair();
        KeyPair newKp = generateP256KeyPair();
        byte[] digest = sha256(new byte[]{7, 8, 9});

        Map<Integer, PublicKey> transitionKeys = new HashMap<>();
        transitionKeys.put(1, oldKp.getPublic());
        transitionKeys.put(2, newKp.getPublic());
        UpdateManifestVerifier transition = new UpdateManifestVerifier(transitionKeys);

        assertTrue(transition.verifyManifest(
                signManifest(sampleManifest(1, 14L, digest, digest), oldKp), NOW_MS, 9L, 9L).isSuccess());
        assertTrue(transition.verifyManifest(
                signManifest(sampleManifest(2, 14L, digest, digest), newKp), NOW_MS, 9L, 9L).isSuccess());

        UpdateManifestVerifier retired = new UpdateManifestVerifier(Map.of(2, newKp.getPublic()));
        assertEquals(ErrorCode.CRYPTO_ERROR,
                retired.verifyManifest(signManifest(sampleManifest(1, 14L, digest, digest), oldKp),
                        NOW_MS, 9L, 9L).getError());
    }

    @Test
    public void artifactDigestAndSignerContinuityRejectMismatches() throws Exception {
        byte[] good = "good-apk".getBytes(StandardCharsets.UTF_8);
        byte[] bad = "evil-apk".getBytes(StandardCharsets.UTF_8);
        byte[] certA = sha256("certA".getBytes(StandardCharsets.UTF_8));
        byte[] certB = sha256("certB".getBytes(StandardCharsets.UTF_8));

        UpdateManifest manifest = sampleManifest(1, 14L, sha256(good), certA);
        assertEquals(ErrorCode.CRYPTO_ERROR,
                UpdateManifestVerifier.verifyArtifactDigest(
                        manifest, new ByteArrayInputStream(bad)).getError());
        assertEquals(ErrorCode.CRYPTO_ERROR,
                UpdateManifestVerifier.verifySignerContinuity(manifest, certB, certA).getError());
        assertEquals(ErrorCode.CRYPTO_ERROR,
                UpdateManifestVerifier.verifySignerContinuity(manifest, certA, certB).getError());
        assertEquals(ErrorCode.INVALID_INPUT,
                UpdateManifestVerifier.verifySignerContinuity(manifest, new byte[]{1}, certA).getError());
    }

    @Test
    public void malformedEnvelopesAndFuzzNeverThrow() throws Exception {
        KeyPair kp = generateP256KeyPair();
        byte[] digest = sha256(new byte[]{10});
        UpdateManifestVerifier verifier = new UpdateManifestVerifier(Map.of(1, kp.getPublic()));

        assertEquals(ErrorCode.FRAME_INVALID, verifier.verifyManifest(null, NOW_MS, 1L, 1L).getError());
        assertEquals(ErrorCode.FRAME_INVALID, verifier.verifyManifest(new byte[10], NOW_MS, 1L, 1L).getError());
        assertEquals(ErrorCode.FRAME_INVALID,
                verifier.verifyManifest(new byte[UpdateManifest.MAX_MANIFEST_BYTES + 1], NOW_MS, 1L, 1L).getError());

        byte[] env = signManifest(sampleManifest(1, 14L, digest, digest), kp);
        byte[] badMagic = env.clone();
        badMagic[0] = 'X';
        assertEquals(ErrorCode.FRAME_INVALID, verifier.verifyManifest(badMagic, NOW_MS, 9L, 9L).getError());

        byte[] badSchema = env.clone();
        badSchema[UpdateManifest.MAGIC.length] = 0x02;
        assertEquals(ErrorCode.UNSUPPORTED_VERSION, verifier.verifyManifest(badSchema, NOW_MS, 9L, 9L).getError());

        byte[] trailing = new byte[env.length + 1];
        System.arraycopy(env, 0, trailing, 0, env.length);
        assertEquals(ErrorCode.FRAME_INVALID, verifier.verifyManifest(trailing, NOW_MS, 9L, 9L).getError());

        Random rng = new Random(0xBEEFCAFE1234L);
        for (int i = 0; i < 3_000; i++) {
            byte[] data = new byte[rng.nextInt(300)];
            rng.nextBytes(data);
            verifier.verifyManifest(data, NOW_MS, 9L, 9L);
        }
    }
}
