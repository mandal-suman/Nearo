package com.nearo.app.transport.lan;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Strict 4-byte big-endian length-prefixed framing for Stage A local TCP links (ADR-0011).
 *
 * <p>Validates frame size against {@link ProtocolConstants#MAX_FRAME_BYTES} BEFORE allocating
 * receive buffers so hostile LAN peers cannot trigger unbounded memory allocation.
 */
public final class LanFrameCodec {

    public static final int LENGTH_PREFIX_BYTES = 4;
    public static final int MAX_LAN_FRAME_BYTES = ProtocolConstants.MAX_FRAME_BYTES;

    private LanFrameCodec() {
    }

    @NonNull
    public static Outcome<byte[]> encode(@Nullable byte[] frame) {
        if (frame == null || frame.length == 0 || frame.length > MAX_LAN_FRAME_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "lan_invalid_frame_length");
        }
        ByteBuffer buf = ByteBuffer.allocate(LENGTH_PREFIX_BYTES + frame.length)
                .order(ByteOrder.BIG_ENDIAN);
        buf.putInt(frame.length);
        buf.put(frame);
        return Outcome.success(buf.array());
    }

    public static void writeFrame(@NonNull OutputStream out, @NonNull byte[] frame)
            throws IOException {
        Outcome<byte[]> encoded = encode(frame);
        if (encoded.isFailure()) {
            throw new IOException(encoded.getMessage());
        }
        out.write(encoded.requireValue());
        out.flush();
    }

    /**
     * Reads one bounded length-prefixed frame from {@code in}. Returns {@code null} on clean EOF
     * before a frame header begins.
     */
    @Nullable
    public static Outcome<byte[]> readFrame(@NonNull InputStream in) throws IOException {
        byte[] lenBuf = new byte[LENGTH_PREFIX_BYTES];
        int first = in.read();
        if (first == -1) {
            return null;
        }
        lenBuf[0] = (byte) first;
        DataInputStream din = new DataInputStream(in);
        try {
            din.readFully(lenBuf, 1, LENGTH_PREFIX_BYTES - 1);
        } catch (EOFException e) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "lan_truncated_length_prefix");
        }
        int frameLen = ByteBuffer.wrap(lenBuf).order(ByteOrder.BIG_ENDIAN).getInt();
        if (frameLen <= 0 || frameLen > MAX_LAN_FRAME_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "lan_frame_length_out_of_bounds");
        }
        byte[] payload = new byte[frameLen];
        try {
            din.readFully(payload);
        } catch (EOFException e) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "lan_truncated_frame_body");
        }
        return Outcome.success(payload);
    }
}
