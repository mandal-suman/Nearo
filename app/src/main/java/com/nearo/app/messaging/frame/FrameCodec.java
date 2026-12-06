package com.nearo.app.messaging.frame;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import java.util.Arrays;

/**
 * Encodes and decodes v1 application frames with strict length and version checks.
 * Wire layout (big-endian): [version (1B), type (1B), length (2B u16), payload (length B)].
 */
public final class FrameCodec {

    private FrameCodec() {
    }

    @NonNull
    public static Outcome<byte[]> encode(@NonNull Frame frame) {
        if (frame.getVersion() != ProtocolConstants.PROTOCOL_VERSION) {
            return Outcome.failure(ErrorCode.UNSUPPORTED_VERSION, "unsupported_version");
        }
        int payloadLen = frame.getPayloadLength();
        if (payloadLen > ProtocolConstants.MAX_PAYLOAD_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "payload_too_large");
        }
        byte[] out = new byte[ProtocolConstants.FRAME_HEADER_BYTES + payloadLen];
        out[0] = frame.getVersion();
        out[1] = frame.getType().getCode();
        out[2] = (byte) ((payloadLen >>> 8) & 0xFF);
        out[3] = (byte) (payloadLen & 0xFF);
        byte[] payload = frame.getPayload();
        System.arraycopy(payload, 0, out, ProtocolConstants.FRAME_HEADER_BYTES, payloadLen);
        return Outcome.success(out);
    }

    @NonNull
    public static Outcome<Frame> decode(@Nullable byte[] raw) {
        if (raw == null || raw.length < ProtocolConstants.FRAME_HEADER_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "truncated_header");
        }
        if (raw.length > ProtocolConstants.MAX_FRAME_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "frame_too_large");
        }
        byte version = raw[0];
        if (version != ProtocolConstants.PROTOCOL_VERSION) {
            return Outcome.failure(ErrorCode.UNSUPPORTED_VERSION, "unknown_version");
        }
        int typeCode = raw[1] & 0xFF;
        FrameType type = FrameType.fromCode(typeCode);
        if (type == null) {
            return Outcome.failure(ErrorCode.UNKNOWN_FRAME_TYPE, "unknown_type");
        }
        int declaredLen = ((raw[2] & 0xFF) << 8) | (raw[3] & 0xFF);
        if (declaredLen > ProtocolConstants.MAX_PAYLOAD_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "declared_length_too_large");
        }
        int actualPayloadLen = raw.length - ProtocolConstants.FRAME_HEADER_BYTES;
        if (declaredLen != actualPayloadLen) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "length_mismatch");
        }
        byte[] payload = Arrays.copyOfRange(raw, ProtocolConstants.FRAME_HEADER_BYTES, raw.length);
        return Outcome.success(new Frame(version, type, payload));
    }
}
