package com.nearo.app.spike;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelUuid;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.nearo.app.AppContainer;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.util.Clock;
import com.nearo.app.util.Executors;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Throwaway Phase 1 foreground service running BLE advertising, scanning, GATT server, and GATT
 * client on the single {@code nearo-ble} executor so M0 feasibility tests survive screen-off.
 */
public class SpikeBleService extends Service {

    private static final String TAG = "SpikeBle";
    private static final String CHANNEL_ID = "nearo_spike_ble";
    private static final int NOTIFICATION_ID = 1001;
    private static final int MAX_LOG_LINES = 150;
    private static final int MAX_133_RETRIES = 3;
    private static final long OP_TIMEOUT_MS = 5_000L;
    private static final long CONNECT_TIMEOUT_MS = 10_000L;
    private static final int TEST_FRAME_BYTES = 1024;
    private static final int LARGE_FRAME_BYTES = SpikeProtocol.MAX_FRAME_BYTES;
    private static final int TARGET_CYCLES = 100;

    public final class LocalBinder extends Binder {
        @NonNull
        public SpikeBleService getService() {
            return SpikeBleService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final MutableLiveData<SpikeState> stateLiveData = new MutableLiveData<>(SpikeState.initial());

    private Executors executors;
    private Clock clock;
    private BluetoothManager bluetoothManager;
    @Nullable private BluetoothAdapter bluetoothAdapter;

    // All mutable BLE state below is touched ONLY on executors.ble().
    private final Map<String, BluetoothDevice> discoveredDevices = new LinkedHashMap<>();
    private final Map<String, SpikeState.DiscoveredPeer> peerSnapshots = new LinkedHashMap<>();
    private final Deque<String> logBuffer = new ArrayDeque<>(MAX_LOG_LINES);

    private SpikeProtocol.AdvertLayout advertLayout = SpikeProtocol.AdvertLayout.OPTION_A_SERVICE_DATA;
    private int clientWriteType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;

    private boolean advertising = false;
    private boolean scanning = false;
    private long scanStartedMonoMs = 0L;
    private String linkState = "IDLE";
    private int clientMtu = SpikeProtocol.DEFAULT_ATT_MTU;
    private int serverMtu = SpikeProtocol.DEFAULT_ATT_MTU;
    private int error133Count = 0;

    @Nullable private AdvertiseCallback advertiseCallback;
    @Nullable private ScanCallback scanCallback;

    @Nullable private BluetoothGattServer gattServer;
    @Nullable private BluetoothGattCharacteristic serverTxChar;
    @Nullable private BluetoothDevice subscribedCentral;
    private GattOpQueue serverNotifyQueue;
    private SpikeReassembler serverReassembler;
    private int serverFrameCounter = 1;

    @Nullable private BluetoothGatt activeGatt;
    @Nullable private BluetoothDevice targetDevice;
    @Nullable private BluetoothGattCharacteristic clientRxChar;
    @Nullable private BluetoothGattCharacteristic clientTxChar;
    private GattOpQueue clientOpQueue;
    private SpikeReassembler clientReassembler;
    private int clientFrameCounter = 1;
    private int retry133Attempt = 0;
    @Nullable private ScheduledFuture<?> connectTimeoutFuture;
    @Nullable private ScheduledFuture<?> retryFuture;

    // Automated 100-cycle M0 harness state & manual RTT tracking
    private final SpikeStats cycleStats = new SpikeStats();
    private boolean cycleRunning = false;
    private int cycleTotal = 0;
    private int cycleSuccess = 0;
    private int cycleFailures = 0;
    private int activeCycleSeq = 0;
    private long cycleStartMonoMs = 0L;
    private boolean awaitingCycleEcho = false;
    private int pendingManualSeq = -1;
    private int pendingManualSize = 0;
    private long pendingManualStartMonoMs = 0L;

    @Override
    public void onCreate() {
        super.onCreate();
        AppContainer container = ((NearoApp) getApplication()).getContainer();
        executors = container.getExecutors();
        clock = container.getClock();
        bluetoothManager = getSystemService(BluetoothManager.class);
        bluetoothAdapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;

        serverReassembler = new SpikeReassembler(clock);
        clientReassembler = new SpikeReassembler(clock);
        serverNotifyQueue = new GattOpQueue(executors.ble(), OP_TIMEOUT_MS, (opName, reason) ->
                appendLog("Server notify op failed [" + opName + "]: " + reason));
        clientOpQueue = new GattOpQueue(executors.ble(), OP_TIMEOUT_MS, (opName, reason) -> {
            appendLog("GATT op failed [" + opName + "]: " + reason);
            if (cycleRunning) {
                handleCycleFailure("op failed: " + opName);
            }
        });

        createNotificationChannel();
        publishState();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Android 14+ (API 34+) throws SecurityException if startForeground(..., connectedDevice)
        // is called before at least one BLUETOOTH_* runtime permission is granted.
        if (!hasAnyBluetoothPermission()) {
            executors.ble().execute(() -> {
                appendLog("Cannot promote foreground service: grant BLE permissions first");
            });
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        try {
            Notification notification = buildNotification("BLE feasibility spike active");
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (SecurityException ex) {
            executors.ble().execute(() ->
                    appendLog("SecurityException starting foreground service"));
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        executors.ble().execute(this::publishState);
        return START_NOT_STICKY;
    }

    /**
     * Promotes the bound service to a connectedDevice foreground service once BLE runtime
     * permissions have been granted, so sessions survive screen-off and backgrounding.
     */
    public void ensureForegroundIfPermitted() {
        if (hasAnyBluetoothPermission()) {
            ContextCompat.startForegroundService(this, new Intent(this, SpikeBleService.class));
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        executors.ble().execute(() -> {
            stopCyclesInternal();
            stopScanInternal();
            stopAdvertisingInternal();
            closeClientGattInternal();
            closeServerInternal();
        });
        super.onDestroy();
    }

    @NonNull
    public LiveData<SpikeState> getState() {
        return stateLiveData;
    }

    public void refreshCapabilities() {
        executors.ble().execute(this::publishState);
    }

    public void setAdvertLayout(@NonNull SpikeProtocol.AdvertLayout layout) {
        executors.ble().execute(() -> {
            advertLayout = layout;
            appendLog("Advert layout set: " + layout.name());
        });
    }

    public void setWriteWithResponse(boolean withResponse) {
        executors.ble().execute(() -> {
            clientWriteType = withResponse
                    ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
            appendLog("Client RX write type: " + (withResponse ? "WITH_RESPONSE" : "NO_RESPONSE"));
        });
    }

    public void clearLog() {
        executors.ble().execute(() -> {
            logBuffer.clear();
            publishState();
        });
    }

    public void toggleAdvertise() {
        ensureForegroundIfPermitted();
        executors.ble().execute(() -> {
            if (advertising) {
                stopAdvertisingInternal();
            } else {
                startAdvertisingInternal();
            }
            publishState();
        });
    }

    public void toggleScan() {
        ensureForegroundIfPermitted();
        executors.ble().execute(() -> {
            if (scanning) {
                stopScanInternal();
            } else {
                startScanInternal();
            }
            publishState();
        });
    }

    public void connectToPeer(int peerIndex) {
        ensureForegroundIfPermitted();
        executors.ble().execute(() -> {
            List<BluetoothDevice> list = new ArrayList<>(discoveredDevices.values());
            if (peerIndex < 0 || peerIndex >= list.size()) {
                appendLog("No peer selected (discovered=" + list.size() + ")");
                return;
            }
            ensureServerStartedInternal();
            retry133Attempt = 0;
            connectDeviceInternal(list.get(peerIndex));
        });
    }

    public void disconnectGatt() {
        executors.ble().execute(() -> {
            stopCyclesInternal();
            closeClientGattInternal();
            linkState = "IDLE";
            clientMtu = SpikeProtocol.DEFAULT_ATT_MTU;
            appendLog("Disconnected & closed GATT");
            publishState();
        });
    }

    public void sendTest1KbFrame() {
        executors.ble().execute(() -> sendManualFrameInternal(TEST_FRAME_BYTES));
    }

    public void sendTest4KbFrame() {
        executors.ble().execute(() -> sendManualFrameInternal(LARGE_FRAME_BYTES));
    }

    private void sendManualFrameInternal(int sizeBytes) {
        if (activeGatt == null || clientRxChar == null || !"READY".equals(linkState)) {
            appendLog("Cannot send: link not READY (state=" + linkState + ")");
            return;
        }
        int seq = clientFrameCounter++;
        pendingManualSeq = seq;
        pendingManualSize = sizeBytes;
        pendingManualStartMonoMs = clock.monotonicMillis();
        byte[] payload = SpikeProtocol.buildTestPayload(seq, sizeBytes);
        sendClientPayloadInternal(payload, seq);
    }

    public void startHundredCycles(int peerIndex) {
        executors.ble().execute(() -> {
            List<BluetoothDevice> list = new ArrayList<>(discoveredDevices.values());
            if (peerIndex < 0 || peerIndex >= list.size()) {
                appendLog("Select a discovered peer before starting 100 cycles");
                return;
            }
            cycleStats.reset();
            cycleRunning = true;
            cycleTotal = 0;
            cycleSuccess = 0;
            cycleFailures = 0;
            targetDevice = list.get(peerIndex);
            if (subscribedCentral != null) {
                appendLog("Note: peer connected to local server; disconnect peer for clean ACL cycles");
            }
            appendLog("Starting 100-cycle connect/1KB/disconnect test");
            startNextCycleInternal();
        });
    }

    public void stopCycles() {
        executors.ble().execute(() -> {
            boolean wasRunning = cycleRunning;
            stopCyclesInternal();
            if (wasRunning && cycleTotal > 0) {
                logCycleSummary("STOPPED");
            }
            publishState();
        });
    }

    // --- Advertising & GATT Server (Peripheral role) ---

    @SuppressLint("MissingPermission")
    private void startAdvertisingInternal() {
        if (!hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
                || !hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            appendLog("Missing BLUETOOTH_ADVERTISE or BLUETOOTH_CONNECT");
            return;
        }
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
            appendLog("Bluetooth is disabled");
            return;
        }
        BluetoothLeAdvertiser advertiser = bluetoothAdapter.getBluetoothLeAdvertiser();
        if (advertiser == null) {
            appendLog("Advertising unsupported (advertiser == null)");
            return;
        }
        ensureServerStartedInternal();

        byte[] ephemeralId = SpikeProtocol.generateEphemeralId();
        byte[] serviceData = SpikeProtocol.buildServiceData(ephemeralId);
        ParcelUuid parcelUuid = new ParcelUuid(SpikeProtocol.SERVICE_UUID);

        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_LOW)
                .setConnectable(true)
                .setTimeout(0)
                .build();

        AdvertiseData primaryData;
        AdvertiseData scanResponse = null;
        if (advertLayout == SpikeProtocol.AdvertLayout.OPTION_A_SERVICE_DATA) {
            primaryData = new AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .setIncludeTxPowerLevel(false)
                    .addServiceData(parcelUuid, serviceData)
                    .build();
        } else {
            primaryData = new AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .setIncludeTxPowerLevel(false)
                    .addServiceUuid(parcelUuid)
                    .build();
            scanResponse = new AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .addServiceData(parcelUuid, serviceData)
                    .build();
        }

        advertiseCallback = new AdvertiseCallback() {
            @Override
            public void onStartSuccess(AdvertiseSettings settingsInEffect) {
                executors.ble().execute(() -> {
                    advertising = true;
                    appendLog("Advertising started (" + advertLayout.name()
                            + ", ephem=" + SpikeProtocol.toHex(ephemeralId) + ")");
                    publishState();
                });
            }

            @Override
            public void onStartFailure(int errorCode) {
                executors.ble().execute(() -> {
                    advertising = false;
                    appendLog("Advertise failed: errorCode=" + errorCode);
                    publishState();
                });
            }
        };

        try {
            if (scanResponse != null) {
                advertiser.startAdvertising(settings, primaryData, scanResponse, advertiseCallback);
            } else {
                advertiser.startAdvertising(settings, primaryData, advertiseCallback);
            }
        } catch (SecurityException ex) {
            appendLog("SecurityException starting advertise");
        }
    }

    @SuppressLint("MissingPermission")
    private void stopAdvertisingInternal() {
        if (bluetoothAdapter != null && advertiseCallback != null) {
            BluetoothLeAdvertiser advertiser = bluetoothAdapter.getBluetoothLeAdvertiser();
            if (advertiser != null && hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)) {
                try {
                    advertiser.stopAdvertising(advertiseCallback);
                } catch (SecurityException ignored) {
                }
            }
        }
        advertiseCallback = null;
        advertising = false;
        appendLog("Advertising stopped");
    }

    @SuppressLint("MissingPermission")
    private void ensureServerStartedInternal() {
        if (gattServer != null || bluetoothManager == null) {
            return;
        }
        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            appendLog("Cannot start GATT server: missing BLUETOOTH_CONNECT");
            return;
        }
        try {
            gattServer = bluetoothManager.openGattServer(this, serverCallback);
            if (gattServer == null) {
                appendLog("openGattServer returned null");
                return;
            }
            BluetoothGattService service = new BluetoothGattService(
                    SpikeProtocol.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY);

            BluetoothGattCharacteristic rxChar = new BluetoothGattCharacteristic(
                    SpikeProtocol.RX_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_WRITE
                            | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE);

            serverTxChar = new BluetoothGattCharacteristic(
                    SpikeProtocol.TX_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    0);
            BluetoothGattDescriptor cccd = new BluetoothGattDescriptor(
                    SpikeProtocol.CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE);
            serverTxChar.addDescriptor(cccd);

            service.addCharacteristic(rxChar);
            service.addCharacteristic(serverTxChar);
            boolean added = gattServer.addService(service);
            appendLog("GATT server started (addService=" + added + ")");
        } catch (SecurityException ex) {
            appendLog("SecurityException starting GATT server");
        }
    }

    @SuppressLint("MissingPermission")
    private void closeServerInternal() {
        serverNotifyQueue.clear();
        if (gattServer != null) {
            try {
                gattServer.close();
            } catch (SecurityException ignored) {
            }
            gattServer = null;
        }
        subscribedCentral = null;
        serverTxChar = null;
    }

    private final BluetoothGattServerCallback serverCallback = new BluetoothGattServerCallback() {
        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            executors.ble().execute(() -> {
                appendLog("Server link state=" + newState + " status=" + status);
                if (newState == BluetoothProfile.STATE_DISCONNECTED && device.equals(subscribedCentral)) {
                    subscribedCentral = null;
                    serverMtu = SpikeProtocol.DEFAULT_ATT_MTU;
                    serverNotifyQueue.clear();
                    serverReassembler.clear();
                    publishState();
                }
            });
        }

        @Override
        public void onMtuChanged(BluetoothDevice device, int mtu) {
            executors.ble().execute(() -> {
                serverMtu = mtu;
                appendLog("Server MTU changed: " + mtu);
                publishState();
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
            executors.ble().execute(() -> {
                int respStatus = BluetoothGatt.GATT_SUCCESS;
                if (SpikeProtocol.CCCD_UUID.equals(descriptor.getUuid())) {
                    boolean notifyOn = Arrays.equals(value, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    subscribedCentral = notifyOn ? device : null;
                    appendLog("Server CCCD " + (notifyOn ? "enabled" : "disabled"));
                } else {
                    respStatus = BluetoothGatt.GATT_FAILURE;
                }
                if (responseNeeded && gattServer != null && hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
                    try {
                        gattServer.sendResponse(device, requestId, respStatus, offset, value);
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
            executors.ble().execute(() -> {
                if (responseNeeded && gattServer != null && hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
                    try {
                        gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null);
                    } catch (SecurityException ignored) {
                    }
                }
                if (!SpikeProtocol.RX_CHAR_UUID.equals(characteristic.getUuid())) {
                    return;
                }
                byte[] assembled = serverReassembler.onFragment(value);
                if (assembled != null) {
                    boolean valid = SpikeProtocol.isValidTestPayload(assembled);
                    appendLog("Server RX complete (" + assembled.length + "B, valid=" + valid + ")");
                    if (valid && subscribedCentral != null && serverTxChar != null && gattServer != null) {
                        echoBackViaServer(subscribedCentral, assembled);
                    }
                }
            });
        }

        @Override
        public void onNotificationSent(BluetoothDevice device, int status) {
            executors.ble().execute(() -> {
                serverNotifyQueue.onOpFinished();
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    appendLog("Server notify error status=" + status);
                }
            });
        }
    };

    private void echoBackViaServer(@NonNull BluetoothDevice device, @NonNull byte[] payload) {
        if (gattServer == null || serverTxChar == null) {
            return;
        }
        int frameId = serverFrameCounter++;
        List<byte[]> fragments = SpikeFragmenter.fragment(frameId, payload, serverMtu);
        for (int i = 0; i < fragments.size(); i++) {
            final byte[] frag = fragments.get(i);
            final String opName = "serverNotify(" + (i + 1) + "/" + fragments.size() + ")";
            serverNotifyQueue.enqueue(new GattOpQueue.Op() {
                @NonNull @Override public String name() { return opName; }

                @Override
                public boolean start() {
                    if (gattServer == null || serverTxChar == null || subscribedCentral == null) {
                        return false;
                    }
                    Outcome<Void> out = BleApiAdapter.notifyCharacteristicChanged(
                            gattServer, device, serverTxChar, false, frag);
                    return out.isSuccess();
                }
            });
        }
        appendLog("Server queued echo " + payload.length + "B in " + fragments.size() + " frags");
    }

    // --- Scanning (Central role) ---

    @SuppressLint("MissingPermission")
    private void startScanInternal() {
        if (!hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
            appendLog("Missing BLUETOOTH_SCAN permission");
            return;
        }
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
            appendLog("Bluetooth is disabled");
            return;
        }
        BluetoothLeScanner scanner = bluetoothAdapter.getBluetoothLeScanner();
        if (scanner == null) {
            appendLog("Scanner unavailable (scanner == null)");
            return;
        }

        discoveredDevices.clear();
        peerSnapshots.clear();
        scanStartedMonoMs = clock.monotonicMillis();

        ParcelUuid parcelUuid = new ParcelUuid(SpikeProtocol.SERVICE_UUID);
        ScanFilter filter;
        if (advertLayout == SpikeProtocol.AdvertLayout.OPTION_A_SERVICE_DATA) {
            byte[] dataPrefix = new byte[SpikeProtocol.SERVICE_DATA_BYTES];
            byte[] mask = new byte[SpikeProtocol.SERVICE_DATA_BYTES];
            dataPrefix[0] = SpikeProtocol.PROTOCOL_VERSION;
            mask[0] = (byte) 0xFF;
            filter = new ScanFilter.Builder()
                    .setServiceData(parcelUuid, dataPrefix, mask)
                    .build();
        } else {
            filter = new ScanFilter.Builder()
                    .setServiceUuid(parcelUuid)
                    .build();
        }

        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                .build();

        scanCallback = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                executors.ble().execute(() -> handleScanResult(result));
            }

            @Override
            public void onScanFailed(int errorCode) {
                executors.ble().execute(() -> {
                    scanning = false;
                    appendLog("Scan failed: errorCode=" + errorCode);
                    publishState();
                });
            }
        };

        try {
            scanner.startScan(List.of(filter), settings, scanCallback);
            scanning = true;
            appendLog("Scan started (LOW_POWER, " + advertLayout.name() + ")");
        } catch (SecurityException ex) {
            appendLog("SecurityException starting scan");
        }
    }

    @SuppressLint("MissingPermission")
    private void stopScanInternal() {
        if (bluetoothAdapter != null && scanCallback != null) {
            BluetoothLeScanner scanner = bluetoothAdapter.getBluetoothLeScanner();
            if (scanner != null && hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
                try {
                    scanner.stopScan(scanCallback);
                } catch (SecurityException ignored) {
                }
            }
        }
        scanCallback = null;
        scanning = false;
        appendLog("Scan stopped");
    }

    private void handleScanResult(@NonNull ScanResult result) {
        ScanRecord record = result.getScanRecord();
        byte[] serviceData = record != null
                ? record.getServiceData(new ParcelUuid(SpikeProtocol.SERVICE_UUID))
                : null;
        byte[] ephem = SpikeProtocol.parseServiceData(serviceData);
        if (ephem == null) {
            return;
        }
        String address = result.getDevice().getAddress();
        String ephemHex = SpikeProtocol.toHex(ephem);
        long elapsed = Math.max(0L, clock.monotonicMillis() - scanStartedMonoMs);
        boolean isNew = !discoveredDevices.containsKey(address);
        discoveredDevices.put(address, result.getDevice());
        peerSnapshots.put(address, new SpikeState.DiscoveredPeer(address, ephemHex, result.getRssi(), elapsed));
        if (isNew) {
            appendLog("Discovered ephem=" + ephemHex + " rssi=" + result.getRssi() + " in " + elapsed + " ms");
            publishState();
        }
    }

    // --- GATT Client (Central role) ---

    @SuppressLint("MissingPermission")
    private void connectDeviceInternal(@NonNull BluetoothDevice device) {
        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            appendLog("Missing BLUETOOTH_CONNECT permission");
            return;
        }
        closeClientGattInternal();
        targetDevice = device;
        linkState = "CONNECTING";
        clientMtu = SpikeProtocol.DEFAULT_ATT_MTU;
        publishState();

        cancelConnectTimeout();
        connectTimeoutFuture = executors.ble().schedule(() -> {
            if ("CONNECTING".equals(linkState) || "MTU_NEGOTIATING".equals(linkState)) {
                appendLog("Connect timeout (" + CONNECT_TIMEOUT_MS + " ms)");
                closeClientGattInternal();
                linkState = "FAILED";
                publishState();
                if (cycleRunning) {
                    handleCycleFailure("connect timeout");
                }
            }
        }, CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS);

        try {
            activeGatt = device.connectGatt(this, false, clientCallback, BluetoothDevice.TRANSPORT_LE);
            appendLog("Connecting GATT (TRANSPORT_LE)...");
        } catch (SecurityException ex) {
            appendLog("SecurityException calling connectGatt");
            linkState = "FAILED";
            publishState();
        }
    }

    private final BluetoothGattCallback clientCallback = new BluetoothGattCallback() {
        @Override
        @SuppressLint("MissingPermission")
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            executors.ble().execute(() -> {
                if (gatt != activeGatt) {
                    try {
                        gatt.close();
                    } catch (SecurityException ignored) {
                    }
                    return;
                }
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    appendLog("Client GATT error status=" + status + " newState=" + newState);
                    if (cycleRunning) {
                        cycleStats.recordStatus(status);
                    }
                    if (status == 133) {
                        error133Count++;
                        handleError133();
                    } else {
                        closeClientGattInternal();
                        linkState = "FAILED";
                        publishState();
                        if (cycleRunning) {
                            handleCycleFailure("status=" + status);
                        }
                    }
                    return;
                }

                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    retry133Attempt = 0;
                    linkState = "DISCOVERING_SERVICES";
                    appendLog("GATT connected; queuing discoverServices + requestMtu");
                    publishState();

                    clientOpQueue.enqueue(new GattOpQueue.Op() {
                        @NonNull @Override public String name() { return "discoverServices"; }

                        @Override
                        public boolean start() {
                            try {
                                return activeGatt != null && activeGatt.discoverServices();
                            } catch (SecurityException ex) {
                                return false;
                            }
                        }
                    });
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    closeClientGattInternal();
                    linkState = "IDLE";
                    appendLog("Client GATT disconnected cleanly");
                    publishState();
                }
            });
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            executors.ble().execute(() -> {
                clientOpQueue.onOpFinished();
                if (status != BluetoothGatt.GATT_SUCCESS || gatt != activeGatt) {
                    appendLog("discoverServices failed status=" + status);
                    closeClientGattInternal();
                    linkState = "FAILED";
                    publishState();
                    if (cycleRunning) {
                        handleCycleFailure("discoverServices status=" + status);
                    }
                    return;
                }
                BluetoothGattService svc = gatt.getService(SpikeProtocol.SERVICE_UUID);
                if (svc == null) {
                    appendLog("Nearo service UUID missing on remote");
                    closeClientGattInternal();
                    linkState = "FAILED";
                    publishState();
                    if (cycleRunning) {
                        handleCycleFailure("service missing");
                    }
                    return;
                }
                clientRxChar = svc.getCharacteristic(SpikeProtocol.RX_CHAR_UUID);
                clientTxChar = svc.getCharacteristic(SpikeProtocol.TX_CHAR_UUID);
                if (clientRxChar == null || clientTxChar == null) {
                    appendLog("RX/TX characteristics missing");
                    closeClientGattInternal();
                    linkState = "FAILED";
                    publishState();
                    if (cycleRunning) {
                        handleCycleFailure("chars missing");
                    }
                    return;
                }

                linkState = "MTU_NEGOTIATING";
                clientOpQueue.enqueue(new GattOpQueue.Op() {
                    @NonNull @Override public String name() { return "requestMtu"; }

                    @Override
                    @SuppressLint("MissingPermission")
                    public boolean start() {
                        try {
                            return activeGatt != null && activeGatt.requestMtu(SpikeProtocol.REQUESTED_ATT_MTU);
                        } catch (SecurityException ex) {
                            return false;
                        }
                    }
                });
            });
        }

