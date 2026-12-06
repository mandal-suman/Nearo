package com.nearo.app.ui.qr;

import android.graphics.Bitmap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Offline QR code encoding and decoding powered by ZXing {@code core} (zero network access).
 */
public final class QrBitmapCodec {

    private static final int COLOR_DARK = 0xFF171717;
    private static final int COLOR_LIGHT = 0xFFFFFFFF;

    private QrBitmapCodec() {
    }

    @NonNull
    public static BitMatrix encodeMatrix(@NonNull String payload, int sizePx) throws WriterException {
        return new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx);
    }

    @Nullable
    public static Bitmap encodeBitmap(@NonNull String payload, int sizePx) {
        try {
            BitMatrix matrix = encodeMatrix(payload, sizePx);
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                int rowOffset = y * w;
                for (int x = 0; x < w; x++) {
                    pixels[rowOffset + x] = matrix.get(x, y) ? COLOR_DARK : COLOR_LIGHT;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, w, 0, 0, w, h);
            return bmp;
        } catch (WriterException | IllegalArgumentException e) {
            return null;
        }
    }

    @Nullable
    public static String decodeYuvPlane(
            @NonNull byte[] yPlane,
            int width,
            int height) {
        try {
            PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(
                    yPlane, width, height, 0, 0, width, height, false);
            BinaryBitmap binary = new BinaryBitmap(new HybridBinarizer(source));
            MultiFormatReader reader = new MultiFormatReader();
            Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
            Result result = reader.decode(binary, hints);
            return result.getText();
        } catch (Exception e) {
            return null;
        }
    }
}
