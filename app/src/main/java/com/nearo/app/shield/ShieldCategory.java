package com.nearo.app.shield;

/**
 * Moderation policy categories (ADR-0006). Profanity is strictly separate from hate, threat, and
 * harassment categories.
 */
public enum ShieldCategory {
    NONE,
    THREAT,
    HARASSMENT,
    HATE_RELIGION,
    HATE_CASTE,
    HATE_NATIONALITY,
    PROFANITY
}
