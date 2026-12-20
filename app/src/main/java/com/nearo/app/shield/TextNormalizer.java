package com.nearo.app.shield;

import androidx.annotation.NonNull;

import java.text.Normalizer;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * Pure-Java internal normalization, script detection, and confusable-skeleton builder (ADR-0006).
 *
 * <p>Outputs are used strictly for internal moderation matching and MUST NEVER replace displayed
 * or transmitted user text.
 */
public final class TextNormalizer {

    public enum Script {
        LATIN,
        DEVANAGARI,
        GUJARATI
    }

    private TextNormalizer() {
    }

    /**
     * Produces a canonical lowercase matching string: NFKC normalization, invisible/zero-width
     * removal, confusable lookalike &amp; leetspeak folding, separator de-obfuscation on short
     * single-letter runs, and 3+ repeated-letter collapsing.
     */
    @NonNull
    public static String toMatchingSkeleton(@NonNull String input) {
        String nfkc = Normalizer.normalize(input, Normalizer.Form.NFKC);
        StringBuilder folded = new StringBuilder(nfkc.length());

        for (int i = 0; i < nfkc.length(); i++) {
            char ch = nfkc.charAt(i);
            if (isInvisibleOrFormat(ch)) {
                continue;
            }
            char mapped = mapConfusable(ch);
            folded.append(mapped);
        }

        String lower = folded.toString().toLowerCase(Locale.ROOT);
        String collapsed = collapseElongation(lower);
        return collapseSpacedLetters(collapsed);
    }

    @NonNull
    public static Set<Script> detectScripts(@NonNull String input) {
        EnumSet<Script> scripts = EnumSet.noneOf(Script.class);
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) {
                scripts.add(Script.LATIN);
            } else if (ch >= '\u0900' && ch <= '\u097F') {
                scripts.add(Script.DEVANAGARI);
            } else if (ch >= '\u0A80' && ch <= '\u0AFF') {
                scripts.add(Script.GUJARATI);
            }
        }
        return scripts;
    }

    private static boolean isInvisibleOrFormat(char ch) {
        int type = Character.getType(ch);
        if (type == Character.FORMAT) {
            return true;
        }
        return ch == '\u200B' || ch == '\u200C' || ch == '\u200D'
                || ch == '\u2060' || ch == '\uFEFF' || ch == '\u00AD';
    }

    /**
     * UTS #39-inspired subset mapping common Cyrillic/Greek homoglyphs and ASCII leetspeak used
     * to evade lexical filters.
     */
    private static char mapConfusable(char ch) {
        switch (ch) {
            // Digits / symbols commonly substituted for Latin letters
            case '0': return 'o';
            case '1':
            case '!': return 'i';
            case '3': return 'e';
            case '4':
            case '@': return 'a';
            case '5':
            case '$': return 's';
            // Cyrillic homoglyphs
            case '\u0430': // а
            case '\u0410': return 'a';
            case '\u0435': // е
            case '\u0415': return 'e';
            case '\u043E': // о
            case '\u041E': return 'o';
            case '\u0440': // р
            case '\u0420': return 'p';
            case '\u0441': // с
            case '\u0421': return 'c';
            case '\u0443': // у
            case '\u0423': return 'y';
            case '\u0445': // х
            case '\u0425': return 'x';
            case '\u0456': // і
            case '\u0406': return 'i';
            case '\u043A': // к
            case '\u041A': return 'k';
            // Greek homoglyphs
            case '\u03B1': // α
            case '\u0391': return 'a';
            case '\u03BF': // ο
            case '\u039F': return 'o';
            case '\u03B5': // ε
            case '\u0395': return 'e';
            case '\u03B9': // ι
            case '\u0399': return 'i';
            default: return ch;
        }
    }

    /**
     * Collapses runs of 3 or more identical characters to 2 (keeps legitimate double letters like
     * "kill" intact while shrinking elongation obfuscation like "kiiiiillll" -> "kiill").
     */
    private static String collapseElongation(@NonNull String s) {
        StringBuilder out = new StringBuilder(s.length());
        int run = 0;
        char prev = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (i > 0 && ch == prev) {
                run++;
                if (run >= 3) {
                    continue;
                }
            } else {
                prev = ch;
                run = 1;
            }
            out.append(ch);
        }
        return out.toString();
    }

    /**
     * Joins single-character obfuscated runs separated by dots/hyphens/underscores
     * (e.g. "k.i.l.l" or "h-a-t-e") without merging normal words.
     */
    private static String collapseSpacedLetters(@NonNull String s) {
        String[] tokens = s.split("\\s+");
        StringBuilder result = new StringBuilder(s.length());
        for (int t = 0; t < tokens.length; t++) {
            if (t > 0) {
                result.append(' ');
            }
            String tok = tokens[t];
            if (isSingleLetterSeparated(tok)) {
                for (int i = 0; i < tok.length(); i++) {
                    char ch = tok.charAt(i);
                    if (ch != '.' && ch != '-' && ch != '_' && ch != '*') {
                        result.append(ch);
                    }
                }
            } else {
                result.append(tok);
            }
        }
        return result.toString();
    }

    private static boolean isSingleLetterSeparated(@NonNull String token) {
        if (token.length() < 3) {
            return false;
        }
        int letters = 0;
        int seps = 0;
        boolean expectLetter = true;
        for (int i = 0; i < token.length(); i++) {
            char ch = token.charAt(i);
            boolean isSep = ch == '.' || ch == '-' || ch == '_' || ch == '*';
            if (expectLetter) {
                if (!Character.isLetter(ch)) {
                    return false;
                }
                letters++;
            } else {
                if (!isSep) {
                    return false;
                }
                seps++;
            }
            expectLetter = !expectLetter;
        }
        return letters >= 3 && seps >= 2;
    }
}
