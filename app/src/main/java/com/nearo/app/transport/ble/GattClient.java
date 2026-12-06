package com.nearo.app.transport.ble;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.nearo.app.messaging.frame.Fragmenter;
import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.messaging.frame.Reassembler;
import com.nearo.app.transport.Callback;
import com.nearo.app.transport.LinkEvent;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * BLE GATT Client (central role) managing {@code TRANSPORT_LE} connections, service discovery,
 * MTU negotiation (up to 517), CCCD subscription, status {@code 133} close-backoff-retry,
 * fragmentation, and guaranteed {@code gatt.close()} cleanup on {@code bleExecutor}.
 */
public final class GattClient {

    public interface Listener {
        void onLinkEvent(@NonNull LinkEvent event);

        void onFrame(@NonNull LinkId linkId, @NonNull byte[] frame);
    }

    private static final String TAG = "GattClient";
    private static final int MAX_CLIENT_LINKS = 3;
    private static final int MAX_133_RETRIES = 3;
    private static final long BASE_BACKOFF_MS = 400L;
    private static final long OP_TIMEOUT_MS = 5_000L;

    private static final class ClientLink {
        final LinkId linkId;
        final PeerHandle peerHandle;
        final BluetoothDevice device;
        final GattOpQueue opQueue;
        final Reassembler reassembler;
        @Nullable Callback<LinkId> connectCallback;
        @Nullable BluetoothGatt gatt;
        @Nullable BluetoothGattCharacteristic rxChar;
        @Nullable BluetoothGattCharacteristic txChar;
        @Nullable ScheduledFuture<?> connectTimeoutFuture;
        @Nullable ScheduledFuture<?> retryFuture;
        int mtu = ProtocolConstants.DEFAULT_ATT_MTU;
        int frameCounter = 1;
        int retryAttempt = 0;
        boolean established = false;
        boolean closed = false;

        ClientLink(
                LinkId linkId,
                PeerHandle peerHandle,
                BluetoothDevice device,
                ScheduledExecutorService bleExecutor,
                Clock clock,
                Callback<LinkId> connectCallback) {
            this.linkId = linkId;
            this.peerHandle = peerHandle;
            this.device = device;
            this.connectCallback = connectCallback;
            this.reassembler = new Reassembler(clock);
            this.opQueue = new GattOpQueue(bleExecutor, OP_TIMEOUT_MS, (op, reason) ->
                    NLog.w(TAG, "Client GATT op failed [" + op + "]: " + reason));
        }
    }

    private final Context appContext;
    private final ScheduledExecutorService bleExecutor;
    private final Clock clock;
    private final Listener listener;
    private final Random jitterRandom = new Random();
    private final Map<LinkId, ClientLink> links = new LinkedHashMap<>();
    private int nextSeq = 1;

    public GattClient(
            @NonNull Context context,
            @NonNull ScheduledExecutorService bleExecutor,
            @NonNull Clock clock,
            @NonNull Listener listener) {
        this.appContext = context.getApplicationContext();
        this.bleExecutor = bleExecutor;
        this.clock = clock;
        this.listener = listener;
    }

    public boolean ownsLink(@NonNull LinkId linkId) {
        return links.containsKey(linkId);
    }

    public int activeCount() {
        return links.size();
    }

    public void connect(
            @NonNull PeerHandle peerHandle,
            @NonNull BluetoothDevice device,
            @NonNull Callback<LinkId> cb) {
        if (!hasConnectPermission()) {
            cb.onResult(Outcome.failure(ErrorCode.PERMISSION_DENIED, "missing_bluetooth_connect"));
            return;
        }
        if (links.size() >= MAX_CLIENT_LINKS) {
            cb.onResult(Outcome.failure(ErrorCode.RATE_LIMITED, "client_connection_cap"));
            return;
        }
        LinkId linkId = new LinkId("cli-" + nextSeq++);
        ClientLink link = new ClientLink(linkId, peerHandle, device, bleExecutor, clock, cb);
        links.put(linkId, link);
        startConnectAttempt(link);
    }

