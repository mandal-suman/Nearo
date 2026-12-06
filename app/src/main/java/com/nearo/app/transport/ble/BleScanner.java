package com.nearo.app.transport.ble;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.ParcelUuid;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Hex;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Runs a single long-lived low-power BLE scan filtered by Nearo's service UUID / version byte.
 * Deduplicates sightings by ephemeral ID and never exposes device MAC addresses outside
 * {@code transport/ble}. All operations execute on {@code bleExecutor}.
 */
public final class BleScanner {

    private static final String TAG = "BleScanner";
    private static final int MAX_TRACKED_DEVICES = 100;

    public interface Listener {
        void onSighting(@NonNull PeerSighting sighting);

        void onScanError(@NonNull ErrorCode error);
    }

    private final Context appContext;
    private final ScheduledExecutorService bleExecutor;
    private final Clock clock;
    @Nullable private final BluetoothManager bluetoothManager;

    private final Map<String, BluetoothDevice> devicesByHandle = new LinkedHashMap<>();

    @Nullable private ScanCallback activeCallback;
    private boolean scanning = false;
    private int malformedCount = 0;

    public BleScanner(
            @NonNull Context context,
            @NonNull ScheduledExecutorService bleExecutor,
            @NonNull Clock clock) {
        this.appContext = context.getApplicationContext();
        this.bleExecutor = bleExecutor;
        this.clock = clock;
        this.bluetoothManager = (BluetoothManager) appContext.getSystemService(Context.BLUETOOTH_SERVICE);
    }

    /**
     * Starts scanning if not already active. Must be called on {@code bleExecutor}.
     */
    @SuppressLint("MissingPermission")
    @NonNull
    public Outcome<Void> startIfNeeded(@NonNull Listener listener) {
        if (scanning && activeCallback != null) {
            return Outcome.success(null);
        }
        if (!hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "missing_bluetooth_scan");
        }
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()) {
            return Outcome.failure(ErrorCode.BLE_UNSUPPORTED, "adapter_unavailable_or_off");
        }
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            return Outcome.failure(ErrorCode.BLE_UNSUPPORTED, "scanner_null");
        }

        ParcelUuid parcelUuid = new ParcelUuid(ProtocolConstants.SERVICE_UUID);
        byte[] dataPrefix = new byte[AdvertPayloadCodec.SERVICE_DATA_BYTES];
        byte[] mask = new byte[AdvertPayloadCodec.SERVICE_DATA_BYTES];
        dataPrefix[0] = ProtocolConstants.PROTOCOL_VERSION;
        mask[0] = (byte) 0xFF;

        ScanFilter filter = new ScanFilter.Builder()
                .setServiceData(parcelUuid, dataPrefix, mask)
                .build();

        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                .build();

        ScanCallback callback = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                bleExecutor.execute(() -> handleScanResult(result, listener));
            }

            @Override
            public void onScanFailed(int errorCode) {
                bleExecutor.execute(() -> {
                    scanning = false;
                    activeCallback = null;
                    NLog.w(TAG, "Scan failed code=" + errorCode);
                    listener.onScanError(ErrorCode.CONNECT_TIMEOUT);
                });
            }
        };

        try {
            scanner.startScan(Collections.singletonList(filter), settings, callback);
            activeCallback = callback;
            scanning = true;
            NLog.d(TAG, "Low-power scan started");
            return Outcome.success(null);
        } catch (SecurityException ex) {
            activeCallback = null;
            scanning = false;
            NLog.w(TAG, "SecurityException starting scan");
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "bluetooth_scan_revoked");
        }
    }

    /**
     * Stops active scanning and clears cached device handles. Must be called on {@code bleExecutor}.
     */
    @SuppressLint("MissingPermission")
    public void stop() {
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
        if (adapter != null && activeCallback != null && hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
            BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
            if (scanner != null) {
                try {
                    scanner.stopScan(activeCallback);
                } catch (SecurityException ignored) {
                }
            }
        }
        activeCallback = null;
        scanning = false;
        devicesByHandle.clear();
    }

    @Nullable
    public BluetoothDevice getDeviceForHandle(@NonNull PeerHandle handle) {
        return devicesByHandle.get(handle.getId());
    }

    public boolean isScanning() {
        return scanning;
    }

    public int getMalformedCount() {
        return malformedCount;
    }

    private void handleScanResult(@NonNull ScanResult result, @NonNull Listener listener) {
        if (!scanning) {
            return;
        }
        ScanRecord record = result.getScanRecord();
        byte[] rawServiceData = record != null
                ? record.getServiceData(new ParcelUuid(ProtocolConstants.SERVICE_UUID))
                : null;
        byte[] ephemeralId = AdvertPayloadCodec.parseServiceData(rawServiceData);
        if (ephemeralId == null) {
            malformedCount++;
            return;
        }

        String ephemHex = Hex.encode(ephemeralId);
        String handleId = "eph-" + ephemHex;
        if (!devicesByHandle.containsKey(handleId) && devicesByHandle.size() >= MAX_TRACKED_DEVICES) {
            var it = devicesByHandle.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        devicesByHandle.put(handleId, result.getDevice());

        listener.onSighting(new PeerSighting(
                new PeerHandle(handleId),
                ephemeralId,
                result.getRssi(),
                clock.currentTimeMillis()));
    }

    private boolean hasPermission(@NonNull String permission) {
        return ContextCompat.checkSelfPermission(appContext, permission)
                == PackageManager.PERMISSION_GRANTED;
    }
}
