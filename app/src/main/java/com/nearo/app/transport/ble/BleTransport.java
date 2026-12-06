package com.nearo.app.transport.ble;

import android.bluetooth.BluetoothDevice;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.transport.Callback;
import com.nearo.app.transport.DiscoveryConfig;
import com.nearo.app.transport.LinkEvent;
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
 * Full BLE implementation of {@link Transport} combining discovery (advertising/scanning) and
 * GATT server/client data links on {@code bleExecutor}.
 */
public final class BleTransport implements Transport {

    private static final String TAG = "BleTransport";

    private final Context appContext;
    private final ScheduledExecutorService bleExecutor;
    private final BleAdvertiser advertiser;
    private final BleScanner scanner;
    private final GattServer gattServer;
    private final GattClient gattClient;

    @Nullable private volatile Listener listener;

    public BleTransport(
            @NonNull Context context,
            @NonNull ScheduledExecutorService bleExecutor,
            @NonNull Clock clock) {
        this.appContext = context.getApplicationContext();
        this.bleExecutor = Objects.requireNonNull(bleExecutor);
        this.advertiser = new BleAdvertiser(appContext, bleExecutor);
        this.scanner = new BleScanner(appContext, bleExecutor, clock);
        this.gattServer = new GattServer(appContext, bleExecutor, clock, new GattServer.Listener() {
            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
                notifyLinkEvent(event);
            }

            @Override
            public void onFrame(@NonNull LinkId linkId, @NonNull byte[] frame) {
                notifyFrame(linkId, frame);
            }
        });
        this.gattClient = new GattClient(appContext, bleExecutor, clock, new GattClient.Listener() {
            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
                notifyLinkEvent(event);
            }

            @Override
            public void onFrame(@NonNull LinkId linkId, @NonNull byte[] frame) {
                notifyFrame(linkId, frame);
            }
        });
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
                gattServer.ensureStarted();
                Outcome<Void> advOutcome = advertiser.startOrRotate(
                        config.getEphemeralId(),
                        new BleAdvertiser.Callback() {
                            @Override
                            public void onAdvertiseStarted() {
                                notifyState(TransportState.ready());
                            }

                            @Override
                            public void onAdvertiseFailed(@NonNull ErrorCode error) {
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

    public void onBluetoothPowerChanged(boolean enabled) {
        bleExecutor.execute(() -> {
            if (!enabled) {
                advertiser.stop();
                scanner.stop();
                gattClient.closeAll();
                gattServer.close();
                notifyState(TransportState.error(ErrorCode.BLE_UNSUPPORTED));
            }
        });
    }

    @Override
    public void connect(@NonNull PeerHandle peer, @NonNull Callback<LinkId> cb) {
        Objects.requireNonNull(peer);
        Objects.requireNonNull(cb);
        bleExecutor.execute(() -> {
            gattServer.ensureStarted();
            BluetoothDevice device = scanner.getDeviceForHandle(peer);
            if (device == null) {
                cb.onResult(Outcome.failure(ErrorCode.CONNECT_TIMEOUT, "peer_not_in_scan_cache"));
                return;
            }
            gattClient.connect(peer, device, cb);
        });
    }

    @Override
    public void send(@NonNull LinkId link, @NonNull byte[] frame, @NonNull Callback<Void> cb) {
        Objects.requireNonNull(link);
        Objects.requireNonNull(frame);
        Objects.requireNonNull(cb);
        bleExecutor.execute(() -> {
            if (gattClient.ownsLink(link)) {
                gattClient.send(link, frame, cb);
            } else if (gattServer.ownsLink(link)) {
                gattServer.send(link, frame, cb);
            } else {
                cb.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "unknown_link"));
            }
        });
    }

    @Override
    public void disconnect(@NonNull LinkId link) {
        Objects.requireNonNull(link);
        bleExecutor.execute(() -> {
            if (gattClient.ownsLink(link)) {
                gattClient.disconnect(link);
            } else if (gattServer.ownsLink(link)) {
                gattServer.disconnect(link);
            }
        });
    }

    public void closeAllGatt() {
        bleExecutor.execute(() -> {
            gattClient.closeAll();
            gattServer.close();
        });
    }

    private void notifyState(@NonNull TransportState state) {
        Listener l = listener;
        if (l != null) {
            l.onStateChanged(state);
        }
    }

    private void notifyLinkEvent(@NonNull LinkEvent event) {
        Listener l = listener;
        if (l != null) {
            l.onLinkEvent(event);
        }
    }

    private void notifyFrame(@NonNull LinkId linkId, @NonNull byte[] frame) {
        Listener l = listener;
        if (l != null) {
            l.onFrame(linkId, frame);
        }
    }
}
