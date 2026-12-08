package com.nearo.app.crypto;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.util.ErrorCode;

import org.junit.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class FingerprintTest {

    @Test
    public void safetyNumber_isDeterministicAndFormattedAsEightFiveDigitGroups() {
        byte[] keyA = new byte[32];
        new Random(1).nextBytes(keyA);
        byte[] keyB = Arrays.copyOf(keyA, 32);
        keyB[0] ^= 0x01;

        String fpA1 = Fingerprint.safetyNumber(keyA);
        String fpA2 = Fingerprint.safetyNumber(keyA);
        String fpB = Fingerprint.safetyNumber(keyB);

        assertEquals(fpA1, fpA2);
        assertNotEquals(fpA1, fpB);
        assertTrue(fpA1.matches("^\\d{5}( \\d{5}){7}$"));
    }

    @Test
    public void qrPayload_roundTripsAndSanitizesAndRejectsBadInputs() {
        byte[] pub = new byte[32];
        new Random(77).nextBytes(pub);

        String qr = Fingerprint.encodeQrPayload(
                ProtocolConstants.PROTOCOL_VERSION, pub, "Alice\u202E").requireValue();
        Fingerprint.QrPayload decoded = Fingerprint.decodeQrPayload(qr).requireValue();

        assertEquals(ProtocolConstants.PROTOCOL_VERSION, decoded.getVersion());
        assertArrayEquals(pub, decoded.getPublicKey());
        assertEquals("Alice", decoded.getDisplayName());

        assertEquals(ErrorCode.UNSUPPORTED_VERSION,
                Fingerprint.decodeQrPayload(qr.replace("NEARO:1:", "NEARO:2:")).getError());
        assertEquals(ErrorCode.FRAME_INVALID,
                Fingerprint.decodeQrPayload("BAD:1:abc:Alice").getError());
        assertEquals(ErrorCode.FRAME_INVALID,
                Fingerprint.decodeQrPayload(null).getError());
    }

    @Test
    public void fuzz_randomQrStringsNeverCrashDecoder() {
        Random rng = new Random(7777L);
        for (int i = 0; i < 3_000; i++) {
            int len = rng.nextInt(160);
            StringBuilder sb = new StringBuilder(len);
            if (rng.nextBoolean()) {
                sb.append("NEARO:1:");
            }
            for (int j = 0; j < len; j++) {
                sb.append((char) rng.nextInt(128));
            }
            com.nearo.app.util.Outcome<Fingerprint.QrPayload> out =
                    Fingerprint.decodeQrPayload(sb.toString());
            assertTrue(out.isSuccess() || out.isFailure());
        }
    }
}
