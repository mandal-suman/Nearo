package com.nearo.app.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SanitizerTest {

    @Test
    public void sanitizeDisplayName_stripsControlAndBidiChars() {
        String dirty = " \u202EAlice\u0000\u0007\u2066\nBob\u200F ";
        assertEquals("Alice Bob", Sanitizer.sanitizeDisplayName(dirty));
    }

    @Test
    public void sanitizeDisplayName_enforces24CodePointLimitWithoutSplittingSurrogates() {
        String emoji = "\uD83D\uDE00"; // 1 code point, 2 UTF-16 chars
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            sb.append(emoji);
        }
        String sanitized = Sanitizer.sanitizeDisplayName(sb.toString());
        assertEquals(24, Sanitizer.codePointLength(sanitized));
        assertEquals(48, sanitized.length());
    }

    @Test
    public void sanitizeBio_preservesNewlinesAndEnforces140Chars() {
        String raw = "Line 1\r\nLine 2\u202E\u0008";
        assertEquals("Line 1\nLine 2", Sanitizer.sanitizeBio(raw));

        String longBio = "a".repeat(200);
        assertEquals(140, Sanitizer.codePointLength(Sanitizer.sanitizeBio(longBio)));
    }

    @Test
    public void sanitizeMessage_handlesNullEmptyAnd1000Limit() {
        assertEquals("", Sanitizer.sanitizeMessage(null));
        assertEquals("", Sanitizer.sanitizeMessage("   \u202E\u0000  "));
        String longMsg = "x".repeat(1200);
        assertEquals(1000, Sanitizer.codePointLength(Sanitizer.sanitizeMessage(longMsg)));
    }
}
