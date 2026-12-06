package com.nearo.app.spike;

import androidx.annotation.NonNull;

import java.util.Collections;
import java.util.List;

/**
 * Immutable UI snapshot exposed by {@link SpikeBleService} via LiveData.
 */
public final class SpikeState {

    public static final class DiscoveredPeer {
        @NonNull public final String address;
        @NonNull public final String ephemeralHex;
        public final int rssi;
        public final long firstSeenElapsedMs;

        public DiscoveredPeer(
                @NonNull String address,
                @NonNull String ephemeralHex,
                int rssi,
                long firstSeenElapsedMs) {
            this.address = address;
            this.ephemeralHex = ephemeralHex;
            this.rssi = rssi;
            this.firstSeenElapsedMs = firstSeenElapsedMs;
        }

        @NonNull
        @Override
        public String toString() {
            return "ephem=" + ephemeralHex + " (" + rssi + " dBm, " + firstSeenElapsedMs + " ms)";
        }
    }

    public final boolean bluetoothSupported;
    public final boolean bluetoothEnabled;
    public final boolean multiAdvertiseSupported;
    public final boolean advertising;
    public final boolean scanning;
    @NonNull public final String linkState;
    public final int clientMtu;
    public final int serverMtu;
    public final int error133Count;
    @NonNull public final String cycleSummary;
    @NonNull public final List<DiscoveredPeer> peers;
    @NonNull public final String logText;

    public SpikeState(
            boolean bluetoothSupported,
            boolean bluetoothEnabled,
            boolean multiAdvertiseSupported,
            boolean advertising,
            boolean scanning,
            @NonNull String linkState,
            int clientMtu,
            int serverMtu,
            int error133Count,
            @NonNull String cycleSummary,
            @NonNull List<DiscoveredPeer> peers,
            @NonNull String logText) {
        this.bluetoothSupported = bluetoothSupported;
        this.bluetoothEnabled = bluetoothEnabled;
        this.multiAdvertiseSupported = multiAdvertiseSupported;
        this.advertising = advertising;
        this.scanning = scanning;
        this.linkState = linkState;
        this.clientMtu = clientMtu;
        this.serverMtu = serverMtu;
        this.error133Count = error133Count;
        this.cycleSummary = cycleSummary;
        this.peers = Collections.unmodifiableList(peers);
        this.logText = logText;
    }

    @NonNull
    public static SpikeState initial() {
        return new SpikeState(
                false,
                false,
                false,
                false,
                false,
                "IDLE",
                SpikeProtocol.DEFAULT_ATT_MTU,
                SpikeProtocol.DEFAULT_ATT_MTU,
                0,
                "Idle",
                Collections.emptyList(),
                "");
    }
}
