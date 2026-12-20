package com.nearo.app.messaging.frame;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Wire protocol and framing constants from {@code docs/protocol.md}.
 * Pure Java (no Android imports) so messaging and framing layers run on the JVM.
 */
public final class ProtocolConstants {

    public static final byte PROTOCOL_VERSION = 0x01;

    /** Provisional 128-bit Nearo BLE service UUID. */
    public static final UUID SERVICE_UUID = UUID.fromString("42529c99-2c1a-4e4a-b8d9-894639ebf338");
    /** Provisional RX characteristic (central -> peripheral write). */
    public static final UUID RX_CHAR_UUID = UUID.fromString("42529c9a-2c1a-4e4a-b8d9-894639ebf338");
    /** Provisional TX characteristic (peripheral -> central notify). */
    public static final UUID TX_CHAR_UUID = UUID.fromString("42529c9b-2c1a-4e4a-b8d9-894639ebf338");
    /** Standard Bluetooth SIG Client Characteristic Configuration Descriptor (0x2902). */
    public static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    /** Frame header: version (1B) + type (1B) + length (2B u16). */
    public static final int FRAME_HEADER_BYTES = 4;
    /** Maximum total frame size in v1 (header + payload), in bytes. */
    public static final int MAX_FRAME_BYTES = 4096;
    /** Maximum payload size in v1, in bytes. */
    public static final int MAX_PAYLOAD_BYTES = MAX_FRAME_BYTES - FRAME_HEADER_BYTES;

    /** BLE ATT header overhead in bytes. */
    public static final int ATT_HEADER_BYTES = 3;
    /** Fragment header: frameId (1B) + fragIndex (1B) + fragTotal (1B), in bytes. */
    public static final int FRAG_HEADER_BYTES = 3;
    /** Default Android BLE ATT MTU when negotiation has not increased it. */
    public static final int DEFAULT_ATT_MTU = 23;
    /** Maximum ATT MTU requested on Android BLE connections. */
    public static final int REQUESTED_ATT_MTU = 517;
    /** Maximum fragments per frame (fits in unsigned 1-byte fragTotal). */
    public static final int MAX_FRAGMENTS = 255;

    /** Default fragment reassembly timeout, in milliseconds. */
    public static final long REASSEMBLY_TIMEOUT_MS = 5_000L;
    /** Maximum concurrent incomplete frames tracked per link direction. */
    public static final int MAX_CONCURRENT_PARTIAL_FRAMES = 2;

    /** Advertising ephemeral ID size, in bytes. */
    public static final int EPHEMERAL_ID_BYTES = 8;
    /** X25519 static public key size, in bytes. */
    public static final int PUBLIC_KEY_BYTES = 32;
    /** Connection request ID size, in bytes. */
    public static final int REQUEST_ID_BYTES = 16;
    /** Message ID size, in bytes. */
    public static final int MESSAGE_ID_BYTES = 16;

    /** Ephemeral ID rotation interval, in milliseconds (15 minutes). */
    public static final long EPHEMERAL_ID_ROTATION_MS = 15 * 60_000L;
    /** Default discovery session timeout, in milliseconds (10 minutes). */
    public static final long DEFAULT_DISCOVERY_TIMEOUT_MS = 10 * 60_000L;

    /** Link state timeouts, in milliseconds. */
    public static final long CONNECT_TIMEOUT_MS = 10_000L;
    public static final long MTU_TIMEOUT_MS = 5_000L;
    public static final long HANDSHAKE_TIMEOUT_MS = 10_000L;
    public static final long NEGOTIATION_TIMEOUT_MS = 5_000L;
    public static final long IDLE_TIMEOUT_MS = 60_000L;

    /** Authenticated capability negotiation constants (ADR-0001). */
    public static final byte CAPABILITIES_VERSION = 0x01;
    public static final int MIN_NEGOTIATED_FRAME_BYTES = 512;
    public static final int MAX_MANDATORY_FEATURES = 16;
    public static final int MAX_OPTIONAL_FEATURES = 32;
    public static final int MAX_SUPPORTED_TRANSPORTS = 8;
    public static final byte SECURITY_PROFILE_BASELINE_NOISE_XX = 0x01;
    public static final int FEATURE_CAPABILITY_NEGOTIATION_V1 = 0x0001;
    public static final int TRANSPORT_BLE_GATT = 0x01;
    public static final long LEGACY_FALLBACK_TTL_MS = 60_000L;

    public static final byte REJECT_REASON_DECLINED = 0x00;
    public static final byte ACK_STATUS_RECEIVED = 0x00;

    public static final String NOISE_PATTERN = "Noise_XX_25519_ChaChaPoly_BLAKE2s";
    public static final byte[] NOISE_PROLOGUE_PREFIX =
            "Nearo/1".getBytes(StandardCharsets.US_ASCII);

    private ProtocolConstants() {
    }
}
