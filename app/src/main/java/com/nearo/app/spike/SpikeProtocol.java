package com.nearo.app.spike;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;

/**
 * Provisional protocol constants and advertisement payload helpers for the Phase 1 BLE spike.
 * Throwaway spike code; values are finalized into {@code docs/protocol.md} after device matrix testing.
 */
public final class SpikeProtocol {

    public static final byte PROTOCOL_VERSION = 0x01;

    /** Provisional 128-bit Nearo service UUID from docs/protocol.md. */
    public static final UUID SERVICE_UUID = UUID.fromString("42529c99-2c1a-4e4a-b8d9-894639ebf338");
    /** Provisional RX characteristic: central -> peripheral write. */
    public static final UUID RX_CHAR_UUID = UUID.fromString("42529c9a-2c1a-4e4a-b8d9-894639ebf338");
    /** Provisional TX characteristic: peripheral -> central notify. */
    public static final UUID TX_CHAR_UUID = UUID.fromString("42529c9b-2c1a-4e4a-b8d9-894639ebf338");
    /** Standard Bluetooth SIG Client Characteristic Configuration Descriptor. */
    public static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public static final int DEFAULT_ATT_MTU = 23;
    public static final int REQUESTED_ATT_MTU = 517;
    public static final int ATT_HEADER_BYTES = 3;
    public static final int FRAG_HEADER_BYTES = 3;
    public static final int MAX_FRAME_BYTES = 4096;
    public static final int MAX_FRAGMENTS = 255;
    public static final int EPHEMERAL_ID_BYTES = 8;
    public static final int SERVICE_DATA_BYTES = 1 + EPHEMERAL_ID_BYTES;

    public enum AdvertLayout {
        /** Primary advert contains 128-bit Service Data (version + 8-byte ephemeral ID). */
        OPTION_A_SERVICE_DATA,
        /** Primary advert contains 128-bit Service UUID; scan response carries Service Data. */
        OPTION_B_UUID_AND_SCAN_RESPONSE
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private SpikeProtocol() {
    }

    @NonNull
    public static byte[] generateEphemeralId() {
        byte[] id = new byte[EPHEMERAL_ID_BYTES];
        RANDOM.nextBytes(id);
        return id;
    }

    /**
     * Encodes 9-byte Service Data payload: [protocolVersion (1B), ephemeralId (8B)].
     */
    @NonNull
    public static byte[] buildServiceData(@NonNull byte[] ephemeralId) {
        if (ephemeralId.length != EPHEMERAL_ID_BYTES) {
            throw new IllegalArgumentException("ephemeralId must be 8 bytes");
        }
        byte[] out = new byte[SERVICE_DATA_BYTES];
        out[0] = PROTOCOL_VERSION;
        System.arraycopy(ephemeralId, 0, out, 1, EPHEMERAL_ID_BYTES);
        return out;
    }

    /**
     * Validates and extracts the 8-byte ephemeral ID from Service Data, or returns {@code null}
     * if length or protocol version is invalid.
     */
    @Nullable
    public static byte[] parseServiceData(@Nullable byte[] serviceData) {
        if (serviceData == null || serviceData.length != SERVICE_DATA_BYTES) {
            return null;
        }
        if (serviceData[0] != PROTOCOL_VERSION) {
            return null;
        }
        return Arrays.copyOfRange(serviceData, 1, SERVICE_DATA_BYTES);
    }

    /**
     * Builds a 1024-byte test frame with a 4-byte sequence tag and deterministic fill pattern
     * so both sides can verify intact round-trip delivery across fragmentation.
     */
    @NonNull
    public static byte[] buildTestPayload(int sequence, int sizeBytes) {
        if (sizeBytes < 4 || sizeBytes > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("sizeBytes out of bounds: " + sizeBytes);
        }
        ByteBuffer buf = ByteBuffer.allocate(sizeBytes);
        buf.putInt(sequence);
        for (int i = 4; i < sizeBytes; i++) {
            buf.put((byte) ((sequence + i) & 0xFF));
        }
        return buf.array();
    }

    public static boolean isValidTestPayload(@Nullable byte[] payload) {
        if (payload == null || payload.length < 4 || payload.length > MAX_FRAME_BYTES) {
            return false;
        }
        return isValidTestPayload(payload, payload.length);
    }

    public static int extractSequence(@NonNull byte[] payload) {
        return ByteBuffer.wrap(payload, 0, 4).getInt();
    }

    public static boolean isValidTestPayload(@Nullable byte[] payload, int expectedSizeBytes) {
        if (payload == null || payload.length != expectedSizeBytes || payload.length < 4) {
            return false;
        }
        ByteBuffer buf = ByteBuffer.wrap(payload);
        int seq = buf.getInt();
        for (int i = 4; i < payload.length; i++) {
            if (payload[i] != (byte) ((seq + i) & 0xFF)) {
                return false;
            }
        }
        return true;
    }

    @NonNull
    public static String toHex(@NonNull byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
