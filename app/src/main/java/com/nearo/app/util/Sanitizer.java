package com.nearo.app.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Sanitizes user-supplied and peer-received text before validation, storage, or display.
 *
 * <p>Strips control characters and Unicode bidirectional formatting/override characters
 * (which can disguise text direction or spoof UI labels) and enforces character caps without
 * splitting UTF-16 surrogate pairs.
 */
public final class Sanitizer {

    public static final int MAX_DISPLAY_NAME_CHARS = 24;
    public static final int MAX_BIO_CHARS = 140;
    public static final int MAX_MESSAGE_CHARS = 1000;

    private Sanitizer() {
    }

    @NonNull
    public static String sanitizeDisplayName(@Nullable String raw) {
        return sanitize(raw, MAX_DISPLAY_NAME_CHARS, false);
    }

    @NonNull
    public static String sanitizeBio(@Nullable String raw) {
        return sanitize(raw, MAX_BIO_CHARS, true);
    }

    @NonNull
    public static String sanitizeMessage(@Nullable String raw) {
        return sanitize(raw, MAX_MESSAGE_CHARS, true);
    }

    /**
     * Strips disallowed control and bidi characters, trims outer whitespace, and caps length to
     * {@code maxCodePoints} Unicode code points.
     */
    @NonNull
    public static String sanitize(@Nullable String raw, int maxCodePoints, boolean allowNewlines) {
        if (raw == null || raw.isEmpty() || maxCodePoints <= 0) {
            return "";
        }

        StringBuilder sb = new StringBuilder(Math.min(raw.length(), maxCodePoints * 2));
        boolean prevWasSpace = false;

        int i = 0;
        final int len = raw.length();
        while (i < len) {
            int cp = raw.codePointAt(i);
            int charCount = Character.charCount(cp);
            i += charCount;

            if (cp == '\r') {
                // Collapse CRLF into a single newline (or space for single-line fields).
                if (i < len && raw.charAt(i) == '\n') {
                    i++;
                }
                if (allowNewlines) {
                    sb.append('\n');
                    prevWasSpace = false;
                } else if (!prevWasSpace) {
                    sb.append(' ');
                    prevWasSpace = true;
                }
                continue;
            }

            if (cp == '\n') {
                if (allowNewlines) {
                    sb.append('\n');
                    prevWasSpace = false;
                } else if (!prevWasSpace) {
                    sb.append(' ');
                    prevWasSpace = true;
                }
                continue;
            }

            if (cp == '\t' && !allowNewlines) {
                if (!prevWasSpace) {
                    sb.append(' ');
                    prevWasSpace = true;
                }
                continue;
            }

            if (isDisallowedCodePoint(cp)) {
                continue;
            }

            sb.appendCodePoint(cp);
            prevWasSpace = (cp == ' ');
        }

        String trimmed = sb.toString().trim();
        return truncateCodePoints(trimmed, maxCodePoints);
    }

    /**
     * Counts Unicode code points (each emoji or surrogate pair counts as 1 character).
     */
    public static int codePointLength(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return text.codePointCount(0, text.length());
    }

    @NonNull
    public static String truncateCodePoints(@NonNull String text, int maxCodePoints) {
        if (maxCodePoints <= 0 || text.isEmpty()) {
            return "";
        }
        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }
        int endIndex = text.offsetByCodePoints(0, maxCodePoints);
        return text.substring(0, endIndex);
    }

    private static boolean isDisallowedCodePoint(int cp) {
        if (Character.getType(cp) == Character.CONTROL) {
            return true;
        }
        // Reject line/paragraph separators that act like stealth newlines in single/multi-line UI.
        if (cp == 0x2028 || cp == 0x2029) {
            return true;
        }
        // Reject Unicode bidirectional marks, embeddings, overrides, and isolates.
        return cp == 0x061C
                || cp == 0x200E
                || cp == 0x200F
                || (cp >= 0x202A && cp <= 0x202E)
                || (cp >= 0x2066 && cp <= 0x2069)
                || cp == 0xFEFF;
    }
}
