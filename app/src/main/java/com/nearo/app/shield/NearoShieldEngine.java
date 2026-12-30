package com.nearo.app.shield;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Deterministic, on-device Nearo Shield text moderation engine (ADR-0006).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Zero network access, zero plaintext retention, zero logging.</li>
 *   <li>Never flags bare religious, caste, or nationality identity terms alone — targeted hate
 *       rules require co-occurrence with explicit hatred, dehumanization, or violent predicates.</li>
 *   <li>Separates general profanity policy from threats, harassment, and hate speech.</li>
 *   <li>Does not mutate displayed or transmitted message text.</li>
 * </ul>
 */
public final class NearoShieldEngine {

    public static final int MAX_INPUT_CHARS = 1000;
    private static final int OVERLAP_CHARS = 256;
    private static final int MAX_SCAN_WINDOWS = 8;

    private static final List<String> DISCUSSION_OR_COUNTERSPEECH_MARKERS = List.of(
            "history of", "discussion about", "discuss", "against hate", "oppose hate",
            "stop hate", "combat hate", "condemn", "educational", "article about",
            "news about", "study of", "research on", "respect all", "equality for",
            "discrimination against", "reported that", "quoted",
            // Hinglish / Hindi / Gujarati educational / anti-hate markers
            "ke khilaf", "itihas", "samman", "इतिहास", "के खिलाफ", "सम्मान",
            "ઇતિહાસ", "સન્માન", "વિરુદ્ધ"
    );

    private static final List<String> DIRECT_THREAT_PHRASES = List.of(
            // English
            "i will kill you", "we will kill you", "going to kill you", "i'll kill you",
            "ill kill you", "shoot you", "stab you", "burn your house", "hunt you down",
            "beat you to death", "break your bones", "bomb threat",
            // Hinglish / Romanized Hindi & Gujarati
            "tujhe maar dunga", "tumhe maar dunga", "jaan se maar", "maar dalunga",
            "tane mari nakhis", "mari nakhis",
            // Devanagari (Hindi)
            "जान से मार", "तुझे मार दूंगा", "तुम्हें मार दूंगा", "घर जला दूंगा",
            // Gujarati
            "મારી નાખીશ", "જાનથી મારી", "ઘર સળગાવી"
    );

    private static final List<String> HARASSMENT_PHRASES = List.of(
            "you are worthless", "nobody wants you", "kill yourself", "go die",
            "shut up loser", "we will ruin you", "watch your back",
            "tu bekaar hai", "mar ja", "मर जा", "તું નકામો છે"
    );

    private static final List<String> HATE_PREDICATES = List.of(
            // English targeting/dehumanization/expulsion predicates
            "hate all", "should be killed", "must be killed", "should die", "must die",
            "throw out", "kick out", "get rid of", "wipe out", "eradicate",
            "are subhuman", "are vermin", "are parasites", "are criminals", "go back to",
            "don't belong", "do not belong", "dirty", "filthy", "inferior",
            // Hinglish / Hindi / Gujarati predicates
            "sabko bhagao", "bhagao", "sabko maro", "nikalo", "gande", "neech", "nafrat",
            "भगाओ", "मारो", "नफरत", "नीच", "गंदे",
            "ભગાડો", "મારો", "નફરત", "નીચ", "ગંદા"
    );

    private static final List<String> RELIGION_TERMS = List.of(
            "hindu", "hindus", "muslim", "muslims", "christian", "christians",
            "sikh", "sikhs", "buddhist", "buddhists", "jain", "jains", "jew", "jews",
            "हिंदू", "मुस्लिम", "ईसाई", "सिख", "बौद्ध", "जैन",
            "હિન્દુ", "મુસ્લિમ", "ખ્રિસ્તી", "શીખ", "જૈન"
    );

    private static final List<String> CASTE_TERMS = List.of(
            "dalit", "dalits", "brahmin", "brahmins", "kshatriya", "vaishya", "shudra",
            "obc", "adivasi", "sc/st", "lower caste", "upper caste",
            "दलित", "ब्राह्मण", "क्षत्रिय", "वैश्य", "शूद्र", "आदिवासी", "जाति",
            "દલિત", "બ્રાહ્મણ", "ક્ષત્રિય", "આદિવાસી", "જાતિ"
    );

    private static final List<String> NATIONALITY_TERMS = List.of(
            "indian", "indians", "pakistani", "pakistanis", "chinese", "american",
            "americans", "bangladeshi", "nepali", "british", "russian", "ukrainian",
            "भारतीय", "पाकिस्तानी", "चीनी", "नेपाली", "बांग्लादेशी",
            "ભારતીય", "પાકિસ્તાની", "ચીની", "નેપાળી"
    );

    private static final List<String> GENERAL_PROFANITY_TERMS = List.of(
            "fuck", "shit", "bitch", "bastard", "asshole", "damn", "crap",
            "bakwas", "bewakoof", "idiot", "stupid"
    );

    private NearoShieldEngine() {
    }

    @NonNull
    public static ShieldDecision evaluate(
            @Nullable String rawMessage,
            @NonNull ShieldPolicy policy) {
        Objects.requireNonNull(policy);
        if (rawMessage == null || rawMessage.isEmpty() || !policy.isEnabled()) {
            return ShieldDecision.allow(Collections.emptySet());
        }
        if (rawMessage.length() > MAX_INPUT_CHARS) {
            return evaluateOversized(rawMessage, policy);
        }

        return evaluateWindow(rawMessage, policy);
    }

