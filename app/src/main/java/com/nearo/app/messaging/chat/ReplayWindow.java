package com.nearo.app.messaging.chat;

/**
 * Bounded 64-entry sliding sequence-number window for replay and out-of-order protection per
 * sender within a conversation ({@code docs/protocol.md} §4.2–4.3).
 */
public final class ReplayWindow {

    public static final int WINDOW_SIZE = 64;

    public enum Acceptance {
        ACCEPTED,
        INVALID_SEQ,
        TOO_OLD,
        DUPLICATE
    }

    private long highestSeq;
    private long bitmap;

    public ReplayWindow() {
        this(0L);
    }

    public ReplayWindow(long seededHighestSeq) {
        if (seededHighestSeq > 0L) {
            this.highestSeq = seededHighestSeq;
            this.bitmap = 1L;
        } else {
            this.highestSeq = 0L;
            this.bitmap = 0L;
        }
    }

    public synchronized Acceptance tryAccept(long seq) {
        if (seq < 1L || seq > 0xFFFFFFFFL) {
            return Acceptance.INVALID_SEQ;
        }
        if (seq > highestSeq) {
            long shift = seq - highestSeq;
            if (shift >= WINDOW_SIZE) {
                bitmap = 1L;
            } else {
                bitmap = (bitmap << shift) | 1L;
            }
            highestSeq = seq;
            return Acceptance.ACCEPTED;
        }

        long diff = highestSeq - seq;
        if (diff >= WINDOW_SIZE) {
            return Acceptance.TOO_OLD;
        }
        long mask = 1L << diff;
        if ((bitmap & mask) != 0L) {
            return Acceptance.DUPLICATE;
        }
        bitmap |= mask;
        return Acceptance.ACCEPTED;
    }

    public synchronized long getHighestSeq() {
        return highestSeq;
    }
}
