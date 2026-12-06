package com.nearo.app.spike;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SpikeStatsTest {

    @Test
    public void percentiles_handleEmptySingleOddAndEvenSamples() {
        SpikeStats stats = new SpikeStats();
        assertEquals(0L, stats.medianMs());
        assertEquals(0L, stats.p95Ms());

        stats.recordLatency(420L);
        assertEquals(420L, stats.medianMs());
        assertEquals(420L, stats.p95Ms());

        stats.recordLatency(100L);
        stats.recordLatency(200L);
        // Sorted: [100, 200, 420]
        assertEquals(200L, stats.medianMs());
        assertEquals(420L, stats.p95Ms());

        stats.recordLatency(300L);
        // Sorted: [100, 200, 300, 420] -> median = (200 + 300) / 2 = 250
        assertEquals(250L, stats.medianMs());
        assertEquals(420L, stats.p95Ms());
    }

    @Test
    public void p95_selectsNearestRankAcrossTwentySamples() {
        SpikeStats stats = new SpikeStats();
        for (long i = 20; i >= 1; i--) {
            stats.recordLatency(i * 10L);
        }
        // Sorted: 10..200. Even count=20 -> median = (100+110)/2 = 105; ceil(0.95*20)=19 -> 190
        assertEquals(105L, stats.medianMs());
        assertEquals(190L, stats.p95Ms());
    }

    @Test
    public void statusSummary_tracksCountsInOrder() {
        SpikeStats stats = new SpikeStats();
        assertEquals("none", stats.formatStatusCounts());

        stats.recordStatus(133);
        stats.recordStatus(8);
        stats.recordStatus(133);
        assertEquals("133x2, 8x1", stats.formatStatusCounts());

        stats.reset();
        assertEquals(0L, stats.medianMs());
        assertEquals("none", stats.formatStatusCounts());
    }
}
