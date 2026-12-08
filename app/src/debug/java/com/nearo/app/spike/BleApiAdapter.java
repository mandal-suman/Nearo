package com.nearo.app.spike;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothStatusCodes;
import android.os.Build;

import androidx.annotation.NonNull;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

/**
 * Compatibility adapter bridging Android 13 (API 33) BLE write/notify overloads and the
 * legacy API 31-32 methods. Keeps version-branching out of GATT state machines.
 *
 * <p>Callers must already hold {@code BLUETOOTH_CONNECT} permission; {@link SecurityException} is
 * still caught defensively because users can revoke Bluetooth permissions at runtime.
 */
public final class BleApiAdapter {

    private BleApiAdapter() {
    }

    @SuppressLint("MissingPermission")
    @NonNull
    public static Outcome<Void> writeCharacteristic(
            @NonNull BluetoothGatt gatt,
            @NonNull BluetoothGattCharacteristic characteristic,
            @NonNull byte[] value,
            int writeType) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                int status = gatt.writeCharacteristic(characteristic, value, writeType);
                if (status == BluetoothStatusCodes.SUCCESS) {
                    return Outcome.success(null);
                }
                return Outcome.failure(ErrorCode.FRAME_INVALID, "writeCharacteristic status=" + status);
            } else {
                return writeCharacteristicLegacy(gatt, characteristic, value, writeType);
            }
        } catch (SecurityException ex) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "BLUETOOTH_CONNECT revoked");
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    @NonNull
    private static Outcome<Void> writeCharacteristicLegacy(
            @NonNull BluetoothGatt gatt,
            @NonNull BluetoothGattCharacteristic characteristic,
            @NonNull byte[] value,
            int writeType) {
        characteristic.setWriteType(writeType);
        characteristic.setValue(value);
        boolean ok = gatt.writeCharacteristic(characteristic);
        return ok ? Outcome.success(null)
                : Outcome.failure(ErrorCode.FRAME_INVALID, "legacy writeCharacteristic returned false");
    }

    @SuppressLint("MissingPermission")
    @NonNull
    public static Outcome<Void> writeDescriptor(
            @NonNull BluetoothGatt gatt,
            @NonNull BluetoothGattDescriptor descriptor,
            @NonNull byte[] value) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                int status = gatt.writeDescriptor(descriptor, value);
                if (status == BluetoothStatusCodes.SUCCESS) {
                    return Outcome.success(null);
                }
                return Outcome.failure(ErrorCode.FRAME_INVALID, "writeDescriptor status=" + status);
            } else {
                return writeDescriptorLegacy(gatt, descriptor, value);
            }
        } catch (SecurityException ex) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "BLUETOOTH_CONNECT revoked");
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    @NonNull
    private static Outcome<Void> writeDescriptorLegacy(
            @NonNull BluetoothGatt gatt,
            @NonNull BluetoothGattDescriptor descriptor,
            @NonNull byte[] value) {
        descriptor.setValue(value);
        boolean ok = gatt.writeDescriptor(descriptor);
        return ok ? Outcome.success(null)
                : Outcome.failure(ErrorCode.FRAME_INVALID, "legacy writeDescriptor returned false");
    }

    @SuppressLint("MissingPermission")
    @NonNull
    public static Outcome<Void> notifyCharacteristicChanged(
            @NonNull BluetoothGattServer server,
            @NonNull BluetoothDevice device,
            @NonNull BluetoothGattCharacteristic characteristic,
            boolean confirm,
            @NonNull byte[] value) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                int status = server.notifyCharacteristicChanged(device, characteristic, confirm, value);
                if (status == BluetoothStatusCodes.SUCCESS) {
                    return Outcome.success(null);
                }
                return Outcome.failure(ErrorCode.FRAME_INVALID, "notifyCharacteristicChanged status=" + status);
            } else {
                return notifyCharacteristicChangedLegacy(server, device, characteristic, confirm, value);
            }
        } catch (SecurityException ex) {
            return Outcome.failure(ErrorCode.PERMISSION_DENIED, "BLUETOOTH_CONNECT revoked");
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    @NonNull
    private static Outcome<Void> notifyCharacteristicChangedLegacy(
            @NonNull BluetoothGattServer server,
            @NonNull BluetoothDevice device,
            @NonNull BluetoothGattCharacteristic characteristic,
            boolean confirm,
            @NonNull byte[] value) {
        characteristic.setValue(value);
        boolean ok = server.notifyCharacteristicChanged(device, characteristic, confirm);
        return ok ? Outcome.success(null)
                : Outcome.failure(ErrorCode.FRAME_INVALID, "legacy notifyCharacteristicChanged returned false");
    }
}
