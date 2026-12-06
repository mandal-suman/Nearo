package com.nearo.app.transport.ble;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

/**
 * Checks BLE hardware, adapter power, runtime permissions, and peripheral advertising support
 * without leaking {@code android.bluetooth.*} types into UI packages.
 */
public final class BleCapabilityChecker {

    public enum Status {
        READY,
        BLE_UNSUPPORTED,
        BLUETOOTH_DISABLED,
        PERMISSION_DENIED,
        ADVERTISING_UNSUPPORTED
    }

    public static final String ACTION_BLUETOOTH_STATE_CHANGED =
            BluetoothAdapter.ACTION_STATE_CHANGED;

    private BleCapabilityChecker() {
    }

    @NonNull
    public static Status check(@NonNull Context context) {
        Context app = context.getApplicationContext();
        PackageManager pm = app.getPackageManager();
        if (pm == null || !pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            return Status.BLE_UNSUPPORTED;
        }

        if (!hasBlePermissions(app)) {
            return Status.PERMISSION_DENIED;
        }

        BluetoothManager bm = (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
        if (adapter == null) {
            return Status.BLE_UNSUPPORTED;
        }
        if (!adapter.isEnabled()) {
            return Status.BLUETOOTH_DISABLED;
        }
        if (!adapter.isMultipleAdvertisementSupported() || adapter.getBluetoothLeAdvertiser() == null) {
            return Status.ADVERTISING_UNSUPPORTED;
        }
        return Status.READY;
    }

    public static boolean hasBlePermissions(@NonNull Context context) {
        return hasPermission(context, Manifest.permission.BLUETOOTH_SCAN)
                && hasPermission(context, Manifest.permission.BLUETOOTH_ADVERTISE)
                && hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT);
    }

    private static boolean hasPermission(@NonNull Context context, @NonNull String permission) {
        return ContextCompat.checkSelfPermission(context, permission)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Returns the system Intent to prompt the user to enable Bluetooth without exposing
     * {@code android.bluetooth.*} imports to UI classes.
     */
    @NonNull
    public static Intent createEnableBluetoothIntent() {
        return new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
    }

    /**
     * Parses {@link BluetoothAdapter#ACTION_STATE_CHANGED} without exposing {@code android.bluetooth.*}
     * constants outside {@code transport/ble}.
     */
    public static boolean isBluetoothEnabledBroadcast(@NonNull Intent intent) {
        int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
        return state == BluetoothAdapter.STATE_ON;
    }
}
