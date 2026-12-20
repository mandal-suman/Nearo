package com.nearo.app.shield;

import androidx.annotation.NonNull;

import java.util.Objects;

/**
 * User-configurable on-device moderation policy with independent controls for hate/threats and
 * general profanity (ADR-0006).
 */
public final class ShieldPolicy {

    private final boolean enabled;
    @NonNull private final ShieldAction threatAction;
    @NonNull private final ShieldAction hateAction;
    @NonNull private final ShieldAction harassmentAction;
    @NonNull private final ShieldAction profanityAction;

    public ShieldPolicy(
            boolean enabled,
            @NonNull ShieldAction threatAction,
            @NonNull ShieldAction hateAction,
            @NonNull ShieldAction harassmentAction,
            @NonNull ShieldAction profanityAction) {
        this.enabled = enabled;
        this.threatAction = Objects.requireNonNull(threatAction);
        this.hateAction = Objects.requireNonNull(hateAction);
        this.harassmentAction = Objects.requireNonNull(harassmentAction);
        this.profanityAction = Objects.requireNonNull(profanityAction);
    }

    @NonNull
    public static ShieldPolicy defaultEnabled() {
        return new ShieldPolicy(
                true,
                ShieldAction.BLOCK,
                ShieldAction.BLOCK,
                ShieldAction.WARN,
                ShieldAction.ALLOW);
    }

    @NonNull
    public static ShieldPolicy strictWithProfanityWarn() {
        return new ShieldPolicy(
                true,
                ShieldAction.BLOCK,
                ShieldAction.BLOCK,
                ShieldAction.WARN,
                ShieldAction.WARN);
    }

    @NonNull
    public static ShieldPolicy disabled() {
        return new ShieldPolicy(
                false,
                ShieldAction.ALLOW,
                ShieldAction.ALLOW,
                ShieldAction.ALLOW,
                ShieldAction.ALLOW);
    }

    public boolean isEnabled() {
        return enabled;
    }

    @NonNull
    public ShieldAction getThreatAction() {
        return threatAction;
    }

    @NonNull
    public ShieldAction getHateAction() {
        return hateAction;
    }

    @NonNull
    public ShieldAction getHarassmentAction() {
        return harassmentAction;
    }

    @NonNull
    public ShieldAction getProfanityAction() {
        return profanityAction;
    }
}
