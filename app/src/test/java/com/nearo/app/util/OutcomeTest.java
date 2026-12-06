package com.nearo.app.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class OutcomeTest {

    @Test
    public void success_holdsValueAndHasNoError() {
        Outcome<String> outcome = Outcome.success("ready");

        assertTrue(outcome.isSuccess());
        assertFalse(outcome.isFailure());
        assertEquals("ready", outcome.getValueOrNull());
        assertEquals("ready", outcome.requireValue());
        assertNull(outcome.getError());
        assertNull(outcome.getMessage());
    }

    @Test
    public void success_allowsNullForVoidOutcome() {
        Outcome<Void> outcome = Outcome.success(null);

        assertTrue(outcome.isSuccess());
        assertFalse(outcome.isFailure());
        assertNull(outcome.getValueOrNull());
        assertNull(outcome.requireValue());
        assertNull(outcome.getError());
    }

    @Test
    public void failure_holdsErrorAndOptionalMessage() {
        Outcome<String> outcome = Outcome.failure(ErrorCode.CONNECT_TIMEOUT, "GATT timeout");

        assertFalse(outcome.isSuccess());
        assertTrue(outcome.isFailure());
        assertNull(outcome.getValueOrNull());
        assertEquals(ErrorCode.CONNECT_TIMEOUT, outcome.getError());
        assertEquals("GATT timeout", outcome.getMessage());
    }

    @Test
    public void failure_requireValueThrowsIllegalState() {
        Outcome<String> outcome = Outcome.failure(ErrorCode.PERMISSION_DENIED);

        IllegalStateException ex = assertThrows(IllegalStateException.class, outcome::requireValue);
        assertTrue(ex.getMessage().contains("PERMISSION_DENIED"));
    }

    @Test
    public void toString_doesNotLeakSuccessValue() {
        Outcome<String> secretOutcome = Outcome.success("sensitive-plaintext");

        assertFalse(secretOutcome.toString().contains("sensitive-plaintext"));
        assertEquals("Outcome{success}", secretOutcome.toString());
    }

    @Test
    public void equality_matchesSameStateAndDiffersOnDifferentOutcomes() {
        assertEquals(Outcome.success(42), Outcome.success(42));
        assertNotEquals(Outcome.success(42), Outcome.success(43));
        assertEquals(
                Outcome.failure(ErrorCode.FRAME_INVALID, "bad"),
                Outcome.failure(ErrorCode.FRAME_INVALID, "bad"));
        assertNotEquals(
                Outcome.failure(ErrorCode.FRAME_INVALID),
                Outcome.failure(ErrorCode.PEER_BLOCKED));
    }
}