    public void send(@NonNull LinkId linkId, @NonNull byte[] frame, @NonNull Callback<Void> cb) {
        ClientLink link = links.get(linkId);
        if (link == null || !link.established || link.gatt == null || link.rxChar == null) {
            cb.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "client_link_unavailable"));
            return;
        }
        Outcome<List<byte[]>> fragsOutcome = Fragmenter.fragment(
                link.frameCounter++, frame, link.mtu);
        if (fragsOutcome.isFailure()) {
            cb.onResult(Outcome.failure(fragsOutcome.getError(), fragsOutcome.getMessage()));
            return;
        }
        List<byte[]> fragments = fragsOutcome.requireValue();
        for (int i = 0; i < fragments.size(); i++) {
            final byte[] frag = fragments.get(i);
            final boolean isLast = (i == fragments.size() - 1);
            final String opName = "cliWrite(" + (i + 1) + "/" + fragments.size() + ")";
            link.opQueue.enqueue(new GattOpQueue.Op() {
                @NonNull
                @Override
                public String name() {
                    return opName;
                }

                @Override
                public boolean start() {
                    if (link.closed || link.gatt == null || link.rxChar == null) {
                        if (isLast) {
                            cb.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "client_closed"));
                        }
                        return false;
                    }
                    Outcome<Void> out = BleApiAdapter.writeCharacteristic(
                            link.gatt,
                            link.rxChar,
                            frag,
                            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                    if (isLast) {
                        cb.onResult(out);
                    }
                    return out.isSuccess();
                }
            });
        }
    }

    public void disconnect(@NonNull LinkId linkId) {
        ClientLink link = links.get(linkId);
        if (link != null) {
            closeLink(link, link.established ? ErrorCode.LINK_CLOSED : null, true);
        }
    }

    public void closeAll() {
        for (ClientLink link : List.copyOf(links.values())) {
            closeLink(link, link.established ? ErrorCode.LINK_CLOSED : null, true);
        }
    }

    @SuppressLint("MissingPermission")
    private void startConnectAttempt(@NonNull ClientLink link) {
        if (link.closed) {
            return;
        }
        if (!hasConnectPermission()) {
            failConnect(link, ErrorCode.PERMISSION_DENIED, "bluetooth_connect_revoked");
            return;
        }
        cancelTimeout(link.connectTimeoutFuture);
        link.connectTimeoutFuture = bleExecutor.schedule(() -> {
            if (!link.closed && !link.established) {
                NLog.w(TAG, "Connect/handshake setup timeout link=" + link.linkId.getValue());
                closeGattOnly(link);
                failConnect(link, ErrorCode.CONNECT_TIMEOUT, "connect_timeout");
            }
        }, ProtocolConstants.CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS);

        try {
            link.gatt = link.device.connectGatt(
                    appContext, false, createGattCallback(link), BluetoothDevice.TRANSPORT_LE);
            if (link.gatt == null) {
                failConnect(link, ErrorCode.BLE_UNSUPPORTED, "connect_gatt_null");
            }
        } catch (SecurityException ex) {
            failConnect(link, ErrorCode.PERMISSION_DENIED, "bluetooth_connect_revoked");
        }
    }

    private BluetoothGattCallback createGattCallback(@NonNull ClientLink link) {
        return new BluetoothGattCallback() {
            @Override
            @SuppressLint("MissingPermission")
            public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                bleExecutor.execute(() -> {
                    if (link.closed) {
                        closeGattOnly(link);
                        return;
                    }
                    if (status == BluetoothGatt.GATT_SUCCESS
                            && newState == BluetoothProfile.STATE_CONNECTED) {
                        enqueueDiscoverAndMtu(link);
                        return;
                    }
                    // Always close GATT before retry or failure to prevent slot leaks (status 133).
                    closeGattOnly(link);
                    if (!link.established && status == 133 && link.retryAttempt < MAX_133_RETRIES) {
                        scheduleRetry133(link);
                        return;
                    }
                    if (link.established) {
                        closeLink(link, ErrorCode.LINK_CLOSED, false);
                    } else {
                        failConnect(link, ErrorCode.CONNECT_TIMEOUT, "gatt_status_" + status);
                    }
                });
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt gatt, int status) {
                bleExecutor.execute(() -> {
                    link.opQueue.onOpFinished();
                    if (link.closed || status != BluetoothGatt.GATT_SUCCESS) {
                        failConnect(link, ErrorCode.CONNECT_TIMEOUT, "discover_failed_" + status);
                        return;
                    }
                    BluetoothGattService svc = gatt.getService(ProtocolConstants.SERVICE_UUID);
                    if (svc == null) {
                        failConnect(link, ErrorCode.BLE_UNSUPPORTED, "missing_nearo_service");
                        return;
                    }
                    link.rxChar = svc.getCharacteristic(ProtocolConstants.RX_CHAR_UUID);
                    link.txChar = svc.getCharacteristic(ProtocolConstants.TX_CHAR_UUID);
                    if (link.rxChar == null || link.txChar == null) {
                        failConnect(link, ErrorCode.BLE_UNSUPPORTED, "missing_characteristics");
                        return;
                    }
                    enqueueMtuAndSubscribe(link);
                });
            }

            @Override
            public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
                bleExecutor.execute(() -> {
                    link.opQueue.onOpFinished();
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        link.mtu = Math.max(ProtocolConstants.DEFAULT_ATT_MTU, mtu);
                    }
                    NLog.d(TAG, "Client MTU=" + link.mtu);
                });
            }

            @Override
            public void onDescriptorWrite(
                    BluetoothGatt gatt,
                    BluetoothGattDescriptor descriptor,
                    int status) {
                bleExecutor.execute(() -> {
                    link.opQueue.onOpFinished();
                    if (link.closed) {
                        return;
                    }
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        failConnect(link, ErrorCode.CONNECT_TIMEOUT, "cccd_failed_" + status);
                        return;
                    }
                    cancelTimeout(link.connectTimeoutFuture);
                    link.connectTimeoutFuture = null;
                    link.established = true;
                    Callback<LinkId> cb = link.connectCallback;
                    link.connectCallback = null;
                    if (cb != null) {
                        cb.onResult(Outcome.success(link.linkId));
                    }
                    listener.onLinkEvent(new LinkEvent(
                            LinkEvent.Type.CONNECTED, link.linkId, link.peerHandle, true, null));
                });
            }

            @Override
            public void onCharacteristicWrite(
                    BluetoothGatt gatt,
                    BluetoothGattCharacteristic characteristic,
                    int status) {
                bleExecutor.execute(link.opQueue::onOpFinished);
            }

            @Override
            public void onCharacteristicChanged(
                    @NonNull BluetoothGatt gatt,
                    @NonNull BluetoothGattCharacteristic characteristic,
                    @NonNull byte[] value) {
                bleExecutor.execute(() -> handleNotification(link, characteristic, value));
            }

            @SuppressWarnings("deprecation")
            @Override
            public void onCharacteristicChanged(
                    BluetoothGatt gatt,
                    BluetoothGattCharacteristic characteristic) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    byte[] val = characteristic.getValue();
                    bleExecutor.execute(() -> handleNotification(link, characteristic, val));
                }
            }
        };
    }

    @SuppressLint("MissingPermission")
    private void enqueueDiscoverAndMtu(@NonNull ClientLink link) {
        link.opQueue.enqueue(new GattOpQueue.Op() {
            @NonNull
            @Override
            public String name() {
                return "discoverServices";
            }

            @Override
            public boolean start() {
                if (link.closed || link.gatt == null || !hasConnectPermission()) {
                    return false;
                }
                try {
                    return link.gatt.discoverServices();
                } catch (SecurityException ex) {
                    return false;
                }
            }
        });
    }

    @SuppressLint("MissingPermission")
    private void enqueueMtuAndSubscribe(@NonNull ClientLink link) {
        link.opQueue.enqueue(new GattOpQueue.Op() {
            @NonNull
            @Override
            public String name() {
                return "requestMtu";
            }

            @Override
            public boolean start() {
                if (link.closed || link.gatt == null || !hasConnectPermission()) {
                    return false;
                }
                try {
                    return link.gatt.requestMtu(ProtocolConstants.REQUESTED_ATT_MTU);
                } catch (SecurityException ex) {
                    return false;
                }
            }
        });

        link.opQueue.enqueue(new GattOpQueue.Op() {
            @NonNull
            @Override
            public String name() {
                return "enableNotifications";
            }

            @Override
            public boolean start() {
                if (link.closed || link.gatt == null || link.txChar == null || !hasConnectPermission()) {
                    return false;
                }
                try {
                    link.gatt.setCharacteristicNotification(link.txChar, true);
                    BluetoothGattDescriptor cccd = link.txChar.getDescriptor(ProtocolConstants.CCCD_UUID);
                    if (cccd == null) {
                        return false;
                    }
                    return BleApiAdapter.writeDescriptor(
                            link.gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                            .isSuccess();
                } catch (SecurityException ex) {
                    return false;
                }
            }
        });
    }

    private void handleNotification(
            @NonNull ClientLink link,
            @NonNull BluetoothGattCharacteristic characteristic,
            @Nullable byte[] value) {
        if (link.closed || !ProtocolConstants.TX_CHAR_UUID.equals(characteristic.getUuid())) {
            return;
        }
        Outcome<byte[]> assembled = link.reassembler.onFragment(value);
        if (assembled.isSuccess() && assembled.getValueOrNull() != null) {
            listener.onFrame(link.linkId, assembled.requireValue());
        }
    }

    private void scheduleRetry133(@NonNull ClientLink link) {
        cancelTimeout(link.connectTimeoutFuture);
        link.retryAttempt++;
        long delayMs = (BASE_BACKOFF_MS << (link.retryAttempt - 1)) + jitterRandom.nextInt(200);
        NLog.w(TAG, "GATT 133 retry #" + link.retryAttempt + " in " + delayMs + "ms");
        link.retryFuture = bleExecutor.schedule(() -> startConnectAttempt(link),
                delayMs, TimeUnit.MILLISECONDS);
    }

    private void failConnect(
            @NonNull ClientLink link,
            @NonNull ErrorCode error,
            @NonNull String reason) {
        Callback<LinkId> cb = link.connectCallback;
        link.connectCallback = null;
        closeLink(link, null, false);
        if (cb != null) {
            cb.onResult(Outcome.failure(error, reason));
        }
        listener.onLinkEvent(new LinkEvent(
                LinkEvent.Type.FAILED, link.linkId, link.peerHandle, true, error));
    }

    private void closeLink(
            @NonNull ClientLink link,
            @Nullable ErrorCode notifyError,
            boolean emitDisconnect) {
        if (link.closed) {
            return;
        }
        link.closed = true;
        links.remove(link.linkId);
        cancelTimeout(link.connectTimeoutFuture);
        cancelTimeout(link.retryFuture);
        link.opQueue.clear();
        link.reassembler.clear();
        closeGattOnly(link);
        if (emitDisconnect && link.established) {
            listener.onLinkEvent(new LinkEvent(
                    LinkEvent.Type.DISCONNECTED,
                    link.linkId,
                    link.peerHandle,
                    true,
                    notifyError));
        }
    }

    @SuppressLint("MissingPermission")
    private void closeGattOnly(@NonNull ClientLink link) {
        BluetoothGatt g = link.gatt;
        link.gatt = null;
        link.rxChar = null;
        link.txChar = null;
        if (g != null) {
            try {
                if (hasConnectPermission()) {
                    g.disconnect();
                }
            } catch (SecurityException ignored) {
            }
            try {
                g.close();
            } catch (SecurityException ignored) {
            }
        }
    }

    private static void cancelTimeout(@Nullable ScheduledFuture<?> future) {
        if (future != null) {
            future.cancel(false);
        }
    }

    private boolean hasConnectPermission() {
        return ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }
}
