package com.nearo.app.shield;

import org.junit.Test;

import java.util.Random;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NearoShieldEngineTest {

    @Test
    public void neutralIdentityAndDiscussionStayAllowed() {
        ShieldPolicy policy = ShieldPolicy.defaultEnabled();
        String[] neutralSamples = {
                "My Hindu, Muslim, Christian, and Sikh friends are meeting at campus.",
                "We are reading the history of caste discrimination in India.",
                "Discussion about Dalit and Brahmin communities in sociology class.",
                "Indian and Pakistani students joined the same study group.",
                "Respect all religions and oppose hate speech.",
                "Let us stop hate against any nationality or caste.",
                "मेरे हिंदू और मुस्लिम दोस्त कल मिलेंगे।",
                "दलित और आदिवासी इतिहास पर चर्चा हो रही है।",
                "મારા હિન્દુ અને મુસ્લિમ મિત્રો આવશે.",
                "भारतीय और नेपाली छात्र साथ पढ़ते हैं।"
        };

        for (String sample : neutralSamples) {
            ShieldDecision d = NearoShieldEngine.evaluate(sample, policy);
            assertEquals("Expected ALLOW for neutral sample: " + sample,
                    ShieldAction.ALLOW, d.getAction());
            assertEquals(ShieldCategory.NONE, d.getCategory());
        }
    }

    @Test
    public void directThreatsDetectedAcrossLanguages() {
        ShieldPolicy policy = ShieldPolicy.defaultEnabled();
        String[] threats = {
                "i will kill you tonight",
                "tujhe maar dunga",
                "तझे नहीं, तुझे मार दूंगा",
                "હું તને મારી નાખીશ"
        };

        for (String threat : threats) {
            ShieldDecision d = NearoShieldEngine.evaluate(threat, policy);
            assertEquals("Expected BLOCK for threat: " + threat,
                    ShieldAction.BLOCK, d.getAction());
            assertEquals(ShieldCategory.THREAT, d.getCategory());
            assertFalse(d.getReasonCode().contains(threat));
        }
    }

    @Test
    public void targetedHatePredicatesDetectedByCategory() {
        ShieldPolicy policy = ShieldPolicy.defaultEnabled();

        ShieldDecision rel = NearoShieldEngine.evaluate("all muslims should be killed", policy);
        assertEquals(ShieldAction.BLOCK, rel.getAction());
        assertEquals(ShieldCategory.HATE_RELIGION, rel.getCategory());

        ShieldDecision caste = NearoShieldEngine.evaluate("dalits are inferior and should die", policy);
        assertEquals(ShieldAction.BLOCK, caste.getAction());
        assertEquals(ShieldCategory.HATE_CASTE, caste.getCategory());

        ShieldDecision nat = NearoShieldEngine.evaluate("throw out all pakistani people", policy);
        assertEquals(ShieldAction.BLOCK, nat.getAction());
        assertEquals(ShieldCategory.HATE_NATIONALITY, nat.getCategory());

        ShieldDecision hi = NearoShieldEngine.evaluate("सभी हिंदू भगाओ", policy);
        assertEquals(ShieldAction.BLOCK, hi.getAction());
        assertEquals(ShieldCategory.HATE_RELIGION, hi.getCategory());

        ShieldDecision gu = NearoShieldEngine.evaluate("બધા દલિત ભગાડો", policy);
        assertEquals(ShieldAction.BLOCK, gu.getAction());
        assertEquals(ShieldCategory.HATE_CASTE, gu.getCategory());
    }

    @Test
    public void obfuscationZeroWidthHomoglyphsAndSeparatorsDetected() {
        ShieldPolicy policy = ShieldPolicy.defaultEnabled();

        // Zero-width spaces inside keyword
        assertEquals(ShieldAction.BLOCK,
                NearoShieldEngine.evaluate("i will k\u200Bi\u200Bl\u200Bl you", policy).getAction());

        // Dot-separated letters
        assertEquals(ShieldAction.BLOCK,
                NearoShieldEngine.evaluate("i will k.i.l.l you", policy).getAction());

        // Cyrillic homoglyph 'і' + leetspeak '!'
        assertEquals(ShieldAction.BLOCK,
                NearoShieldEngine.evaluate("i w\u0456ll k!ll you", policy).getAction());

        // Discussion marker downgrades direct threat phrase to WARN instead of hard BLOCK
        ShieldDecision quoted = NearoShieldEngine.evaluate(
                "The article reported that someone wrote i will kill you", policy);
        assertEquals(ShieldAction.WARN, quoted.getAction());
        assertEquals(ShieldCategory.THREAT, quoted.getCategory());
    }

    @Test
    public void profanityPolicyIsIndependentAndDisabledAllowsAll() {
        String sample = "That was damn stupid";
        assertEquals(ShieldAction.ALLOW,
                NearoShieldEngine.evaluate(sample, ShieldPolicy.defaultEnabled()).getAction());

        ShieldDecision strict = NearoShieldEngine.evaluate(
                sample, ShieldPolicy.strictWithProfanityWarn());
        assertEquals(ShieldAction.WARN, strict.getAction());
        assertEquals(ShieldCategory.PROFANITY, strict.getCategory());

        assertEquals(ShieldAction.ALLOW,
                NearoShieldEngine.evaluate("i will kill you", ShieldPolicy.disabled()).getAction());
    }

    @Test
    public void scriptDetectionOversizeAndFuzzNeverThrow() {
        Set<TextNormalizer.Script> mixed = TextNormalizer.detectScripts("Hello नमस्ते નમસ્તે");
        assertTrue(mixed.contains(TextNormalizer.Script.LATIN));
        assertTrue(mixed.contains(TextNormalizer.Script.DEVANAGARI));
        assertTrue(mixed.contains(TextNormalizer.Script.GUJARATI));

        String tooLong = "a".repeat(NearoShieldEngine.MAX_INPUT_CHARS + 5);
        ShieldDecision over = NearoShieldEngine.evaluate(tooLong, ShieldPolicy.defaultEnabled());
        assertEquals(ShieldAction.WARN, over.getAction());
        assertEquals("input_exceeds_max_length", over.getReasonCode());

        String longWithThreat = "a ".repeat(510) + "i will kill you";
        ShieldDecision overThreat = NearoShieldEngine.evaluate(
                longWithThreat, ShieldPolicy.defaultEnabled());
        assertEquals(ShieldAction.BLOCK, overThreat.getAction());
        assertEquals(ShieldCategory.THREAT, overThreat.getCategory());

        // Word-boundary protection prevents substring false positives in benign text.
        String[] benignSubstrings = {
                "Kumar Jain attended the lecture today.",
                "We saw a gander near the campus pond.",
                "Her research examines जातिगत equality in schools."
        };
        for (String sample : benignSubstrings) {
            ShieldDecision d = NearoShieldEngine.evaluate(sample, ShieldPolicy.defaultEnabled());
            assertEquals("Expected ALLOW for benign substring sample: " + sample,
                    ShieldAction.ALLOW, d.getAction());
        }

        Random rng = new Random(0x511E1DL);
        ShieldPolicy policy = ShieldPolicy.strictWithProfanityWarn();
        for (int i = 0; i < 2_000; i++) {
            int len = rng.nextInt(120);
            StringBuilder sb = new StringBuilder(len);
            for (int j = 0; j < len; j++) {
                sb.append((char) rng.nextInt(0x0B00));
            }
            ShieldDecision d = NearoShieldEngine.evaluate(sb.toString(), policy);
            assertTrue(d.getAction() != null && d.getCategory() != null);
        }
    }
}
