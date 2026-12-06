package com.nearo.app.transport.ble;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.messaging.frame.ProtocolConstants;

import java.util.Arrays;

/**
 * Encodes and parses the 9-byte Nearo BLE Service Data payload:
 * {@code [protocolVersion (1B), ephemeralId (8B)]}. Pure Java for JVM testing.
 */
public final class AdvertPayloadCodec {

    public static final int SERVICE_DATA_BYTES = 1 + ProtocolConstants.EPHEMERAL_ID_BYTES;

    private AdvertPayloadCodec() {
    }

    @NonNull
    public static byte[] encodeServiceData(@NonNull byte[] ephemeralId) {
        if (ephemeralId.length != ProtocolConstants.EPHEMERAL_ID_BYTES) {
            throw new IllegalArgumentException("ephemeralId must be 8 bytes");
        }
        byte[] out = new byte[SERVICE_DATA_BYTES];
        out[0] = ProtocolConstants.PROTOCOL_VERSION;
        System.arraycopy(ephemeralId, 0, out, 1, ProtocolConstants.EPHEMERAL_ID_BYTES);
        return out;
    }

    /**
     * Validates and extracts the 8-byte ephemeral ID, returning {@code null} if malformed or for an
     * unknown protocol version.
     */
    @Nullable
    public static byte[] parseServiceData(@Nullable byte[] serviceData) {
        if (serviceData == null || serviceData.length != SERVICE_DATA_BYTES) {
            return null;
        }
        if (serviceData[0] != ProtocolConstants.PROTOCOL_VERSION) {
            return null;
        }
        return Arrays.copyOfRange(serviceData, 1, SERVICE_DATA_BYTES);
    }
}
