package com.nearo.app.spike;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java latency percentile and GATT status counter for Phase 1 spike test runs.
 */
public final class SpikeStats {

    private final List<Long> latenciesMs = new ArrayList<>();
    private final Map<Integer, Integer> statusCounts = new LinkedHashMap<>();

    public void reset() {
        latenciesMs.clear();
        statusCounts.clear();
    }

    public void recordLatency(long elapsedMs) {
        latenciesMs.add(Math.max(0L, elapsedMs));
    }

    public void recordStatus(int status) {
        Integer existing = statusCounts.get(status);
        statusCounts.put(status, existing == null ? 1 : existing + 1);
    }

    public int sampleCount() {
        return latenciesMs.size();
    }

    public long medianMs() {
        if (latenciesMs.isEmpty()) {
            return 0L;
        }
        List<Long> sorted = new ArrayList<>(latenciesMs);
        Collections.sort(sorted);
        int n = sorted.size();
        if ((n & 1) == 1) {
            return sorted.get(n / 2);
        }
        return (sorted.get((n / 2) - 1) + sorted.get(n / 2)) / 2L;
    }

    public long p95Ms() {
        if (latenciesMs.isEmpty()) {
            return 0L;
        }
        List<Long> sorted = new ArrayList<>(latenciesMs);
        Collections.sort(sorted);
        int idx = (int) Math.ceil(0.95 * sorted.size()) - 1;
        idx = Math.max(0, Math.min(idx, sorted.size() - 1));
        return sorted.get(idx);
    }

    @NonNull
    public String formatStatusCounts() {
        if (statusCounts.isEmpty()) {
            return "none";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, Integer> entry : statusCounts.entrySet()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(entry.getKey()).append('x').append(entry.getValue());
        }
        return sb.toString();
    }
}
