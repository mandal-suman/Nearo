package com.nearo.app.messaging.frame;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;
import com.nearo.app.util.Sanitizer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/**
 * Typed payload encoders and strict decoders for every v1 frame type in {@code docs/protocol.md}.
 * All decoders bounds-check inner lengths, reject trailing bytes, and sanitize inbound text.
 */
public final class FramePayloads {

    private FramePayloads() {
    }

    public static final class ConnRequest {
        @NonNull private final byte[] requestId;

        public ConnRequest(@NonNull byte[] requestId) {
            if (requestId.length != ProtocolConstants.REQUEST_ID_BYTES) {
                throw new IllegalArgumentException("requestId must be 16 bytes");
            }
            this.requestId = Arrays.copyOf(requestId, requestId.length);
        }

        @NonNull
        public byte[] getRequestId() {
            return Arrays.copyOf(requestId, requestId.length);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ConnRequest)) return false;
            return Arrays.equals(requestId, ((ConnRequest) o).requestId);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(requestId);
        }
    }

    public static final class ConnAccept {
        @NonNull private final byte[] requestId;

        public ConnAccept(@NonNull byte[] requestId) {
            if (requestId.length != ProtocolConstants.REQUEST_ID_BYTES) {
                throw new IllegalArgumentException("requestId must be 16 bytes");
            }
            this.requestId = Arrays.copyOf(requestId, requestId.length);
        }

        @NonNull
        public byte[] getRequestId() {
            return Arrays.copyOf(requestId, requestId.length);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ConnAccept)) return false;
            return Arrays.equals(requestId, ((ConnAccept) o).requestId);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(requestId);
        }
    }

    public static final class ConnReject {
        @NonNull private final byte[] requestId;
        private final byte reason;

        public ConnReject(@NonNull byte[] requestId, byte reason) {
            if (requestId.length != ProtocolConstants.REQUEST_ID_BYTES) {
                throw new IllegalArgumentException("requestId must be 16 bytes");
            }
            this.requestId = Arrays.copyOf(requestId, requestId.length);
            this.reason = reason;
        }

        @NonNull
        public byte[] getRequestId() {
            return Arrays.copyOf(requestId, requestId.length);
        }

        public byte getReason() {
            return reason;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ConnReject)) return false;
            ConnReject that = (ConnReject) o;
            return reason == that.reason && Arrays.equals(requestId, that.requestId);
        }

        @Override
        public int hashCode() {
            int result = Objects.hash(reason);
            result = 31 * result + Arrays.hashCode(requestId);
            return result;
        }
    }

    public static final class Profile {
        @NonNull private final String displayName;
        private final int avatarId;
        @NonNull private final String bio;

        public Profile(@NonNull String displayName, int avatarId, @NonNull String bio) {
            this.displayName = Objects.requireNonNull(displayName);
            this.avatarId = avatarId;
            this.bio = Objects.requireNonNull(bio);
        }

        @NonNull
        public String getDisplayName() {
            return displayName;
        }

        public int getAvatarId() {
            return avatarId;
        }

        @NonNull
        public String getBio() {
            return bio;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Profile)) return false;
            Profile profile = (Profile) o;
            return avatarId == profile.avatarId
                    && displayName.equals(profile.displayName)
                    && bio.equals(profile.bio);
        }

        @Override
        public int hashCode() {
            return Objects.hash(displayName, avatarId, bio);
        }
    }

    public static final class Message {
        @NonNull private final byte[] messageId;
        private final long seq;
        private final long timestampMs;
        @NonNull private final String body;

        public Message(@NonNull byte[] messageId, long seq, long timestampMs, @NonNull String body) {
            if (messageId.length != ProtocolConstants.MESSAGE_ID_BYTES) {
                throw new IllegalArgumentException("messageId must be 16 bytes");
            }
            this.messageId = Arrays.copyOf(messageId, messageId.length);
            this.seq = seq;
            this.timestampMs = timestampMs;
            this.body = Objects.requireNonNull(body);
        }

        @NonNull
        public byte[] getMessageId() {
            return Arrays.copyOf(messageId, messageId.length);
        }

        public long getSeq() {
            return seq;
        }

        public long getTimestampMs() {
            return timestampMs;
        }

        @NonNull
        public String getBody() {
            return body;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Message)) return false;
            Message message = (Message) o;
            return seq == message.seq
                    && timestampMs == message.timestampMs
                    && Arrays.equals(messageId, message.messageId)
                    && body.equals(message.body);
        }

        @Override
        public int hashCode() {
            int result = Objects.hash(seq, timestampMs, body);
            result = 31 * result + Arrays.hashCode(messageId);
            return result;
        }
    }

    public static final class Ack {
        @NonNull private final byte[] messageId;
        private final byte status;

        public Ack(@NonNull byte[] messageId, byte status) {
            if (messageId.length != ProtocolConstants.MESSAGE_ID_BYTES) {
                throw new IllegalArgumentException("messageId must be 16 bytes");
            }
            this.messageId = Arrays.copyOf(messageId, messageId.length);
            this.status = status;
        }

        @NonNull
        public byte[] getMessageId() {
            return Arrays.copyOf(messageId, messageId.length);
        }

        public byte getStatus() {
            return status;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Ack)) return false;
            Ack ack = (Ack) o;
            return status == ack.status && Arrays.equals(messageId, ack.messageId);
        }

        @Override
        public int hashCode() {
            int result = Objects.hash(status);
            result = 31 * result + Arrays.hashCode(messageId);
            return result;
        }
    }

    @NonNull
    public static byte[] encodeConnRequest(@NonNull ConnRequest req) {
        return req.getRequestId();
    }

    @NonNull
    public static Outcome<ConnRequest> decodeConnRequest(@Nullable byte[] payload) {
        if (payload == null || payload.length != ProtocolConstants.REQUEST_ID_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_conn_request_length");
        }
        return Outcome.success(new ConnRequest(payload));
    }

    @NonNull
    public static byte[] encodeConnAccept(@NonNull ConnAccept accept) {
        return accept.getRequestId();
    }

    @NonNull
    public static Outcome<ConnAccept> decodeConnAccept(@Nullable byte[] payload) {
        if (payload == null || payload.length != ProtocolConstants.REQUEST_ID_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_conn_accept_length");
        }
        return Outcome.success(new ConnAccept(payload));
    }

    @NonNull
    public static byte[] encodeConnReject(@NonNull ConnReject reject) {
        byte[] out = new byte[ProtocolConstants.REQUEST_ID_BYTES + 1];
        System.arraycopy(reject.getRequestId(), 0, out, 0, ProtocolConstants.REQUEST_ID_BYTES);
        out[ProtocolConstants.REQUEST_ID_BYTES] = reject.getReason();
        return out;
    }

    @NonNull
    public static Outcome<ConnReject> decodeConnReject(@Nullable byte[] payload) {
        if (payload == null || payload.length != ProtocolConstants.REQUEST_ID_BYTES + 1) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_conn_reject_length");
        }
        byte[] reqId = Arrays.copyOfRange(payload, 0, ProtocolConstants.REQUEST_ID_BYTES);
        byte reason = payload[ProtocolConstants.REQUEST_ID_BYTES];
        return Outcome.success(new ConnReject(reqId, reason));
    }

    @NonNull
    public static Outcome<byte[]> encodeProfile(@NonNull Profile profile) {
        String name = Sanitizer.sanitizeDisplayName(profile.getDisplayName());
        if (name.isEmpty()) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "empty_display_name");
        }
        String bio = Sanitizer.sanitizeBio(profile.getBio());
        int avatarId = profile.getAvatarId();
        if (avatarId < 0 || avatarId > 0xFFFF) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "invalid_avatar_id");
        }
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        byte[] bioBytes = bio.getBytes(StandardCharsets.UTF_8);
        if (nameBytes.length > 0xFF) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "display_name_bytes_overflow");
        }
        int total = 1 + nameBytes.length + 2 + 2 + bioBytes.length;
        if (total > ProtocolConstants.MAX_PAYLOAD_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "profile_payload_too_large");
        }
        ByteBuffer buf = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN);
        buf.put((byte) (nameBytes.length & 0xFF));
        buf.put(nameBytes);
        buf.putShort((short) (avatarId & 0xFFFF));
        buf.putShort((short) (bioBytes.length & 0xFFFF));
        buf.put(bioBytes);
        return Outcome.success(buf.array());
    }

    @NonNull
    public static Outcome<Profile> decodeProfile(@Nullable byte[] payload) {
        if (payload == null || payload.length < 5) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "profile_truncated");
        }
        ByteBuffer buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
        int nameLen = buf.get() & 0xFF;
        if (nameLen == 0 || buf.remaining() < nameLen + 4) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "profile_name_bounds");
        }
        byte[] nameBytes = new byte[nameLen];
        buf.get(nameBytes);
        int avatarId = buf.getShort() & 0xFFFF;
        int bioLen = buf.getShort() & 0xFFFF;
        if (buf.remaining() != bioLen) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "profile_bio_bounds");
        }
        byte[] bioBytes = new byte[bioLen];
        buf.get(bioBytes);

        String name = Sanitizer.sanitizeDisplayName(new String(nameBytes, StandardCharsets.UTF_8));
        if (name.isEmpty()) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "profile_empty_name");
        }
        String bio = Sanitizer.sanitizeBio(new String(bioBytes, StandardCharsets.UTF_8));
        return Outcome.success(new Profile(name, avatarId, bio));
    }

    @NonNull
    public static Outcome<byte[]> encodeMessage(@NonNull Message msg) {
        if (msg.getSeq() < 1 || msg.getSeq() > 0xFFFFFFFFL) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "invalid_seq");
        }
        String body = Sanitizer.sanitizeMessage(msg.getBody());
        if (body.isEmpty()) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "empty_message_body");
        }
        byte[] bodyBytes = body.getBytes(StandardCharsets.UTF_8);
        int headerBytes = ProtocolConstants.MESSAGE_ID_BYTES + 4 + 8 + 2;
        if (headerBytes + bodyBytes.length > ProtocolConstants.MAX_PAYLOAD_BYTES) {
            return Outcome.failure(ErrorCode.INVALID_INPUT, "message_bytes_too_large");
        }
        ByteBuffer buf = ByteBuffer.allocate(headerBytes + bodyBytes.length)
                .order(ByteOrder.BIG_ENDIAN);
        buf.put(msg.getMessageId());
        buf.putInt((int) msg.getSeq());
        buf.putLong(msg.getTimestampMs());
        buf.putShort((short) (bodyBytes.length & 0xFFFF));
        buf.put(bodyBytes);
        return Outcome.success(buf.array());
    }

    @NonNull
    public static Outcome<Message> decodeMessage(@Nullable byte[] payload) {
        int minBytes = ProtocolConstants.MESSAGE_ID_BYTES + 4 + 8 + 2;
        if (payload == null || payload.length < minBytes) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "message_truncated");
        }
        ByteBuffer buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
        byte[] messageId = new byte[ProtocolConstants.MESSAGE_ID_BYTES];
        buf.get(messageId);
        long seq = buf.getInt() & 0xFFFFFFFFL;
        if (seq < 1) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "message_seq_zero");
        }
        long timestampMs = buf.getLong();
        int bodyLen = buf.getShort() & 0xFFFF;
        if (bodyLen == 0 || buf.remaining() != bodyLen) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "message_body_bounds");
        }
        byte[] bodyBytes = new byte[bodyLen];
        buf.get(bodyBytes);

        String body = Sanitizer.sanitizeMessage(new String(bodyBytes, StandardCharsets.UTF_8));
        if (body.isEmpty()) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "message_empty_after_sanitize");
        }
        return Outcome.success(new Message(messageId, seq, timestampMs, body));
    }

    @NonNull
    public static byte[] encodeAck(@NonNull Ack ack) {
        byte[] out = new byte[ProtocolConstants.MESSAGE_ID_BYTES + 1];
        System.arraycopy(ack.getMessageId(), 0, out, 0, ProtocolConstants.MESSAGE_ID_BYTES);
        out[ProtocolConstants.MESSAGE_ID_BYTES] = ack.getStatus();
        return out;
    }

    @NonNull
    public static Outcome<Ack> decodeAck(@Nullable byte[] payload) {
        if (payload == null || payload.length != ProtocolConstants.MESSAGE_ID_BYTES + 1) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "invalid_ack_length");
        }
        byte[] messageId = Arrays.copyOfRange(payload, 0, ProtocolConstants.MESSAGE_ID_BYTES);
        byte status = payload[ProtocolConstants.MESSAGE_ID_BYTES];
        return Outcome.success(new Ack(messageId, status));
    }

    @NonNull
    public static Outcome<Void> validateEmptyPayload(@Nullable byte[] payload) {
        if (payload != null && payload.length == 0) {
            return Outcome.success(null);
        }
        return Outcome.failure(ErrorCode.FRAME_INVALID, "expected_empty_payload");
    }
}
