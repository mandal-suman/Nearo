package com.nearo.app.shield;

import androidx.annotation.NonNull;

import java.util.Objects;
import java.util.Set;

/**
 * Redacted moderation outcome containing zero plaintext message content or matched substrings.
 */
public final class ShieldDecision {

    @NonNull private final ShieldAction action;
    @NonNull private final ShieldCategory category;
    @NonNull private final String reasonCode;
    @NonNull private final Set<TextNormalizer.Script> scripts;

    public ShieldDecision(
            @NonNull ShieldAction action,
            @NonNull ShieldCategory category,
            @NonNull String reasonCode,
            @NonNull Set<TextNormalizer.Script> scripts) {
        this.action = Objects.requireNonNull(action);
        this.category = Objects.requireNonNull(category);
        this.reasonCode = Objects.requireNonNull(reasonCode);
        this.scripts = Set.copyOf(Objects.requireNonNull(scripts));
    }

    @NonNull
    public static ShieldDecision allow(@NonNull Set<TextNormalizer.Script> scripts) {
        return new ShieldDecision(ShieldAction.ALLOW, ShieldCategory.NONE, "none", scripts);
    }

    @NonNull
    public ShieldAction getAction() {
        return action;
    }

    @NonNull
    public ShieldCategory getCategory() {
        return category;
    }

    @NonNull
    public String getReasonCode() {
        return reasonCode;
    }

    @NonNull
    public Set<TextNormalizer.Script> getScripts() {
        return scripts;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShieldDecision)) return false;
        ShieldDecision that = (ShieldDecision) o;
        return action == that.action
                && category == that.category
                && reasonCode.equals(that.reasonCode)
                && scripts.equals(that.scripts);
    }

    @Override
    public int hashCode() {
        return Objects.hash(action, category, reasonCode, scripts);
    }
}