        @Override
        public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
            executors.ble().execute(() -> {
                clientOpQueue.onOpFinished();
                if (gatt != activeGatt) {
                    return;
                }
                clientMtu = mtu;
                appendLog("Negotiated MTU=" + mtu + " status=" + status);
                enableTxNotificationsInternal(gatt);
            });
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
            executors.ble().execute(() -> {
                clientOpQueue.onOpFinished();
                if (gatt != activeGatt) {
                    return;
                }
                cancelConnectTimeout();
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    appendLog("CCCD write failed status=" + status);
                    closeClientGattInternal();
                    linkState = "FAILED";
                    publishState();
                    if (cycleRunning) {
                        handleCycleFailure("CCCD status=" + status);
                    }
                    return;
                }
                linkState = "READY";
                appendLog("Link READY (MTU=" + clientMtu + ")");
                publishState();
                if (cycleRunning && !awaitingCycleEcho) {
                    awaitingCycleEcho = true;
                    activeCycleSeq = cycleTotal;
                    byte[] payload = SpikeProtocol.buildTestPayload(activeCycleSeq, TEST_FRAME_BYTES);
                    sendClientPayloadInternal(payload, activeCycleSeq);
                }
            });
        }

        @Override
        public void onCharacteristicWrite(
                BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            executors.ble().execute(() -> {
                clientOpQueue.onOpFinished();
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    appendLog("Client RX write error status=" + status);
                }
            });
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(
                BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            byte[] value = characteristic.getValue();
            if (value != null) {
                byte[] copy = value.clone();
                executors.ble().execute(() -> handleClientNotification(characteristic, copy));
            }
        }

        @Override
        public void onCharacteristicChanged(
                @NonNull BluetoothGatt gatt,
                @NonNull BluetoothGattCharacteristic characteristic,
                @NonNull byte[] value) {
            byte[] copy = value.clone();
            executors.ble().execute(() -> handleClientNotification(characteristic, copy));
        }
    };

    @SuppressLint("MissingPermission")
    private void enableTxNotificationsInternal(@NonNull BluetoothGatt gatt) {
        if (clientTxChar == null) {
            return;
        }
        try {
            gatt.setCharacteristicNotification(clientTxChar, true);
        } catch (SecurityException ex) {
            appendLog("SecurityException enabling local notification");
            return;
        }
        BluetoothGattDescriptor cccd = clientTxChar.getDescriptor(SpikeProtocol.CCCD_UUID);
        if (cccd == null) {
            appendLog("CCCD descriptor missing on TX");
            return;
        }
        clientOpQueue.enqueue(new GattOpQueue.Op() {
            @NonNull @Override public String name() { return "writeCccd"; }

            @Override
            public boolean start() {
                if (activeGatt == null) {
                    return false;
                }
                Outcome<Void> out = BleApiAdapter.writeDescriptor(
                        activeGatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                return out.isSuccess();
            }
        });
    }

    private void sendClientPayloadInternal(@NonNull byte[] payload, int sequence) {
        if (activeGatt == null || clientRxChar == null || !"READY".equals(linkState)) {
            appendLog("Cannot send: link not READY (state=" + linkState + ")");
            return;
        }
        int frameId = sequence & 0xFF;
        List<byte[]> fragments = SpikeFragmenter.fragment(frameId, payload, clientMtu);
        for (int i = 0; i < fragments.size(); i++) {
            final byte[] frag = fragments.get(i);
            final String opName = "txFrag(" + (i + 1) + "/" + fragments.size() + ")";
            clientOpQueue.enqueue(new GattOpQueue.Op() {
                @NonNull @Override public String name() { return opName; }

                @Override
                public boolean start() {
                    if (activeGatt == null || clientRxChar == null) {
                        return false;
                    }
                    Outcome<Void> out = BleApiAdapter.writeCharacteristic(
                            activeGatt, clientRxChar, frag, clientWriteType);
                    return out.isSuccess();
                }
            });
        }
        appendLog("Queued " + payload.length + "B frame (#" + sequence + ") in "
                + fragments.size() + " frags");
    }

    private void handleClientNotification(
            @NonNull BluetoothGattCharacteristic characteristic, @NonNull byte[] fragment) {
        if (!SpikeProtocol.TX_CHAR_UUID.equals(characteristic.getUuid())) {
            return;
        }
        byte[] assembled = clientReassembler.onFragment(fragment);
        if (assembled == null) {
            return;
        }
        boolean valid = SpikeProtocol.isValidTestPayload(assembled);
        if (cycleRunning && awaitingCycleEcho) {
            appendLog("Client echo received (" + assembled.length + "B, valid=" + valid + ")");
            awaitingCycleEcho = false;
            if (valid && assembled.length == TEST_FRAME_BYTES) {
                cycleSuccess++;
                long elapsed = clock.monotonicMillis() - cycleStartMonoMs;
                cycleStats.recordLatency(elapsed);
                appendLog("Cycle " + cycleTotal + "/" + TARGET_CYCLES + " PASS (" + elapsed + " ms)");
                closeClientGattInternal();
                linkState = "IDLE";
                scheduleNextCycle();
            } else {
                handleCycleFailure("corrupted echo payload");
            }
        } else if (pendingManualSeq != -1
                && assembled.length == pendingManualSize
                && SpikeProtocol.extractSequence(assembled) == pendingManualSeq) {
            long rtt = Math.max(0L, clock.monotonicMillis() - pendingManualStartMonoMs);
            pendingManualSeq = -1;
            appendLog("Client echo received (" + assembled.length + "B, valid=" + valid + ", rtt=" + rtt + " ms)");
        } else {
            appendLog("Client echo received (" + assembled.length + "B, valid=" + valid + ")");
        }
    }

    private void handleError133() {
        closeClientGattInternal();
        if (retry133Attempt < MAX_133_RETRIES && targetDevice != null) {
            retry133Attempt++;
            long delayMs = 300L * (1L << (retry133Attempt - 1));
            appendLog("GATT 133: retrying attempt " + retry133Attempt + "/" + MAX_133_RETRIES
                    + " in " + delayMs + " ms");
            linkState = "RETRY_WAIT";
            publishState();
            final BluetoothDevice deviceToRetry = targetDevice;
            retryFuture = executors.ble().schedule(
                    () -> connectDeviceInternal(deviceToRetry),
                    delayMs,
                    TimeUnit.MILLISECONDS);
        } else {
            linkState = "FAILED_133";
            publishState();
            if (cycleRunning) {
                handleCycleFailure("GATT 133 retries exhausted");
            }
        }
    }

    private void startNextCycleInternal() {
        if (!cycleRunning || targetDevice == null) {
            return;
        }
        if (cycleTotal >= TARGET_CYCLES) {
            cycleRunning = false;
            logCycleSummary("DONE");
            publishState();
            return;
        }
        cycleTotal++;
        cycleStartMonoMs = clock.monotonicMillis();
        retry133Attempt = 0;
        awaitingCycleEcho = false;
        connectDeviceInternal(targetDevice);
    }

    private void scheduleNextCycle() {
        if (!cycleRunning) {
            publishState();
            return;
        }
        publishState();
        retryFuture = executors.ble().schedule(this::startNextCycleInternal, 250L, TimeUnit.MILLISECONDS);
    }

    private void handleCycleFailure(@NonNull String reason) {
        awaitingCycleEcho = false;
        cycleFailures++;
        appendLog("Cycle " + cycleTotal + "/" + TARGET_CYCLES + " FAIL: " + reason);
        closeClientGattInternal();
        linkState = "IDLE";
        scheduleNextCycle();
    }

    private void logCycleSummary(@NonNull String statusLabel) {
        int pct = cycleTotal > 0 ? Math.round((cycleSuccess * 100f) / cycleTotal) : 0;
        appendLog("100-cycle " + statusLabel + ": ok=" + cycleSuccess + "/" + cycleTotal
                + " (" + pct + "%), fail=" + cycleFailures
                + ", med=" + cycleStats.medianMs() + "ms, p95=" + cycleStats.p95Ms()
                + "ms, statuses=" + cycleStats.formatStatusCounts());
    }

    private void stopCyclesInternal() {
        cycleRunning = false;
        awaitingCycleEcho = false;
        if (retryFuture != null) {
            retryFuture.cancel(false);
            retryFuture = null;
        }
    }

    @SuppressLint("MissingPermission")
    private void closeClientGattInternal() {
        cancelConnectTimeout();
        if (retryFuture != null) {
            retryFuture.cancel(false);
            retryFuture = null;
        }
        clientOpQueue.clear();
        clientReassembler.clear();
        clientRxChar = null;
        clientTxChar = null;
        if (activeGatt != null) {
            try {
                activeGatt.disconnect();
            } catch (SecurityException ignored) {
            }
            try {
                activeGatt.close();
            } catch (SecurityException ignored) {
            }
            activeGatt = null;
        }
    }

    private void cancelConnectTimeout() {
        if (connectTimeoutFuture != null) {
            connectTimeoutFuture.cancel(false);
            connectTimeoutFuture = null;
        }
    }

    private boolean hasPermission(@NonNull String permission) {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasAnyBluetoothPermission() {
        return hasPermission(Manifest.permission.BLUETOOTH_SCAN)
                || hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
                || hasPermission(Manifest.permission.BLUETOOTH_CONNECT);
    }

    private void appendLog(@NonNull String line) {
        String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
                .format(new Date(clock.currentTimeMillis()));
        String entry = ts + " " + line;
        NLog.d(TAG, line);
        if (logBuffer.size() >= MAX_LOG_LINES) {
            logBuffer.removeFirst();
        }
        logBuffer.addLast(entry);
        publishState();
    }

    private void publishState() {
        boolean supported = getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
        boolean enabled = bluetoothAdapter != null && bluetoothAdapter.isEnabled();
        boolean multiAdv = bluetoothAdapter != null && enabled
                && bluetoothAdapter.isMultipleAdvertisementSupported();

        StringBuilder logs = new StringBuilder();
        for (String line : logBuffer) {
            logs.append(line).append('\n');
        }
        String statsTail = cycleStats.sampleCount() > 0
                ? ", med=" + cycleStats.medianMs() + "ms, p95=" + cycleStats.p95Ms() + "ms"
                : "";
        String cycleSummary = cycleRunning
                ? "Running " + cycleTotal + "/" + TARGET_CYCLES
                        + " (ok=" + cycleSuccess + ", fail=" + cycleFailures + statsTail + ")"
                : (cycleTotal > 0
                        ? "Done " + cycleTotal + " (ok=" + cycleSuccess + ", fail=" + cycleFailures + statsTail + ")"
                        : "Idle");

        stateLiveData.postValue(new SpikeState(
                supported,
                enabled,
                multiAdv,
                advertising,
                scanning,
                linkState,
                clientMtu,
                serverMtu,
                error133Count,
                cycleSummary,
                new ArrayList<>(peerSnapshots.values()),
                logs.toString()));
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.spike_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        NotificationManager mgr = getSystemService(NotificationManager.class);
        if (mgr != null) {
            mgr.createNotificationChannel(channel);
        }
    }

    @NonNull
    private Notification buildNotification(@NonNull String contentText) {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(contentText)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .build();
    }
}
