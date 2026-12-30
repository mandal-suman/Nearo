package com.nearo.app.transport;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.transport.lan.LanDiscoveryHelper;
import com.nearo.app.transport.lan.LanTransport;
import com.nearo.app.util.Clock;
import com.nearo.app.util.Outcome;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@code connected} edition transport hook multiplexing {@link LanTransport} alongside the shared
 * BLE transport (ADR-0011 Stage A).
 *
 * <p>Routes {@code lan-*} handles and {@code lan-link-*} links to {@link LanTransport} and all
 * other handles/links to BLE so {@code ConnectionSessionManager}, Noise {@code XX}, consent,
 * {@code ChatManager}, and {@code OutboxManager} remain shared with zero duplicate conversations.
 */
public final class EditionTransportHooks {

    private static final String LAN_PEER_PREFIX = "lan-";
    private static final String LAN_LINK_PREFIX = "lan-link-";

    private final LanTransport lanTransport;
    private final LanDiscoveryHelper lanDiscovery;
    private final AtomicBoolean lanActive = new AtomicBoolean(false);
    @Nullable private volatile ListenerWrapper activeWrapper;

    public EditionTransportHooks(
            @NonNull Context context,
            @NonNull Clock clock,
            @NonNull Executor ioExecutor) {
        this.lanTransport = new LanTransport(Objects.requireNonNull(clock));
        this.lanDiscovery = new LanDiscoveryHelper(
                context.getApplicationContext(), lanTransport, Objects.requireNonNull(ioExecutor));
    }

    public boolean isLanSupported() {
        return lanDiscovery.isAvailable();
    }

    public boolean isLanActive() {
        return lanActive.get();
    }

    @NonNull
    public Transport wrapTransport(@NonNull Transport bleTransport) {
        Objects.requireNonNull(bleTransport);
        return new Transport() {
            @Override
            public void setListener(@Nullable Listener listener) {
                ListenerWrapper wrapper = listener != null ? new ListenerWrapper(listener) : null;
                activeWrapper = wrapper;
                bleTransport.setListener(wrapper);
                lanTransport.setListener(wrapper);
            }

            @Override
            public void startDiscovery(@NonNull DiscoveryConfig config) {
                bleTransport.startDiscovery(config);
            }

            @Override
            public void stopDiscovery() {
                bleTransport.stopDiscovery();
            }

            @Override
            public void connect(@NonNull PeerHandle peer, @NonNull Callback<LinkId> cb) {
                if (peer.getId().startsWith(LAN_PEER_PREFIX)) {
                    lanTransport.connect(peer, cb);
                } else {
                    bleTransport.connect(peer, cb);
                }
            }

            @Override
            public void send(@NonNull LinkId link, @NonNull byte[] frame, @NonNull Callback<Void> cb) {
                if (isLanLink(link)) {
                    lanTransport.send(link, frame, cb);
                } else {
                    bleTransport.send(link, frame, cb);
                }
            }

            @Override
            public void disconnect(@NonNull LinkId link) {
                if (isLanLink(link)) {
                    lanTransport.disconnect(link);
                } else {
                    bleTransport.disconnect(link);
                }
            }
        };
    }

    public void setLanEnabled(boolean enabled, @NonNull byte[] ephemeralId) {
        if (!enabled) {
            lanActive.set(false);
            lanDiscovery.stopAdvertising();
            lanDiscovery.stopDiscovery();
            lanTransport.stopDiscovery();
            return;
        }
        Outcome<Integer> bound = lanTransport.startServer(null, 0);
        if (bound.isSuccess()) {
            lanActive.set(true);
            lanDiscovery.advertise(bound.requireValue(), ephemeralId);
            lanDiscovery.startDiscovery();
        }
    }

    public boolean isLanLink(@NonNull LinkId linkId) {
        return linkId.getValue().startsWith(LAN_LINK_PREFIX);
    }

    public void shutdown() {
        lanActive.set(false);
        lanDiscovery.stopAdvertising();
        lanDiscovery.stopDiscovery();
        lanTransport.closeAll();
        activeWrapper = null;
    }

    private static final class ListenerWrapper implements Transport.Listener {
        private final Transport.Listener delegate;

        ListenerWrapper(@NonNull Transport.Listener delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onSighting(@NonNull PeerSighting sighting) {
            delegate.onSighting(sighting);
        }

        @Override
        public void onLinkEvent(@NonNull LinkEvent event) {
            delegate.onLinkEvent(event);
        }

        @Override
        public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
            delegate.onFrame(link, frame);
        }

        @Override
        public void onStateChanged(@NonNull TransportState state) {
            delegate.onStateChanged(state);
        }
    }
}
