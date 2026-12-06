package com.nearo.app.util;

/**
 * Typed error codes for expected failures across transport, messaging, and crypto layers.
 * UI maps these codes to user-facing copy instead of catching raw exceptions.
 */
public enum ErrorCode {
    BLE_UNSUPPORTED,
    PERMISSION_DENIED,
    CONNECT_TIMEOUT,
    HANDSHAKE_FAILED,
    FRAME_INVALID,
    PEER_BLOCKED,
    RATE_LIMITED
}
