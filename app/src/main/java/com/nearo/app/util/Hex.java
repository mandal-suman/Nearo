package com.nearo.app.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Constant-shape hexadecimal encoding/decoding helpers for binary identifiers and keys.
 */
public final class Hex {

    private static final char[] HEX_CHARS = "0123456789abcdef".toCharArray();

    private Hex() {
    }

    @NonNull
    public static String encode(@NonNull byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX_CHARS[v >>> 4];
            out[i * 2 + 1] = HEX_CHARS[v & 0x0F];
        }
        return new String(out);
    }

    @Nullable
    public static byte[] decodeOrNull(@Nullable String hex) {
        if (hex == null || (hex.length() & 1) != 0) {
            return null;
        }
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(hex.charAt(i), 16);
            int lo = Character.digit(hex.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i / 2] = (byte) ((hi << 4) | lo);
        }
        return out;
    }
}
