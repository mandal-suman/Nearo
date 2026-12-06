package com.nearo.app.transport.fake;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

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
import com.nearo.app.util.Outcome;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

/**
 * In-memory deterministic {@link Transport} implementation for messaging, handshake, and outbox
 * tests without Bluetooth hardware.
 *
 * <p>Supports simulated frame loss, duplication, reordering, delayed delivery, connection failures,
 * and mid-handshake / mid-transfer disconnects.
 */
public final class FakeTransport implements Transport {

    public static final class FaultConfig {
        public final double dropProbability;
        public final double duplicateProbability;
        public final double reorderProbability;
        public final int disconnectAfterSentFrames;
        @Nullable public final ErrorCode connectFailure;

        public FaultConfig(
                double dropProbability,
                double duplicateProbability,
                double reorderProbability,
                int disconnectAfterSentFrames,
                @Nullable ErrorCode connectFailure) {
            this.dropProbability = dropProbability;
            this.duplicateProbability = duplicateProbability;
            this.reorderProbability = reorderProbability;
            this.disconnectAfterSentFrames = disconnectAfterSentFrames;
            this.connectFailure = connectFailure;
        }

        @NonNull
        public static FaultConfig reliable() {
            return new FaultConfig(0.0, 0.0, 0.0, 0, null);
        }
    }

    public static final class Network {
        private final Clock clock;
        private final Random random;
        private final Map<String, FakeTransport> nodes = new HashMap<>();
        private final Deque<Runnable> pendingDeliveries = new ArrayDeque<>();
        private boolean autoDeliver = true;
        private int nextLinkSeq = 1;

        public Network(@NonNull Clock clock, long seed) {
            this.clock = Objects.requireNonNull(clock, "clock must not be null");
            this.random = new Random(seed);
        }

        @NonNull
        public FakeTransport createEndpoint(@NonNull String nodeId) {
            FakeTransport endpoint = new FakeTransport(this, nodeId);
            nodes.put(nodeId, endpoint);
            return endpoint;
        }

        public void setAutoDeliver(boolean autoDeliver) {
            this.autoDeliver = autoDeliver;
        }

        /**
         * Flushes all queued frame deliveries (useful when {@code autoDeliver == false} or when
         * reorder faults defer a frame).
         */
        public void flush() {
            while (!pendingDeliveries.isEmpty()) {
                Runnable task = pendingDeliveries.pollFirst();
                if (task != null) {
                    task.run();
                }
            }
        }

        public int pendingCount() {
            return pendingDeliveries.size();
        }

        private void enqueue(@NonNull Runnable task) {
            pendingDeliveries.addLast(task);
            if (autoDeliver) {
                flush();
            }
        }
    }

    private static final class ActiveLink {
        final LinkId localLinkId;
        final LinkId remoteLinkId;
        final FakeTransport remoteNode;
        final PeerHandle remotePeerHandle;
        final boolean localInitiated;

        ActiveLink(
                LinkId localLinkId,
                LinkId remoteLinkId,
                FakeTransport remoteNode,
                PeerHandle remotePeerHandle,
                boolean localInitiated) {
            this.localLinkId = localLinkId;
            this.remoteLinkId = remoteLinkId;
            this.remoteNode = remoteNode;
            this.remotePeerHandle = remotePeerHandle;
            this.localInitiated = localInitiated;
        }
    }

    private final Network network;
    private final String nodeId;
    private final Map<LinkId, ActiveLink> links = new HashMap<>();

    @Nullable private Listener listener;
    @Nullable private DiscoveryConfig discoveryConfig;
    @NonNull private TransportState state = TransportState.off();
    @NonNull private FaultConfig faultConfig = FaultConfig.reliable();
    private int sentFramesOnNode = 0;

    private FakeTransport(@NonNull Network network, @NonNull String nodeId) {
        this.network = network;
        this.nodeId = nodeId;
    }

    @NonNull
    public String getNodeId() {
        return nodeId;
    }

    public void setFaultConfig(@NonNull FaultConfig faultConfig) {
        this.faultConfig = Objects.requireNonNull(faultConfig);
    }

    @NonNull
    public TransportState getState() {
        return state;
    }

