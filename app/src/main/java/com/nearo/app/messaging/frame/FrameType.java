package com.nearo.app.messaging.frame;

import androidx.annotation.Nullable;

/**
 * Application frame type codes defined in {@code docs/protocol.md} section 4.1.
 */
public enum FrameType {
    HANDSHAKE(0x01),
    CONN_REQUEST(0x02),
    CONN_ACCEPT(0x03),
    CONN_REJECT(0x04),
    PROFILE(0x05),
    MESSAGE(0x06),
    ACK(0x07),
    PING(0x08),
    DISCONNECT(0x09),
    CAPABILITIES(0x0A);

    private final byte code;

    FrameType(int code) {
        this.code = (byte) code;
    }

    public byte getCode() {
        return code;
    }

    @Nullable
    public static FrameType fromCode(int unsignedCode) {
        for (FrameType type : values()) {
            if ((type.code & 0xFF) == unsignedCode) {
                return type;
            }
        }
        return null;
    }
}
