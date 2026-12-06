package com.nearo.app.transport.ble;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.pm.PackageManager;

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

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;

/**
 * BLE GATT Server (peripheral role) accepting incoming central connections, negotiating MTU,
 * reassembling inbound RX writes, and fragmenting outbound TX notifications via {@link GattOpQueue}.
 *
 * <p>All mutable state is accessed strictly on {@code bleExecutor}.
 */
public final class GattServer {

    public interface Listener {
        void onLinkEvent(@NonNull LinkEvent event);

        void onFrame(@NonNull LinkId linkId, @NonNull byte[] frame);
    }

    private static final String TAG = "GattServer";
    private static final int MAX_SERVER_LINKS = 3;
    private static final long OP_TIMEOUT_MS = 5_000L;

    private static final class ClientSlot {
        final LinkId linkId;
        final PeerHandle peerHandle;
        final BluetoothDevice device;
        final Reassembler reassembler;
        int mtu = ProtocolConstants.DEFAULT_ATT_MTU;
        int frameCounter = 1;
        boolean subscribed = false;

        ClientSlot(LinkId linkId, PeerHandle peerHandle, BluetoothDevice device, Clock clock) {
            this.linkId = linkId;
            this.peerHandle = peerHandle;
            this.device = device;
            this.reassembler = new Reassembler(clock);
        }
    }

    private final Context appContext;
    private final ScheduledExecutorService bleExecutor;
    private final Clock clock;
    private final Listener listener;
    @Nullable private final BluetoothManager bluetoothManager;

    private final GattOpQueue notifyQueue;
    private final Map<String, ClientSlot> slotsByAddress = new LinkedHashMap<>();
    private final Map<LinkId, ClientSlot> slotsByLinkId = new LinkedHashMap<>();

    @Nullable private BluetoothGattServer server;
    @Nullable private BluetoothGattCharacteristic txChar;
    private int nextSeq = 1;

    public GattServer(
            @NonNull Context context,
            @NonNull ScheduledExecutorService bleExecutor,
            @NonNull Clock clock,
            @NonNull Listener listener) {
        this.appContext = context.getApplicationContext();
        this.bleExecutor = bleExecutor;
        this.clock = clock;
        this.listener = listener;
        this.bluetoothManager = (BluetoothManager) appContext.getSystemService(Context.BLUETOOTH_SERVICE);
        this.notifyQueue = new GattOpQueue(bleExecutor, OP_TIMEOUT_MS, (op, reason) ->
                NLog.w(TAG, "Server notify failed [" + op + "]: " + reason));
    }

