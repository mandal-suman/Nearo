package com.nearo.app.ui.qr;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.messaging.frame.ProtocolConstants;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class QrBitmapCodecTest {

    @Test
    public void qrMatrix_encodesAndDecodesFingerprintPayloadOffline() throws Exception {
        byte[] pub = new byte[32];
        new Random(123).nextBytes(pub);

        String payload = Fingerprint.encodeQrPayload(
                ProtocolConstants.PROTOCOL_VERSION, pub, "Suman").requireValue();

        BitMatrix matrix = QrBitmapCodec.encodeMatrix(payload, 256);
        int w = matrix.getWidth();
        int h = matrix.getHeight();
        int[] pixels = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                pixels[y * w + x] = matrix.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
            }
        }

        BinaryBitmap bitmap = new BinaryBitmap(
                new HybridBinarizer(new RGBLuminanceSource(w, h, pixels)));
        String decodedRaw = new QRCodeReader().decode(bitmap).getText();
        Fingerprint.QrPayload decoded = Fingerprint.decodeQrPayload(decodedRaw).requireValue();

        assertEquals("Suman", decoded.getDisplayName());
        assertArrayEquals(pub, decoded.getPublicKey());
    }
}
