package com.nearo.app.transport.lan;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.transport.Callback;
import com.nearo.app.transport.DiscoveryConfig;
import com.nearo.app.transport.LinkEvent;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.transport.Transport;
import com.nearo.app.transport.TransportState;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Connected-edition-only local TCP {@link Transport} adapter (ADR-0011 Stage A).
 *
 * <p>Isolated strictly under {@code app/src/connected/}; never compiled into {@code bleOnly}.
 * Carries length-prefixed Nearo protocol frames without duplicating Noise {@code XX}, capability
 * negotiation, consent, replay protection, chat, or outbox logic. Never logs peer IP addresses
 * or frame contents.
 */
public final class LanTransport implements Transport {

    private static final String TAG = "LanTransport";
    public static final int MAX_CONCURRENT_LINKS = 3;
    public static final int CONNECT_TIMEOUT_MS = (int) ProtocolConstants.CONNECT_TIMEOUT_MS;
    public static final int IDLE_READ_TIMEOUT_MS = (int) ProtocolConstants.IDLE_TIMEOUT_MS;
    public static final int TRANSPORT_ID_LAN_TCP = 0x02;

    private static final class Endpoint {
        final InetAddress address;
        final int port;
        final byte[] ephemeralId;

        Endpoint(InetAddress address, int port, byte[] ephemeralId) {
            this.address = address;
            this.port = port;
            this.ephemeralId = ephemeralId.clone();
        }
    }

    private static final class ActiveLink {
        final LinkId linkId;
        final PeerHandle peerHandle;
        final Socket socket;
        final OutputStream out;
        final boolean localInitiated;
        final AtomicBoolean closed = new AtomicBoolean(false);

        ActiveLink(
                LinkId linkId,
                PeerHandle peerHandle,
                Socket socket,
                OutputStream out,
                boolean localInitiated) {
            this.linkId = linkId;
            this.peerHandle = peerHandle;
            this.socket = socket;
            this.out = out;
            this.localInitiated = localInitiated;
        }
    }

