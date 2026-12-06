package com.nearo.app.transport.ble;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.ParcelUuid;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.util.concurrent.ScheduledExecutorService;

/**
 * Manages BLE peripheral advertising containing only the Nearo service UUID, protocol version, and
 * rotating 8-byte ephemeral ID. All calls run exclusively on {@code bleExecutor}.
 */
public final class BleAdvertiser {

    private static final String TAG = "BleAdvertiser";

    public interface Callback {
        void onAdvertiseStarted();

        void onAdvertiseFailed(@NonNull ErrorCode error);
    }

    private final Context appContext;
    private final ScheduledExecutorService bleExecutor;
    @Nullable private final BluetoothManager bluetoothManager;

    @Nullable private AdvertiseCallback activeCallback;
    private boolean advertising = false;

    public BleAdvertiser(
            @NonNull Context context,
            @NonNull ScheduledExecutorService bleExecutor) {
        this.appContext = context.getApplicationContext();
        this.bleExecutor = bleExecutor;
        this.bluetoothManager = (BluetoothManager) appContext.getSystemService(Context.BLUETOOTH_SERVICE);
    }

    /**
     * Starts or restarts advertising with {@code ephemeralId}. Must be called on {@code bleExecutor}.
     */
    @SuppressLint("MissingPermission")
    @NonNull
    public Outcome<Void> startOrRotate(
            @NonNull byte[] ephemeralId,
            @Nullable Callback callback) {
        stop();

        if (!hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "missing_bluetooth_advertise");
        }
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()) {
            return Outcome.failure(ErrorCode.BLE_UNSUPPORTED, "adapter_unavailable_or_off");
        }
        if (!adapter.isMultipleAdvertisementSupported()) {
            return Outcome.failure(ErrorCode.BLE_UNSUPPORTED, "advertising_unsupported");
        }
        BluetoothLeAdvertiser advertiser = adapter.getBluetoothLeAdvertiser();
        if (advertiser == null) {
            return Outcome.failure(ErrorCode.BLE_UNSUPPORTED, "advertiser_null");
        }

        byte[] serviceData = AdvertPayloadCodec.encodeServiceData(ephemeralId);
        ParcelUuid parcelUuid = new ParcelUuid(ProtocolConstants.SERVICE_UUID);

        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_LOW)
                .setConnectable(true)
                .setTimeout(0)
                .build();

        AdvertiseData data = new AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addServiceData(parcelUuid, serviceData)
                .build();

        AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
            @Override
            public void onStartSuccess(AdvertiseSettings settingsInEffect) {
                bleExecutor.execute(() -> {
                    advertising = true;
                    NLog.d(TAG, "Advertising started");
                    if (callback != null) {
                        callback.onAdvertiseStarted();
                    }
                });
            }

            @Override
            public void onStartFailure(int errorCode) {
                bleExecutor.execute(() -> {
                    advertising = false;
                    activeCallback = null;
                    NLog.w(TAG, "Advertising start failed code=" + errorCode);
                    if (callback != null) {
                        callback.onAdvertiseFailed(ErrorCode.BLE_UNSUPPORTED);
                    }
                });
            }
        };

        try {
            advertiser.startAdvertising(settings, data, advertiseCallback);
            activeCallback = advertiseCallback;
            return Outcome.success(null);
        } catch (SecurityException ex) {
            activeCallback = null;
            advertising = false;
            NLog.w(TAG, "SecurityException starting advertise");
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "bluetooth_advertise_revoked");
        }
    }

    /**
     * Stops active advertising if running. Must be called on {@code bleExecutor}.
     */
    @SuppressLint("MissingPermission")
    public void stop() {
        BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
        if (adapter != null && activeCallback != null && hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)) {
            BluetoothLeAdvertiser advertiser = adapter.getBluetoothLeAdvertiser();
            if (advertiser != null) {
                try {
                    advertiser.stopAdvertising(activeCallback);
                } catch (SecurityException ignored) {
                }
            }
        }
        activeCallback = null;
        advertising = false;
    }

    public boolean isAdvertising() {
        return advertising;
    }

    private boolean hasPermission(@NonNull String permission) {
        return ContextCompat.checkSelfPermission(appContext, permission)
                == PackageManager.PERMISSION_GRANTED;
    }
}
