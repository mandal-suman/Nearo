package com.nearo.app.domain.discovery;

/**
 * Coarse proximity buckets derived from smoothed RSSI ({@code project.md} §5A.B, {@code uiux.md}
 * §10.4). Never expose raw RSSI dBm or estimated meters in normal UI.
 */
public enum ProximityBucket {
    NEAR,
    MEDIUM,
    FAR;

    public static final int NEAR_THRESHOLD_DBM = -60;
    public static final int MEDIUM_THRESHOLD_DBM = -78;

    public static ProximityBucket fromSmoothedRssi(double smoothedRssiDbm) {
        if (smoothedRssiDbm >= NEAR_THRESHOLD_DBM) {
            return NEAR;
        }
        if (smoothedRssiDbm >= MEDIUM_THRESHOLD_DBM) {
            return MEDIUM;
        }
        return FAR;
    }
}
