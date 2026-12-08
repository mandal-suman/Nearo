package com.nearo.app.domain.discovery;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.transport.DiscoveryConfig;
import com.nearo.app.transport.LinkEvent;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.transport.Transport;
import com.nearo.app.transport.TransportState;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Coordinates user-controlled discovery sessions, ephemeral ID rotation (every 15 min and per
 * session), auto-stop timeout (default 10 min), and TTL/RSSI aggregation on {@code msgExecutor}.
 */
public final class DiscoverySessionManager implements Transport.Listener {

    public interface StateObserver {
        void onStateChanged(@NonNull DiscoverySessionState state);
    }

    public static final long TICK_INTERVAL_MS = 1_000L;
    public static final long REFRESH_INDICATOR_MS = 2_000L;

    private final Transport transport;
    private final ScheduledExecutorService msgExecutor;
    private final Clock clock;
    private final EphemeralIdGenerator idGenerator;
    private final SightingAggregator aggregator;
    private final ScanThrottleGuard throttleGuard;
    private long sessionTimeoutMs;
    private final long rotationIntervalMs;

    private final List<StateObserver> observers = new ArrayList<>();

    private DiscoverySessionState.Status status = DiscoverySessionState.Status.INITIAL;
    private boolean discoverable = false;
    private boolean advertisingSupported = true;
    private boolean refreshing = false;
    private long sessionDeadlineMonoMs = 0L;
    @Nullable private byte[] currentEphemeralId;
    @Nullable private ErrorCode lastError;

    @Nullable private ScheduledFuture<?> timeoutFuture;
    @Nullable private ScheduledFuture<?> rotationFuture;
    @Nullable private ScheduledFuture<?> tickFuture;
    @Nullable private ScheduledFuture<?> refreshIndicatorFuture;

    public DiscoverySessionManager(
            @NonNull Transport transport,
            @NonNull ScheduledExecutorService msgExecutor,
            @NonNull Clock clock,
            @NonNull EphemeralIdGenerator idGenerator,
            @NonNull SightingAggregator aggregator,
            long sessionTimeoutMs,
            long rotationIntervalMs) {
        this.transport = Objects.requireNonNull(transport);
        this.msgExecutor = Objects.requireNonNull(msgExecutor);
        this.clock = Objects.requireNonNull(clock);
        this.idGenerator = Objects.requireNonNull(idGenerator);
        this.aggregator = Objects.requireNonNull(aggregator);
        this.throttleGuard = new ScanThrottleGuard(clock);
        this.sessionTimeoutMs = sessionTimeoutMs > 0
                ? sessionTimeoutMs
                : ProtocolConstants.DEFAULT_DISCOVERY_TIMEOUT_MS;
        this.rotationIntervalMs = rotationIntervalMs > 0
                ? rotationIntervalMs
                : ProtocolConstants.EPHEMERAL_ID_ROTATION_MS;
        this.transport.setListener(this);
    }

    public void setObserver(@Nullable StateObserver observer) {
        msgExecutor.execute(() -> {
            observers.clear();
            if (observer != null) {
                observers.add(observer);
            }
            publish();
        });
    }

    public void addObserver(@NonNull StateObserver observer) {
        Objects.requireNonNull(observer);
        msgExecutor.execute(() -> {
            if (!observers.contains(observer)) {
                observers.add(observer);
            }
            publishTo(observer, buildSnapshot());
        });
    }

    public void removeObserver(@NonNull StateObserver observer) {
        Objects.requireNonNull(observer);
        msgExecutor.execute(() -> observers.remove(observer));
    }

    public void updateEnvironment(boolean advertisingSupported, @Nullable DiscoverySessionState.Status envError) {
        msgExecutor.execute(() -> {
            this.advertisingSupported = advertisingSupported;
            if (envError != null && status == DiscoverySessionState.Status.DISCOVERING) {
                stopTimers();
                transport.stopDiscovery();
                aggregator.clear();
                status = envError;
                lastError = mapStatusToError(envError);
            } else if (envError != null && status == DiscoverySessionState.Status.INITIAL) {
                status = envError;
                lastError = mapStatusToError(envError);
            } else if (envError == null
                    && (status == DiscoverySessionState.Status.BLUETOOTH_DISABLED
                    || status == DiscoverySessionState.Status.PERMISSION_DENIED)) {
                status = DiscoverySessionState.Status.INITIAL;
                lastError = null;
            }
            publish();
        });
    }

