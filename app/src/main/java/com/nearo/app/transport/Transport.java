package com.nearo.app.transport;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Transport abstraction separating messaging/session logic from the underlying radio stack
 * (BLE in v1, or alternative transports in future versions).
 */
public interface Transport {

    interface Listener {
        void onSighting(@NonNull PeerSighting sighting);

        void onLinkEvent(@NonNull LinkEvent event);

        void onFrame(@NonNull LinkId link, @NonNull byte[] frame);

        void onStateChanged(@NonNull TransportState state);
    }

    void setListener(@Nullable Listener listener);

    void startDiscovery(@NonNull DiscoveryConfig config);

    void stopDiscovery();

    void connect(@NonNull PeerHandle peer, @NonNull Callback<LinkId> cb);

    void send(@NonNull LinkId link, @NonNull byte[] frame, @NonNull Callback<Void> cb);

    void disconnect(@NonNull LinkId link);
}
