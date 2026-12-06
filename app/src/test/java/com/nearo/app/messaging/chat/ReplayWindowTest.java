package com.nearo.app.messaging.chat;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ReplayWindowTest {

    @Test
    public void tryAccept_rejectsInvalidZeroOrOverflowSeq() {
        ReplayWindow w = new ReplayWindow();
        assertEquals(ReplayWindow.Acceptance.INVALID_SEQ, w.tryAccept(0L));
        assertEquals(ReplayWindow.Acceptance.INVALID_SEQ, w.tryAccept(-1L));
        assertEquals(ReplayWindow.Acceptance.INVALID_SEQ, w.tryAccept(0x1_0000_0000L));
    }

    @Test
    public void tryAccept_handlesOutOfOrderDuplicatesAndWindowBoundaries() {
        ReplayWindow w = new ReplayWindow();

        // Out-of-order within window
        assertEquals(ReplayWindow.Acceptance.ACCEPTED, w.tryAccept(5L));
        assertEquals(ReplayWindow.Acceptance.ACCEPTED, w.tryAccept(2L));
        assertEquals(ReplayWindow.Acceptance.ACCEPTED, w.tryAccept(4L));
        assertEquals(ReplayWindow.Acceptance.ACCEPTED, w.tryAccept(1L));
        assertEquals(ReplayWindow.Acceptance.DUPLICATE, w.tryAccept(4L));
        assertEquals(ReplayWindow.Acceptance.DUPLICATE, w.tryAccept(5L));

        // Boundary at 64 entries: highest = 65 -> window covers [2..65]
        assertEquals(ReplayWindow.Acceptance.ACCEPTED, w.tryAccept(65L));
        assertEquals(ReplayWindow.Acceptance.TOO_OLD, w.tryAccept(1L));
        assertEquals(ReplayWindow.Acceptance.ACCEPTED, w.tryAccept(3L));
        assertEquals(ReplayWindow.Acceptance.DUPLICATE, w.tryAccept(3L));

        // Large jump resets window safely
        assertEquals(ReplayWindow.Acceptance.ACCEPTED, w.tryAccept(200L));
        assertEquals(ReplayWindow.Acceptance.TOO_OLD, w.tryAccept(136L));
        assertEquals(ReplayWindow.Acceptance.ACCEPTED, w.tryAccept(137L));
    }
}