    public void startSession() {
        msgExecutor.execute(() -> {
            if (status == DiscoverySessionState.Status.BLE_UNSUPPORTED) {
                publish();
                return;
            }
            if (!throttleGuard.tryAcquire()) {
                lastError = ErrorCode.RATE_LIMITED;
                publish();
                return;
            }
            stopTimers();
            lastError = null;
            refreshing = false;
            currentEphemeralId = idGenerator.nextId();
            sessionDeadlineMonoMs = clock.monotonicMillis() + sessionTimeoutMs;
            status = DiscoverySessionState.Status.DISCOVERING;

            startTransportWithCurrentConfig();
            scheduleTimers();
            publish();
        });
    }

    public void pauseSession() {
        msgExecutor.execute(() -> {
            if (status != DiscoverySessionState.Status.DISCOVERING) {
                return;
            }
            stopTimers();
            transport.stopDiscovery();
            refreshing = false;
            status = DiscoverySessionState.Status.PAUSED;
            publish();
        });
    }

    public void stopSession() {
        msgExecutor.execute(() -> {
            stopTimers();
            transport.stopDiscovery();
            aggregator.clear();
            clearCurrentEphemeralId();
            refreshing = false;
            sessionDeadlineMonoMs = 0L;
            status = DiscoverySessionState.Status.INITIAL;
            lastError = null;
            publish();
        });
    }

    public void setSessionTimeoutMinutes(int minutes) {
        long newTimeoutMs = Math.max(1, minutes) * 60_000L;
        msgExecutor.execute(() -> {
            this.sessionTimeoutMs = newTimeoutMs;
            if (status == DiscoverySessionState.Status.DISCOVERING) {
                sessionDeadlineMonoMs = clock.monotonicMillis() + newTimeoutMs;
                if (timeoutFuture != null) {
                    timeoutFuture.cancel(false);
                }
                timeoutFuture = msgExecutor.schedule(
                        this::onSessionTimeout, sessionTimeoutMs, TimeUnit.MILLISECONDS);
                publish();
            }
        });
    }

    public void setDiscoverable(boolean enabled) {
        msgExecutor.execute(() -> {
            if (this.discoverable == enabled) {
                return;
            }
            this.discoverable = enabled;
            if (status == DiscoverySessionState.Status.DISCOVERING) {
                currentEphemeralId = idGenerator.nextId();
                startTransportWithCurrentConfig();
            }
            publish();
        });
    }

    public void refreshNow() {
        msgExecutor.execute(() -> {
            if (status != DiscoverySessionState.Status.DISCOVERING) {
                startSession();
                return;
            }
            if (!throttleGuard.tryAcquire()) {
                // Keep existing long-lived scan running without hitting Android's 5-in-30s limit.
                aggregator.pruneExpired();
                publish();
                return;
            }
            refreshing = true;
            startTransportWithCurrentConfig();
            if (refreshIndicatorFuture != null) {
                refreshIndicatorFuture.cancel(false);
            }
            refreshIndicatorFuture = msgExecutor.schedule(() -> {
                refreshing = false;
                publish();
            }, REFRESH_INDICATOR_MS, TimeUnit.MILLISECONDS);
            publish();
        });
    }

    @Nullable
    public byte[] getCurrentEphemeralIdCopy() {
        return currentEphemeralId == null
                ? null
                : Arrays.copyOf(currentEphemeralId, currentEphemeralId.length);
    }

    @Override
    public void onSighting(@NonNull PeerSighting sighting) {
        msgExecutor.execute(() -> {
            if (status != DiscoverySessionState.Status.DISCOVERING) {
                return;
            }
            if (aggregator.onSighting(sighting)) {
                publish();
            }
        });
    }

    @Override
    public void onLinkEvent(@NonNull LinkEvent event) {
        // Handled in Phase 4.
    }