    /**
     * Ensures the GATT service is registered. Must run on {@code bleExecutor}.
     */
    @SuppressLint("MissingPermission")
    @NonNull
    public Outcome<Void> ensureStarted() {
        if (server != null) {
            return Outcome.success(null);
        }
        if (!hasConnectPermission()) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "missing_bluetooth_connect");
        }
        if (bluetoothManager == null) {
            return Outcome.failure(ErrorCode.BLE_UNSUPPORTED, "bluetooth_manager_null");
        }
        try {
            server = bluetoothManager.openGattServer(appContext, serverCallback);
            if (server == null) {
                return Outcome.failure(ErrorCode.BLE_UNSUPPORTED, "open_gatt_server_null");
            }
            BluetoothGattService service = new BluetoothGattService(
                    ProtocolConstants.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY);

            BluetoothGattCharacteristic rx = new BluetoothGattCharacteristic(
                    ProtocolConstants.RX_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_WRITE
                            | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE);

            txChar = new BluetoothGattCharacteristic(
                    ProtocolConstants.TX_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    0);
            txChar.addDescriptor(new BluetoothGattDescriptor(
                    ProtocolConstants.CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ
                            | BluetoothGattDescriptor.PERMISSION_WRITE));

            service.addCharacteristic(rx);
            service.addCharacteristic(txChar);
            if (!server.addService(service)) {
                close();
                return Outcome.failure(ErrorCode.BLE_UNSUPPORTED, "add_service_failed");
            }
            NLog.d(TAG, "GATT server started");
            return Outcome.success(null);
        } catch (SecurityException ex) {
            close();
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "bluetooth_connect_revoked");
        }
    }

    public boolean ownsLink(@NonNull LinkId linkId) {
        return slotsByLinkId.containsKey(linkId);
    }

    public int activeCount() {
        return slotsByLinkId.size();
    }

    public void send(@NonNull LinkId linkId, @NonNull byte[] frame, @NonNull Callback<Void> cb) {
        ClientSlot slot = slotsByLinkId.get(linkId);
        if (slot == null || !slot.subscribed || server == null || txChar == null) {
            cb.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "server_link_unavailable"));
            return;
        }
        Outcome<List<byte[]>> fragsOutcome = Fragmenter.fragment(
                slot.frameCounter++, frame, slot.mtu);
        if (fragsOutcome.isFailure()) {
            cb.onResult(Outcome.failure(fragsOutcome.getError(), fragsOutcome.getMessage()));
            return;
        }
        List<byte[]> fragments = fragsOutcome.requireValue();
        for (int i = 0; i < fragments.size(); i++) {
            final byte[] frag = fragments.get(i);
            final boolean isLast = (i == fragments.size() - 1);
            final String opName = "srvNotify(" + (i + 1) + "/" + fragments.size() + ")";
            notifyQueue.enqueue(new GattOpQueue.Op() {
                @NonNull
                @Override
                public String name() {
                    return opName;
                }

                @Override
                public boolean start() {
                    if (server == null || txChar == null || !slot.subscribed) {
                        if (isLast) {
                            cb.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "server_closed"));
                        }
                        return false;
                    }
                    Outcome<Void> out = BleApiAdapter.notifyCharacteristicChanged(
                            server, slot.device, txChar, false, frag);
                    if (isLast) {
                        cb.onResult(out);
                    }
                    return out.isSuccess();
                }
            });
        }
    }

    @SuppressLint("MissingPermission")
    public void disconnect(@NonNull LinkId linkId) {
        ClientSlot slot = slotsByLinkId.remove(linkId);
        if (slot == null) {
            return;
        }
        slotsByAddress.remove(slot.device.getAddress());
        slot.reassembler.clear();
        if (server != null && hasConnectPermission()) {
            try {
                server.cancelConnection(slot.device);
            } catch (SecurityException ignored) {
            }
        }
        if (slot.subscribed) {
            listener.onLinkEvent(new LinkEvent(
                    LinkEvent.Type.DISCONNECTED, linkId, slot.peerHandle, false, null));
        }
    }

    @SuppressLint("MissingPermission")
    public void close() {
        notifyQueue.clear();
        for (ClientSlot slot : slotsByLinkId.values()) {
            slot.reassembler.clear();
            if (slot.subscribed) {
                listener.onLinkEvent(new LinkEvent(
                        LinkEvent.Type.DISCONNECTED,
                        slot.linkId,
                        slot.peerHandle,
                        false,
                        ErrorCode.LINK_CLOSED));
            }
        }
        slotsByLinkId.clear();
        slotsByAddress.clear();
        if (server != null) {
            try {
                server.close();
            } catch (SecurityException ignored) {
            }
            server = null;
        }
        txChar = null;
    }

    private final BluetoothGattServerCallback serverCallback = new BluetoothGattServerCallback() {
        @Override
        @SuppressLint("MissingPermission")
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            bleExecutor.execute(() -> {
                String addr = device.getAddress();
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (slotsByAddress.containsKey(addr)) {
                        return;
                    }
                    if (slotsByAddress.size() >= MAX_SERVER_LINKS) {
                        if (server != null && hasConnectPermission()) {
                            try {
                                server.cancelConnection(device);
                            } catch (SecurityException ignored) {
                            }
                        }
                        return;
                    }
                    int seq = nextSeq++;
                    LinkId linkId = new LinkId("srv-" + seq);
                    PeerHandle handle = new PeerHandle("srv-peer-" + seq);
                    ClientSlot slot = new ClientSlot(linkId, handle, device, clock);
                    slotsByAddress.put(addr, slot);
                    slotsByLinkId.put(linkId, slot);
                    NLog.d(TAG, "Central connected link=" + linkId.getValue());
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    ClientSlot slot = slotsByAddress.remove(addr);
                    if (slot != null) {
                        slotsByLinkId.remove(slot.linkId);
                        slot.reassembler.clear();
                        if (slot.subscribed) {
                            listener.onLinkEvent(new LinkEvent(
                                    LinkEvent.Type.DISCONNECTED,
                                    slot.linkId,
                                    slot.peerHandle,
                                    false,
                                    null));
                        }
                    }
                }
            });
        }

        @Override
        public void onMtuChanged(BluetoothDevice device, int mtu) {
            bleExecutor.execute(() -> {
                ClientSlot slot = slotsByAddress.get(device.getAddress());
                if (slot != null) {
                    slot.mtu = Math.max(ProtocolConstants.DEFAULT_ATT_MTU, mtu);
                    NLog.d(TAG, "Server MTU=" + slot.mtu);
                }
            });
        }

        @Override
        @SuppressLint("MissingPermission")
        public void onDescriptorWriteRequest(
                BluetoothDevice device,
                int requestId,
                BluetoothGattDescriptor descriptor,
                boolean preparedWrite,
                boolean responseNeeded,
                int offset,
                byte[] value) {
            bleExecutor.execute(() -> {
                int resp = BluetoothGatt.GATT_SUCCESS;
                ClientSlot slot = slotsByAddress.get(device.getAddress());
                if (slot != null && ProtocolConstants.CCCD_UUID.equals(descriptor.getUuid())) {
                    boolean notifyOn = Arrays.equals(
                            value, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    boolean wasSubscribed = slot.subscribed;
                    slot.subscribed = notifyOn;
                    if (notifyOn && !wasSubscribed) {
                        listener.onLinkEvent(new LinkEvent(
                                LinkEvent.Type.CONNECTED,
                                slot.linkId,
                                slot.peerHandle,
                                false,
                                null));
                    } else if (!notifyOn && wasSubscribed) {
                        listener.onLinkEvent(new LinkEvent(
                                LinkEvent.Type.DISCONNECTED,
                                slot.linkId,
                                slot.peerHandle,
                                false,
                                null));
                    }
                } else {
                    resp = BluetoothGatt.GATT_FAILURE;
                }
                if (responseNeeded && server != null && hasConnectPermission()) {
                    try {
                        server.sendResponse(device, requestId, resp, offset, value);
                    } catch (SecurityException ignored) {
                    }
                }
            });
        }

        @Override
        @SuppressLint("MissingPermission")
        public void onCharacteristicWriteRequest(
                BluetoothDevice device,
                int requestId,
                BluetoothGattCharacteristic characteristic,
                boolean preparedWrite,
                boolean responseNeeded,
                int offset,
                byte[] value) {
            bleExecutor.execute(() -> {
                if (responseNeeded && server != null && hasConnectPermission()) {
                    try {
                        server.sendResponse(
                                device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null);
                    } catch (SecurityException ignored) {
                    }
                }
                if (!ProtocolConstants.RX_CHAR_UUID.equals(characteristic.getUuid())) {
                    return;
                }
                ClientSlot slot = slotsByAddress.get(device.getAddress());
                if (slot == null) {
                    return;
                }
                Outcome<byte[]> assembled = slot.reassembler.onFragment(value);
                if (assembled.isSuccess() && assembled.getValueOrNull() != null) {
                    listener.onFrame(slot.linkId, assembled.requireValue());
                }
            });
        }

        @Override
        public void onNotificationSent(BluetoothDevice device, int status) {
            bleExecutor.execute(notifyQueue::onOpFinished);
        }
    };

    private boolean hasConnectPermission() {
        return ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }
}
