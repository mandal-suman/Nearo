package com.nearo.app.util;

/**
 * Typed error codes for expected failures across transport, messaging, storage, and crypto layers.
 * UI maps these codes to user-facing copy instead of catching raw exceptions.
 */
public enum ErrorCode {
    BLE_UNSUPPORTED,
    PERMISSION_DENIED,
    CONNECT_TIMEOUT,
    HANDSHAKE_FAILED,
    FRAME_INVALID,
    UNSUPPORTED_VERSION,
    CAPABILITY_MISMATCH,
    UNKNOWN_FRAME_TYPE,
    PEER_BLOCKED,
    RATE_LIMITED,
    CRYPTO_ERROR,
    STORAGE_ERROR,
    INVALID_INPUT,
    LINK_CLOSED
}