    @Override
    public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
        // Handled in Phase 4.
    }

    @Override
    public void onStateChanged(@NonNull TransportState state) {
        msgExecutor.execute(() -> {
            if (state.getStatus() == TransportState.Status.ERROR) {
                stopTimers();
                refreshing = false;
                ErrorCode err = state.getError();
                lastError = err;
                if (err == ErrorCode.BLE_UNSUPPORTED) {
                    status = DiscoverySessionState.Status.BLE_UNSUPPORTED;
                } else if (err == ErrorCode.PERMISSION_DENIED) {
                    status = DiscoverySessionState.Status.PERMISSION_DENIED;
                } else {
                    status = DiscoverySessionState.Status.FAILED;
                }
                publish();
            }
        });
    }

    private void rotateEphemeralId() {
        if (status != DiscoverySessionState.Status.DISCOVERING) {
            return;
        }
        currentEphemeralId = idGenerator.nextId();
        if (discoverable && advertisingSupported) {
            startTransportWithCurrentConfig();
        }
        publish();
    }

    private void onSessionTimeout() {
        if (status != DiscoverySessionState.Status.DISCOVERING) {
            return;
        }
        stopTimers();
        transport.stopDiscovery();
        refreshing = false;
        sessionDeadlineMonoMs = 0L;
        status = DiscoverySessionState.Status.PAUSED;
        publish();
    }

    private void onTick() {
        if (status != DiscoverySessionState.Status.DISCOVERING) {
            return;
        }
        aggregator.pruneExpired();
        publish();
    }

    private void startTransportWithCurrentConfig() {
        byte[] eph = currentEphemeralId != null ? currentEphemeralId : idGenerator.nextId();
        currentEphemeralId = eph;
        long remaining = Math.max(1_000L, sessionDeadlineMonoMs - clock.monotonicMillis());
        transport.startDiscovery(new DiscoveryConfig(
                true,
                discoverable && advertisingSupported,
                eph,
                remaining));
    }

    private void scheduleTimers() {
        timeoutFuture = msgExecutor.schedule(
                this::onSessionTimeout, sessionTimeoutMs, TimeUnit.MILLISECONDS);
        // Use fixed-delay scheduling so waking from Doze / cached background state
        // never triggers a catch-up burst of ID rotations or expiry ticks.
        rotationFuture = msgExecutor.scheduleWithFixedDelay(
                this::rotateEphemeralId,
                rotationIntervalMs,
                rotationIntervalMs,
                TimeUnit.MILLISECONDS);
        tickFuture = msgExecutor.scheduleWithFixedDelay(
                this::onTick,
                TICK_INTERVAL_MS,
                TICK_INTERVAL_MS,
                TimeUnit.MILLISECONDS);
    }

    private void stopTimers() {
        if (timeoutFuture != null) {
            timeoutFuture.cancel(false);
            timeoutFuture = null;
        }
        if (rotationFuture != null) {
            rotationFuture.cancel(false);
            rotationFuture = null;
        }
        if (tickFuture != null) {
            tickFuture.cancel(false);
            tickFuture = null;
        }
        if (refreshIndicatorFuture != null) {
            refreshIndicatorFuture.cancel(false);
            refreshIndicatorFuture = null;
        }
    }

    private void clearCurrentEphemeralId() {
        if (currentEphemeralId != null) {
            Arrays.fill(currentEphemeralId, (byte) 0);
            currentEphemeralId = null;
        }
    }

    private void publish() {
        if (observers.isEmpty()) {
            return;
        }
        DiscoverySessionState snapshot = buildSnapshot();
        for (StateObserver obs : new ArrayList<>(observers)) {
            publishTo(obs, snapshot);
        }
    }

    @NonNull
    private DiscoverySessionState buildSnapshot() {
        long remaining = (status == DiscoverySessionState.Status.DISCOVERING)
                ? Math.max(0L, sessionDeadlineMonoMs - clock.monotonicMillis())
                : 0L;
        return new DiscoverySessionState(
                status,
                discoverable,
                advertisingSupported,
                remaining,
                refreshing,
                status == DiscoverySessionState.Status.INITIAL
                        ? Collections.emptyList()
                        : aggregator.snapshot(),
                lastError);
    }

    private static void publishTo(
            @NonNull StateObserver obs,
            @NonNull DiscoverySessionState snapshot) {
        obs.onStateChanged(snapshot);
    }

    @Nullable
    private static ErrorCode mapStatusToError(@NonNull DiscoverySessionState.Status s) {
        switch (s) {
            case BLE_UNSUPPORTED:
                return ErrorCode.BLE_UNSUPPORTED;
            case PERMISSION_DENIED:
                return ErrorCode.PERMISSION_DENIED;
            case FAILED:
                return ErrorCode.CONNECT_TIMEOUT;
            default:
                return null;
        }
    }
}
