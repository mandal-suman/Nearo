package com.nearo.app.spike;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Strict single-operation-at-a-time GATT queue.
 *
 * <p>Android's BLE stack drops or rejects overlapping GATT operations (write, descriptor write,
 * MTU request, service discovery). Each queued operation starts only after the previous callback
 * finishes (via {@link #onOpFinished()}) or hits its safety timeout.
 *
 * <p>All methods must be called on the {@code nearo-ble} single-thread executor.
 */
public final class GattOpQueue {

    public interface Op {
        @NonNull
        String name();

        /**
         * Starts the asynchronous GATT operation. Returns {@code true} if the stack accepted it
         * (meaning a callback is expected), or {@code false} if initiation failed immediately.
         */
        boolean start();
    }

    public interface FailureListener {
        void onOpFailed(@NonNull String opName, @NonNull String reason);
    }

    private final ScheduledExecutorService executor;
    private final long opTimeoutMs;
    @Nullable
    private final FailureListener failureListener;
    private final Queue<Op> queue = new ArrayDeque<>();

    @Nullable
    private Op activeOp;
    @Nullable
    private ScheduledFuture<?> timeoutFuture;
    private long activeGeneration = 0L;

    public GattOpQueue(
            @NonNull ScheduledExecutorService executor,
            long opTimeoutMs,
            @Nullable FailureListener failureListener) {
        this.executor = Objects.requireNonNull(executor);
        this.opTimeoutMs = opTimeoutMs;
        this.failureListener = failureListener;
    }

    public void enqueue(@NonNull Op op) {
        Objects.requireNonNull(op);
        queue.add(op);
        if (activeOp == null) {
            pumpNext();
        }
    }

    /**
     * Must be invoked from the GATT callback when the active operation completes (success or error).
     */
    public void onOpFinished() {
        if (activeOp == null) {
            return;
        }
        cancelTimer();
        activeOp = null;
        pumpNext();
    }

    public void clear() {
        cancelTimer();
        activeGeneration++;
        activeOp = null;
        queue.clear();
    }

    public int pendingCount() {
        return queue.size() + (activeOp != null ? 1 : 0);
    }

    private void pumpNext() {
        while (activeOp == null && !queue.isEmpty()) {
            Op next = queue.poll();
            if (next == null) {
                return;
            }
            activeOp = next;
            final long generation = ++activeGeneration;
            boolean started = false;
            try {
                started = next.start();
            } catch (RuntimeException ex) {
                notifyFailure(next.name(), ex.getClass().getSimpleName());
            }
            if (!started) {
                activeOp = null;
                notifyFailure(next.name(), "start() returned false");
                continue;
            }
            // Guard against lost Android BLE callbacks so the queue cannot wedge permanently.
            timeoutFuture = executor.schedule(() -> {
                if (activeOp == next && activeGeneration == generation) {
                    activeOp = null;
                    notifyFailure(next.name(), "operation timeout (" + opTimeoutMs + " ms)");
                    pumpNext();
                }
            }, opTimeoutMs, TimeUnit.MILLISECONDS);
        }
    }

    private void cancelTimer() {
        if (timeoutFuture != null) {
            timeoutFuture.cancel(false);
            timeoutFuture = null;
        }
    }

    private void notifyFailure(@NonNull String opName, @NonNull String reason) {
        if (failureListener != null) {
            failureListener.onOpFailed(opName, reason);
        }
    }
}
