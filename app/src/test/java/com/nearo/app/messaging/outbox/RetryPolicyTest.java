package com.nearo.app.messaging.outbox;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class RetryPolicyTest {

    @Test
    public void standardPolicy_computesCappedExponentialBackoffAndRetryCap() {
        RetryPolicy policy = RetryPolicy.standard();
        assertTrue(policy.isAutoRetryEnabled());
        assertEquals(5, policy.getMaxRetries());

        assertTrue(policy.canRetry(0));
        assertTrue(policy.canRetry(4));
        assertFalse(policy.canRetry(5));

        assertEquals(2_000L, policy.delayForAttempt(0));
        assertEquals(4_000L, policy.delayForAttempt(1));
        assertEquals(8_000L, policy.delayForAttempt(2));
        assertEquals(16_000L, policy.delayForAttempt(3));
        assertEquals(32_000L, policy.delayForAttempt(4));
        assertEquals(60_000L, policy.delayForAttempt(5));
        assertEquals(60_000L, policy.delayForAttempt(30));

        assertEquals(1_002_000L, policy.nextRetryAt(0, 1_000_000L));
        assertEquals(1_015_000L, policy.ackDeadline(1_000_000L));
    }

    @Test
    public void noAutoRetryPolicy_disablesRetriesAndAckDeadlines() {
        RetryPolicy policy = RetryPolicy.noAutoRetry();
        assertFalse(policy.isAutoRetryEnabled());
        assertFalse(policy.canRetry(0));
        assertEquals(0L, policy.delayForAttempt(0));
        assertEquals(0L, policy.ackDeadline(5000L));
    }

    @Test
    public void constructor_rejectsNegativeValues() {
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(-1, 1000, 5000, 1000));
        assertThrows(IllegalArgumentException.class, () -> new RetryPolicy(1, -1, 5000, 1000));
    }
}
