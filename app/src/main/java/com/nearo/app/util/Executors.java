package com.nearo.app.util;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;

/**
 * Application-wide executors and main-thread dispatch helper.
 *
 * <p>Each background domain uses a dedicated single-thread executor so operations within that
 * domain execute sequentially without shared-state locking bugs:
 * <ul>
 *   <li>{@code nearo-ble}: serializes all Android BLE API calls and GATT binder callbacks.</li>
 *   <li>{@code nearo-msg}: runs session state machines, Noise operations, framing, and outbox logic.</li>
 *   <li>{@code nearo-db}: handles local database reads/writes off the main thread.</li>
 * </ul>
 */
public final class Executors {

    private final ScheduledExecutorService bleExecutor;
    private final ScheduledExecutorService msgExecutor;
    private final ExecutorService dbExecutor;

    @Nullable
    private volatile Handler mainHandler;
    private final Object mainHandlerLock = new Object();

    public Executors() {
        this.bleExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                namedThreadFactory("nearo-ble"));
        this.msgExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                namedThreadFactory("nearo-msg"));
        this.dbExecutor = java.util.concurrent.Executors.newSingleThreadExecutor(
                namedThreadFactory("nearo-db"));
    }

    @NonNull
    public ScheduledExecutorService ble() {
        return bleExecutor;
    }

    @NonNull
    public ScheduledExecutorService msg() {
        return msgExecutor;
    }

    @NonNull
    public ExecutorService db() {
        return dbExecutor;
    }

    /**
     * Returns a {@link Handler} bound to the Android main looper (created lazily so pure JVM
     * tests can construct {@link Executors} if needed without touching Android's {@link Looper}).
     */
    @NonNull
    public Handler mainHandler() {
        Handler handler = mainHandler;
        if (handler == null) {
            synchronized (mainHandlerLock) {
                handler = mainHandler;
                if (handler == null) {
                    handler = new Handler(Looper.getMainLooper());
                    mainHandler = handler;
                }
            }
        }
        return handler;
    }

    public void postToMain(@NonNull Runnable task) {
        Objects.requireNonNull(task, "task must not be null");
        mainHandler().post(task);
    }

    public void postToMainDelayed(@NonNull Runnable task, long delayMillis) {
        Objects.requireNonNull(task, "task must not be null");
        mainHandler().postDelayed(task, delayMillis);
    }

    public void shutdown() {
        bleExecutor.shutdown();
        msgExecutor.shutdown();
        dbExecutor.shutdown();
    }

    @NonNull
    private static ThreadFactory namedThreadFactory(@NonNull String threadName) {
        return runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(false);
            return thread;
        };
    }
}
