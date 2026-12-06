package com.nearo.app.messaging.frame;

import androidx.annotation.NonNull;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits encoded frames (or raw handshake bytes) into BLE GATT fragments sized from the
 * negotiated ATT MTU.
 *
 * <p>Fragment format: {@code [frameId (1B), fragIndex (1B), fragTotal (1B), data (up to MTU-3-3)]}.
 */
public final class Fragmenter {

    private Fragmenter() {
    }

    public static int maxDataBytesPerFragment(int negotiatedMtu) {
        return negotiatedMtu - ProtocolConstants.ATT_HEADER_BYTES - ProtocolConstants.FRAG_HEADER_BYTES;
    }

    @NonNull
    public static Outcome<List<byte[]>> fragment(
            int frameId,
            @NonNull byte[] frameBytes,
            int negotiatedMtu) {
        if (frameBytes.length == 0 || frameBytes.length > ProtocolConstants.MAX_FRAME_BYTES) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "frame_length_out_of_bounds");
        }
        int maxData = maxDataBytesPerFragment(negotiatedMtu);
        if (maxData < 1) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "mtu_too_small");
        }
        int fragTotal = (frameBytes.length + maxData - 1) / maxData;
        if (fragTotal > ProtocolConstants.MAX_FRAGMENTS) {
            return Outcome.failure(ErrorCode.FRAME_INVALID, "too_many_fragments");
        }

        List<byte[]> fragments = new ArrayList<>(fragTotal);
        byte frameIdByte = (byte) (frameId & 0xFF);
        byte fragTotalByte = (byte) (fragTotal & 0xFF);

        for (int index = 0; index < fragTotal; index++) {
            int offset = index * maxData;
            int chunkLen = Math.min(maxData, frameBytes.length - offset);
            byte[] frag = new byte[ProtocolConstants.FRAG_HEADER_BYTES + chunkLen];
            frag[0] = frameIdByte;
            frag[1] = (byte) (index & 0xFF);
            frag[2] = fragTotalByte;
            System.arraycopy(frameBytes, offset, frag, ProtocolConstants.FRAG_HEADER_BYTES, chunkLen);
            fragments.add(frag);
        }
        return Outcome.success(fragments);
    }
}
