package com.nearo.app.spike;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits application payloads into BLE GATT fragments sized from the negotiated ATT MTU.
 * Fragment format: [frameId (1B), fragIndex (1B), fragTotal (1B), data (up to MTU-3-3)].
 */
public final class SpikeFragmenter {

    private SpikeFragmenter() {
    }

    public static int maxDataBytesPerFragment(int negotiatedMtu) {
        int usable = negotiatedMtu - SpikeProtocol.ATT_HEADER_BYTES - SpikeProtocol.FRAG_HEADER_BYTES;
        if (usable < 1) {
            throw new IllegalArgumentException("MTU too small for fragment header: " + negotiatedMtu);
        }
        return usable;
    }

    @NonNull
    public static List<byte[]> fragment(int frameId, @NonNull byte[] payload, int negotiatedMtu) {
        if (payload.length == 0 || payload.length > SpikeProtocol.MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("Payload length out of bounds: " + payload.length);
        }
        int maxData = maxDataBytesPerFragment(negotiatedMtu);
        int fragTotal = (payload.length + maxData - 1) / maxData;
        if (fragTotal > SpikeProtocol.MAX_FRAGMENTS) {
            throw new IllegalArgumentException(
                    "Payload requires " + fragTotal + " fragments (max " + SpikeProtocol.MAX_FRAGMENTS + ")");
        }

        List<byte[]> fragments = new ArrayList<>(fragTotal);
        byte frameIdByte = (byte) (frameId & 0xFF);
        byte fragTotalByte = (byte) (fragTotal & 0xFF);

        for (int index = 0; index < fragTotal; index++) {
            int offset = index * maxData;
            int chunkLen = Math.min(maxData, payload.length - offset);
            byte[] frag = new byte[SpikeProtocol.FRAG_HEADER_BYTES + chunkLen];
            frag[0] = frameIdByte;
            frag[1] = (byte) (index & 0xFF);
            frag[2] = fragTotalByte;
            System.arraycopy(payload, offset, frag, SpikeProtocol.FRAG_HEADER_BYTES, chunkLen);
            fragments.add(frag);
        }
        return fragments;
    }
}
