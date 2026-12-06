package com.nearo.app.transport.ble;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.transport.Callback;
import com.nearo.app.transport.DiscoveryConfig;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.transport.Transport;
import com.nearo.app.transport.TransportState;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;

/**
 * BLE implementation of {@link Transport}.
 *
 * <p>Phase 3 implements discovery (low-power filtered scanning and ephemeral-ID advertising) on
 * {@code bleExecutor}. GATT connection and frame exchange are wired in Phase 4.
 */
public final class BleTransport implements Transport {

    private static final String TAG = "BleTransport";

    private final Context appContext;
    private final ScheduledExecutorService bleExecutor;
    private final BleAdvertiser advertiser;
    private final BleScanner scanner;

    @Nullable private volatile Listener listener;

    public BleTransport(
            @NonNull Context context,
            @NonNull ScheduledExecutorService bleExecutor,
            @NonNull Clock clock) {
        this.appContext = context.getApplicationContext();
        this.bleExecutor = Objects.requireNonNull(bleExecutor);
        this.advertiser = new BleAdvertiser(appContext, bleExecutor);
        this.scanner = new BleScanner(appContext, bleExecutor, clock);
    }

    @Override
    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
    }

    @Override
    public void startDiscovery(@NonNull DiscoveryConfig config) {
        Objects.requireNonNull(config);
        bleExecutor.execute(() -> {
            notifyState(TransportState.starting());

            if (config.isScanEnabled()) {
                Outcome<Void> scanOutcome = scanner.startIfNeeded(new BleScanner.Listener() {
                    @Override
                    public void onSighting(@NonNull PeerSighting sighting) {
                        Listener l = listener;
                        if (l != null) {
                            l.onSighting(sighting);
                        }
                    }

                    @Override
                    public void onScanError(@NonNull ErrorCode error) {
                        notifyState(TransportState.error(error));
                    }
                });
                if (scanOutcome.isFailure()) {
                    advertiser.stop();
                    ErrorCode err = scanOutcome.getError() != null
                            ? scanOutcome.getError()
                            : ErrorCode.BLE_UNSUPPORTED;
                    notifyState(TransportState.error(err));
                    return;
                }
            } else {
                scanner.stop();
            }

            if (config.isAdvertiseEnabled()) {
                Outcome<Void> advOutcome = advertiser.startOrRotate(
                        config.getEphemeralId(),
                        new BleAdvertiser.Callback() {
                            @Override
                            public void onAdvertiseStarted() {
                                notifyState(TransportState.ready());
                            }

                            @Override
                            public void onAdvertiseFailed(@NonNull ErrorCode error) {
                                // Scan can continue even if peripheral advertising failed.
                                NLog.w(TAG, "Advertising unavailable: " + error);
                            }
                        });
                if (advOutcome.isFailure()) {
                    NLog.w(TAG, "Advertising skipped: " + advOutcome.getMessage());
                }
            } else {
                advertiser.stop();
            }

            notifyState(TransportState.ready());
        });
    }

    @Override
    public void stopDiscovery() {
        bleExecutor.execute(() -> {
            advertiser.stop();
            scanner.stop();
            notifyState(TransportState.off());
        });
    }

    /**
     * Called when the system Bluetooth adapter changes state mid-session.
     */
    public void onBluetoothPowerChanged(boolean enabled) {
        bleExecutor.execute(() -> {
            if (!enabled) {
                advertiser.stop();
                scanner.stop();
                notifyState(TransportState.error(ErrorCode.BLE_UNSUPPORTED));
            }
        });
    }

    @Override
    public void connect(@NonNull PeerHandle peer, @NonNull Callback<LinkId> cb) {
        cb.onResult(Outcome.failure(ErrorCode.BLE_UNSUPPORTED, "gatt_pending_phase_4"));
    }

    @Override
    public void send(@NonNull LinkId link, @NonNull byte[] frame, @NonNull Callback<Void> cb) {
        cb.onResult(Outcome.failure(ErrorCode.BLE_UNSUPPORTED, "gatt_pending_phase_4"));
    }

    @Override
    public void disconnect(@NonNull LinkId link) {
        // Phase 4 will close active GATT client/server links here.
    }

    private void notifyState(@NonNull TransportState state) {
        Listener l = listener;
        if (l != null) {
            l.onStateChanged(state);
        }
    }
}