    @Override
    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
    }

    @Override
    public void startDiscovery(@NonNull DiscoveryConfig config) {
        this.discoveryConfig = Objects.requireNonNull(config);
        setState(TransportState.ready());
        emitMutualSightings();
    }

    @Override
    public void stopDiscovery() {
        this.discoveryConfig = null;
        setState(TransportState.off());
    }

    /**
     * Triggers sightings between this node and any other currently discovering node in the network.
     */
    public void emitMutualSightings() {
        if (discoveryConfig == null) {
            return;
        }
        long now = network.clock.currentTimeMillis();
        for (FakeTransport other : network.nodes.values()) {
            if (other == this || other.discoveryConfig == null) {
                continue;
            }
            if (discoveryConfig.isScanEnabled() && other.discoveryConfig.isAdvertiseEnabled()) {
                deliverSighting(new PeerSighting(
                        new PeerHandle(other.nodeId),
                        other.discoveryConfig.getEphemeralId(),
                        -55,
                        now));
            }
            if (other.discoveryConfig.isScanEnabled() && discoveryConfig.isAdvertiseEnabled()) {
                other.deliverSighting(new PeerSighting(
                        new PeerHandle(nodeId),
                        discoveryConfig.getEphemeralId(),
                        -55,
                        now));
            }
        }
    }

    private void deliverSighting(@NonNull PeerSighting sighting) {
        if (listener != null) {
            listener.onSighting(sighting);
        }
    }

    @Override
    public void connect(@NonNull PeerHandle peer, @NonNull Callback<LinkId> cb) {
        Objects.requireNonNull(peer);
        Objects.requireNonNull(cb);

        if (faultConfig.connectFailure != null) {
            ErrorCode err = faultConfig.connectFailure;
            LinkId failedId = new LinkId("failed-" + network.nextLinkSeq++);
            cb.onResult(Outcome.failure(err, "simulated_connect_failure"));
            if (listener != null) {
                listener.onLinkEvent(new LinkEvent(
                        LinkEvent.Type.FAILED, failedId, peer, true, err));
            }
            return;
        }

        FakeTransport remote = network.nodes.get(peer.getId());
        if (remote == null) {
            cb.onResult(Outcome.failure(ErrorCode.CONNECT_TIMEOUT, "peer_not_found"));
            return;
        }

        int seq = network.nextLinkSeq++;
        LinkId localId = new LinkId(nodeId + "-to-" + remote.nodeId + "-" + seq);
        LinkId remoteId = new LinkId(remote.nodeId + "-from-" + nodeId + "-" + seq);

        ActiveLink localLink = new ActiveLink(localId, remoteId, remote, peer, true);
        ActiveLink remoteLink = new ActiveLink(
                remoteId, localId, this, new PeerHandle(nodeId), false);

        links.put(localId, localLink);
        remote.links.put(remoteId, remoteLink);

        // Emit remote CONNECTED first (mirrors GATT server enabling CCCD before central receives ack).
        if (remote.listener != null) {
            remote.listener.onLinkEvent(new LinkEvent(
                    LinkEvent.Type.CONNECTED, remoteId, new PeerHandle(nodeId), false, null));
        }
        if (listener != null) {
            listener.onLinkEvent(new LinkEvent(
                    LinkEvent.Type.CONNECTED, localId, peer, true, null));
        }
        cb.onResult(Outcome.success(localId));
    }

    @Override
    public void send(@NonNull LinkId link, @NonNull byte[] frame, @NonNull Callback<Void> cb) {
        Objects.requireNonNull(link);
        Objects.requireNonNull(frame);
        Objects.requireNonNull(cb);

        ActiveLink active = links.get(link);
        if (active == null) {
            cb.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "link_not_active"));
            return;
        }

        sentFramesOnNode++;
        if (faultConfig.disconnectAfterSentFrames > 0
                && sentFramesOnNode >= faultConfig.disconnectAfterSentFrames) {
            cb.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "simulated_mid_transfer_disconnect"));
            disconnectInternal(active, ErrorCode.LINK_CLOSED);
            return;
        }

        byte[] copy = Arrays.copyOf(frame, frame.length);
        cb.onResult(Outcome.success(null));

        if (shouldTrigger(faultConfig.dropProbability)) {
            return;
        }

        List<byte[]> deliveries = new ArrayList<>();
        deliveries.add(copy);
        if (shouldTrigger(faultConfig.duplicateProbability)) {
            deliveries.add(Arrays.copyOf(copy, copy.length));
        }

        for (byte[] payload : deliveries) {
            Runnable deliverTask = () -> {
                if (!active.remoteNode.links.containsKey(active.remoteLinkId)) {
                    return;
                }
                if (active.remoteNode.listener != null) {
                    active.remoteNode.listener.onFrame(active.remoteLinkId, payload);
                }
            };
            if (shouldTrigger(faultConfig.reorderProbability) && !network.pendingDeliveries.isEmpty()) {
                // Place earlier delivery behind current one by rotating queue head/tail.
                network.pendingDeliveries.addFirst(deliverTask);
                if (network.autoDeliver) {
                    network.flush();
                }
            } else {
                network.enqueue(deliverTask);
            }
        }
    }

    @Override
    public void disconnect(@NonNull LinkId link) {
        ActiveLink active = links.get(link);
        if (active != null) {
            disconnectInternal(active, null);
        }
    }

    private void disconnectInternal(@NonNull ActiveLink active, @Nullable ErrorCode error) {
        links.remove(active.localLinkId);
        active.remoteNode.links.remove(active.remoteLinkId);
        if (listener != null) {
            listener.onLinkEvent(new LinkEvent(
                    LinkEvent.Type.DISCONNECTED,
                    active.localLinkId,
                    active.remotePeerHandle,
                    active.localInitiated,
                    error));
        }
        if (active.remoteNode.listener != null) {
            active.remoteNode.listener.onLinkEvent(new LinkEvent(
                    LinkEvent.Type.DISCONNECTED,
                    active.remoteLinkId,
                    new PeerHandle(nodeId),
                    !active.localInitiated,
                    error));
        }
    }

    private void setState(@NonNull TransportState newState) {
        this.state = newState;
        if (listener != null) {
            listener.onStateChanged(newState);
        }
    }

    private boolean shouldTrigger(double probability) {
        if (probability <= 0.0) {
            return false;
        }
        if (probability >= 1.0) {
            return true;
        }
        return network.random.nextDouble() < probability;
    }
}
