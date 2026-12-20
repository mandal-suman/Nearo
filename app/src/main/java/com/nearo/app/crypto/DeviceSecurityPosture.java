package com.nearo.app.crypto;

import androidx.annotation.NonNull;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable snapshot of Nearo's local key-protection level and heuristic device risk signals.
 *
 * <p>Contains no key material, identifiers, or secrets; safe to surface as informational posture
 * indicators without claiming hardware attestation or tamper-proof guarantees.
 */
public final class DeviceSecurityPosture {

    @NonNull private final KeySecurityLevel keySecurityLevel;
    private final boolean strongBoxAvailable;
    @NonNull private final Set<DeviceRiskSignal> riskSignals;
    private final long evaluatedAtMs;

    public DeviceSecurityPosture(
            @NonNull KeySecurityLevel keySecurityLevel,
            boolean strongBoxAvailable,
            @NonNull Set<DeviceRiskSignal> riskSignals,
            long evaluatedAtMs) {
        this.keySecurityLevel = Objects.requireNonNull(keySecurityLevel);
        this.strongBoxAvailable = strongBoxAvailable;
        EnumSet<DeviceRiskSignal> copy = EnumSet.noneOf(DeviceRiskSignal.class);
        copy.addAll(Objects.requireNonNull(riskSignals));
        this.riskSignals = Collections.unmodifiableSet(copy);
        this.evaluatedAtMs = evaluatedAtMs;
    }

    @NonNull
    public KeySecurityLevel getKeySecurityLevel() {
        return keySecurityLevel;
    }

    public boolean isStrongBoxAvailable() {
        return strongBoxAvailable;
    }

    public boolean isHardwareBacked() {
        return keySecurityLevel.isHardwareBacked();
    }

    @NonNull
    public Set<DeviceRiskSignal> getRiskSignals() {
        return riskSignals;
    }

    public boolean hasWarnings() {
        return !riskSignals.isEmpty();
    }

    public long getEvaluatedAtMs() {
        return evaluatedAtMs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DeviceSecurityPosture)) return false;
        DeviceSecurityPosture that = (DeviceSecurityPosture) o;
        return strongBoxAvailable == that.strongBoxAvailable
                && evaluatedAtMs == that.evaluatedAtMs
                && keySecurityLevel == that.keySecurityLevel
                && riskSignals.equals(that.riskSignals);
    }

    @Override
    public int hashCode() {
        return Objects.hash(keySecurityLevel, strongBoxAvailable, riskSignals, evaluatedAtMs);
    }
}