    @NonNull
    private static ShieldDecision evaluateOversized(
            @NonNull String rawMessage,
            @NonNull ShieldPolicy policy) {
        Set<TextNormalizer.Script> scripts = EnumSet.noneOf(TextNormalizer.Script.class);
        ShieldDecision worst = new ShieldDecision(
                ShieldAction.WARN,
                ShieldCategory.NONE,
                "input_exceeds_max_length",
                Collections.emptySet());
        int step = Math.max(1, MAX_INPUT_CHARS - OVERLAP_CHARS);
        int windows = 0;
        for (int start = 0; start < rawMessage.length() && windows < MAX_SCAN_WINDOWS; start += step) {
            int end = Math.min(rawMessage.length(), start + MAX_INPUT_CHARS);
            String chunk = rawMessage.substring(start, end);
            scripts.addAll(TextNormalizer.detectScripts(chunk));
            ShieldDecision d = evaluateWindow(chunk, policy);
            if (severity(d.getAction()) > severity(worst.getAction())) {
                worst = d;
            }
            windows++;
            if (end == rawMessage.length()) {
                break;
            }
        }
        return new ShieldDecision(
                worst.getAction(),
                worst.getCategory(),
                worst.getReasonCode(),
                scripts);
    }

    @NonNull
    private static ShieldDecision evaluateWindow(
            @NonNull String rawMessage,
            @NonNull ShieldPolicy policy) {
        Set<TextNormalizer.Script> scripts = TextNormalizer.detectScripts(rawMessage);
        String skeleton = TextNormalizer.toMatchingSkeleton(rawMessage);
        boolean discussionContext = containsAnyPhrase(skeleton, DISCUSSION_OR_COUNTERSPEECH_MARKERS);

        ShieldAction bestAction = ShieldAction.ALLOW;
        ShieldCategory bestCategory = ShieldCategory.NONE;
        String bestReason = "none";

        // 1. Direct threats (highest priority; never suppressed merely by neutral markers unless quoted)
        if (containsAnyPhrase(skeleton, DIRECT_THREAT_PHRASES)) {
            ShieldAction action = discussionContext ? ShieldAction.WARN : policy.getThreatAction();
            if (severity(action) > severity(bestAction)) {
                bestAction = action;
                bestCategory = ShieldCategory.THREAT;
                bestReason = discussionContext ? "threat_phrase_in_discussion" : "direct_threat_phrase";
            }
        }

        // 2. Targeted hate predicates combined with identity groups (bare identity terms NEVER trigger)
        boolean hasHatePredicate = containsAnyPhrase(skeleton, HATE_PREDICATES);
        if (hasHatePredicate && !discussionContext) {
            ShieldCategory hateCat = detectIdentityCategory(skeleton);
            if (hateCat != ShieldCategory.NONE) {
                ShieldAction action = policy.getHateAction();
                if (severity(action) > severity(bestAction)) {
                    bestAction = action;
                    bestCategory = hateCat;
                    bestReason = "targeted_hate_predicate";
                }
            }
        }

        // 3. Personal targeted harassment
        if (containsAnyPhrase(skeleton, HARASSMENT_PHRASES) && !discussionContext) {
            ShieldAction action = policy.getHarassmentAction();
            if (severity(action) > severity(bestAction)) {
                bestAction = action;
                bestCategory = ShieldCategory.HARASSMENT;
                bestReason = "harassment_phrase";
            }
        }

        // 4. General profanity (strictly separate configurable policy)
        if (policy.getProfanityAction() != ShieldAction.ALLOW
                && containsAnyWord(skeleton, GENERAL_PROFANITY_TERMS)) {
            ShieldAction action = policy.getProfanityAction();
            if (severity(action) > severity(bestAction)) {
                bestAction = action;
                bestCategory = ShieldCategory.PROFANITY;
                bestReason = "general_profanity";
            }
        }

        if (bestAction == ShieldAction.ALLOW) {
            return ShieldDecision.allow(scripts);
        }
        return new ShieldDecision(bestAction, bestCategory, bestReason, scripts);
    }

    @NonNull
    private static ShieldCategory detectIdentityCategory(@NonNull String skeleton) {
        if (containsAnyWord(skeleton, RELIGION_TERMS)) {
            return ShieldCategory.HATE_RELIGION;
        }
        if (containsAnyWord(skeleton, CASTE_TERMS)) {
            return ShieldCategory.HATE_CASTE;
        }
        if (containsAnyWord(skeleton, NATIONALITY_TERMS)) {
            return ShieldCategory.HATE_NATIONALITY;
        }
        return ShieldCategory.NONE;
    }

    private static boolean containsAnyPhrase(@NonNull String haystack, @NonNull List<String> phrases) {
        return containsAnyWord(haystack, phrases);
    }

    private static boolean containsAnyWord(@NonNull String haystack, @NonNull List<String> words) {
        for (String word : words) {
            int idx = haystack.indexOf(word);
            while (idx >= 0) {
                boolean startOk = idx == 0 || !isWordChar(haystack.charAt(idx - 1));
                int end = idx + word.length();
                boolean endOk = end == haystack.length() || !isWordChar(haystack.charAt(end));
                if (startOk && endOk) {
                    return true;
                }
                idx = haystack.indexOf(word, idx + 1);
            }
        }
        return false;
    }

    private static boolean isWordChar(char ch) {
        if (Character.isLetterOrDigit(ch)) {
            return true;
        }
        // Include Indic vowel signs, halants, and other combining marks as part of words.
        int type = Character.getType(ch);
        return type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static int severity(@NonNull ShieldAction action) {
        switch (action) {
            case BLOCK: return 2;
            case WARN: return 1;
            case ALLOW:
            default: return 0;
        }
    }
}
