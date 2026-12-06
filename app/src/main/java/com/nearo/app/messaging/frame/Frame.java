package com.nearo.app.messaging.frame;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable application-layer frame before BLE fragmentation.
 */
public final class Frame {

    private final byte version;
    @NonNull
    private final FrameType type;
    @NonNull
    private final byte[] payload;

    public Frame(byte version, @NonNull FrameType type, @NonNull byte[] payload) {
        this.version = version;
        this.type = Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(payload, "payload must not be null");
        if (payload.length > ProtocolConstants.MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Payload exceeds max length: " + payload.length);
        }
        this.payload = Arrays.copyOf(payload, payload.length);
    }

    public static @NonNull Frame v1(@NonNull FrameType type, @NonNull byte[] payload) {
        return new Frame(ProtocolConstants.PROTOCOL_VERSION, type, payload);
    }

    public byte getVersion() {
        return version;
    }

    @NonNull
    public FrameType getType() {
        return type;
    }

    @NonNull
    public byte[] getPayload() {
        return Arrays.copyOf(payload, payload.length);
    }

    public int getPayloadLength() {
        return payload.length;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Frame)) return false;
        Frame frame = (Frame) o;
        return version == frame.version
                && type == frame.type
                && Arrays.equals(payload, frame.payload);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(version, type);
        result = 31 * result + Arrays.hashCode(payload);
        return result;
    }
}