    private final Clock clock;
    private final ExecutorService ioPool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "nearo-lan-io");
        t.setDaemon(true);
        return t;
    });

    private final Map<String, Endpoint> discoveredPeers = new ConcurrentHashMap<>();
    private final Map<String, ActiveLink> activeLinks = new ConcurrentHashMap<>();
    private final AtomicBoolean accepting = new AtomicBoolean(false);
    private final AtomicBoolean shutdown = new AtomicBoolean(false);

    @Nullable private volatile Listener listener;
    @Nullable private volatile ServerSocket serverSocket;

    public LanTransport(@NonNull Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
    }

    /**
     * Starts listening for inbound local TCP connections on an ephemeral port (or {@code bindAddress}
     * / {@code port} in tests).
     */
    @NonNull
    public Outcome<Integer> startServer(@Nullable InetAddress bindAddress, int port) {
        if (shutdown.get()) {
            return Outcome.failure(ErrorCode.LINK_CLOSED, "lan_transport_shutdown");
        }
        if (accepting.get()) {
            ServerSocket existing = serverSocket;
            return existing != null
                    ? Outcome.success(existing.getLocalPort())
                    : Outcome.failure(ErrorCode.STORAGE_ERROR, "lan_server_unavailable");
        }
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(bindAddress != null
                    ? new InetSocketAddress(bindAddress, port)
                    : new InetSocketAddress(port));
            this.serverSocket = ss;
            this.accepting.set(true);
            int boundPort = ss.getLocalPort();
            ioPool.execute(() -> acceptLoop(ss));
            emitState(TransportState.ready());
            return Outcome.success(boundPort);
        } catch (IOException | SecurityException e) {
            NLog.w(TAG, "LAN server bind failed: " + e.getClass().getSimpleName());
            emitState(TransportState.error(ErrorCode.CONNECT_TIMEOUT));
            return Outcome.failure(ErrorCode.CONNECT_TIMEOUT, "lan_server_bind_failed");
        }
    }

    @Override
    public void startDiscovery(@NonNull DiscoveryConfig config) {
        Objects.requireNonNull(config);
        if (!accepting.get()) {
            startServer(null, 0);
        }
        emitState(TransportState.ready());
    }

    @Override
    public void stopDiscovery() {
        accepting.set(false);
        ServerSocket ss = serverSocket;
        serverSocket = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException ignored) {
            }
        }
        discoveredPeers.clear();
        emitState(TransportState.off());
    }

    /**
     * Registers an untrusted LAN discovery hint (from mDNS / API 37 system picker).
     * Never treated as peer authentication or permanent identity.
     */
    public void registerDiscoveredPeer(
            @NonNull PeerHandle handle,
            @NonNull InetAddress address,
            int port,
            @NonNull byte[] ephemeralId) {
        Objects.requireNonNull(handle);
        Objects.requireNonNull(address);
        Objects.requireNonNull(ephemeralId);
        if (port <= 0 || port > 65535 || ephemeralId.length != ProtocolConstants.EPHEMERAL_ID_BYTES) {
            return;
        }
        discoveredPeers.put(handle.getId(), new Endpoint(address, port, ephemeralId));
        Listener l = listener;
        if (l != null) {
            // Coarse neutral RSSI sentinel (-60 dBm ≈ MEDIUM) — LAN does not expose physical distance.
            l.onSighting(new PeerSighting(
                    handle, ephemeralId.clone(), -60, clock.currentTimeMillis()));
        }
    }

    @Override
    public void connect(@NonNull PeerHandle peer, @NonNull Callback<LinkId> cb) {
        Objects.requireNonNull(peer);
        Objects.requireNonNull(cb);
        Endpoint ep = discoveredPeers.get(peer.getId());
        if (ep == null) {
            cb.onResult(Outcome.failure(ErrorCode.CONNECT_TIMEOUT, "lan_peer_unknown"));
            return;
        }
        if (activeLinks.size() >= MAX_CONCURRENT_LINKS) {
            cb.onResult(Outcome.failure(ErrorCode.RATE_LIMITED, "lan_max_links_reached"));
            return;
        }
        ioPool.execute(() -> {
            Socket socket = new Socket();
            try {
                socket.connect(new InetSocketAddress(ep.address, ep.port), CONNECT_TIMEOUT_MS);
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(IDLE_READ_TIMEOUT_MS);
                ActiveLink link = registerLink(peer, socket, true);
                if (link == null) {
                    closeQuietly(socket);
                    cb.onResult(Outcome.failure(ErrorCode.RATE_LIMITED, "lan_max_links_reached"));
                    return;
                }
                cb.onResult(Outcome.success(link.linkId));
                emitLinkEvent(new LinkEvent(
                        LinkEvent.Type.CONNECTED, link.linkId, peer, true, null));
                readLoop(link);
            } catch (IOException | SecurityException e) {
                closeQuietly(socket);
                NLog.w(TAG, "LAN connect failed: " + e.getClass().getSimpleName());
                cb.onResult(Outcome.failure(ErrorCode.CONNECT_TIMEOUT, "lan_connect_failed"));
            }
        });
    }

    @Override
    public void send(@NonNull LinkId linkId, @NonNull byte[] frame, @NonNull Callback<Void> cb) {
        Objects.requireNonNull(linkId);
        Objects.requireNonNull(frame);
        Objects.requireNonNull(cb);
        ActiveLink link = activeLinks.get(linkId.getValue());
        if (link == null || link.closed.get()) {
            cb.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "lan_link_not_open"));
            return;
        }
        byte[] copy = frame.clone();
        Outcome<byte[]> encoded = LanFrameCodec.encode(copy);
        if (encoded.isFailure()) {
            cb.onResult(Outcome.failure(encoded.getError(), encoded.getMessage()));
            return;
        }
        ioPool.execute(() -> {
            try {
                synchronized (link.out) {
                    if (link.closed.get()) {
                        cb.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "lan_link_closed"));
                        return;
                    }
                    link.out.write(encoded.requireValue());
                    link.out.flush();
                }
                cb.onResult(Outcome.success(null));
            } catch (IOException e) {
                closeLink(link, ErrorCode.LINK_CLOSED);
                cb.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "lan_send_failed"));
            }
        });
    }

    @Override
    public void disconnect(@NonNull LinkId linkId) {
        ActiveLink link = activeLinks.get(linkId.getValue());
        if (link != null) {
            closeLink(link, null);
        }
    }

    public int getActiveLinkCount() {
        return activeLinks.size();
    }

    public void closeAll() {
        shutdown.set(true);
        stopDiscovery();
        for (ActiveLink link : activeLinks.values()) {
            closeLink(link, null);
        }
        ioPool.shutdownNow();
    }

    private void acceptLoop(@NonNull ServerSocket ss) {
        while (accepting.get() && !ss.isClosed()) {
            try {
                Socket incoming = ss.accept();
                if (activeLinks.size() >= MAX_CONCURRENT_LINKS) {
                    closeQuietly(incoming);
                    continue;
                }
                incoming.setTcpNoDelay(true);
                incoming.setSoTimeout(IDLE_READ_TIMEOUT_MS);
                PeerHandle handle = new PeerHandle("lan-" + UUID.randomUUID());
                ActiveLink link = registerLink(handle, incoming, false);
                if (link == null) {
                    closeQuietly(incoming);
                    continue;
                }
                emitLinkEvent(new LinkEvent(
                        LinkEvent.Type.CONNECTED, link.linkId, handle, false, null));
                ioPool.execute(() -> readLoop(link));
            } catch (IOException | SecurityException e) {
                if (accepting.get()) {
                    NLog.w(TAG, "LAN accept failed: " + e.getClass().getSimpleName());
                }
                break;
            }
        }
    }

    @Nullable
    private synchronized ActiveLink registerLink(
            @NonNull PeerHandle peer,
            @NonNull Socket socket,
            boolean localInitiated) throws IOException {
        if (activeLinks.size() >= MAX_CONCURRENT_LINKS) {
            return null;
        }
        LinkId id = new LinkId("lan-link-" + UUID.randomUUID());
        ActiveLink link = new ActiveLink(
                id, peer, socket, socket.getOutputStream(), localInitiated);
        activeLinks.put(id.getValue(), link);
        return link;
    }

    private void readLoop(@NonNull ActiveLink link) {
        ErrorCode closeError = null;
        try (InputStream in = link.socket.getInputStream()) {
            while (!link.closed.get()) {
                Outcome<byte[]> frame = LanFrameCodec.readFrame(in);
                if (frame == null) {
                    break;
                }
                if (frame.isFailure()) {
                    closeError = frame.getError();
                    break;
                }
                Listener l = listener;
                if (l != null) {
                    l.onFrame(link.linkId, frame.requireValue());
                }
            }
        } catch (IOException e) {
            closeError = ErrorCode.LINK_CLOSED;
        } finally {
            closeLink(link, closeError);
        }
    }

    private void closeLink(@NonNull ActiveLink link, @Nullable ErrorCode error) {
        if (!link.closed.compareAndSet(false, true)) {
            return;
        }
        activeLinks.remove(link.linkId.getValue());
        closeQuietly(link.socket);
        emitLinkEvent(new LinkEvent(
                LinkEvent.Type.DISCONNECTED,
                link.linkId,
                link.peerHandle,
                link.localInitiated,
                error));
    }

    private void emitLinkEvent(@NonNull LinkEvent event) {
        Listener l = listener;
        if (l != null) {
            l.onLinkEvent(event);
        }
    }

    private void emitState(@NonNull TransportState state) {
        Listener l = listener;
        if (l != null) {
            l.onStateChanged(state);
        }
    }

    private static void closeQuietly(@Nullable Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
