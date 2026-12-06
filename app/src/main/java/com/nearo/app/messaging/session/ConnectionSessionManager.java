package com.nearo.app.messaging.session;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.domain.connections.RequestRateLimiter;
import com.nearo.app.domain.discovery.ProximityBucket;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.PendingRequest;
import com.nearo.app.domain.model.TrustState;
import com.nearo.app.messaging.frame.Frame;
import com.nearo.app.messaging.frame.FrameCodec;
import com.nearo.app.messaging.frame.FramePayloads;
import com.nearo.app.messaging.frame.FrameType;
import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.transport.LinkEvent;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.transport.Transport;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Hex;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Manages active links, Noise XX handshakes, connection consent requests, profile exchange,
 * blocking, rate limiting, and idle/handshake timeouts on {@code msgExecutor}.
 */
public final class ConnectionSessionManager {

    public interface ProfileProvider {
        @NonNull
        FramePayloads.Profile getLocalProfile();
    }

    public interface Listener {
        void onPendingRequestsChanged(@NonNull List<PendingRequest> requests);

        void onEstablishedLinksChanged(@NonNull Map<String, LinkId> establishedByPublicKeyHex);

        void onConnectionError(@NonNull ErrorCode error);

        default void onEncryptedAppFrame(
                @NonNull LinkId linkId,
                @NonNull byte[] peerPublicKey,
                @NonNull Frame frame) {
        }
    }

    public static final int MAX_CONCURRENT_LINKS = 3;
    private static final String TAG = "SessionMgr";

    private enum LinkPhase {
        HANDSHAKING,
        ESTABLISHED,
        CLOSING
    }

    private static final class LinkRuntime {
        final LinkId linkId;
        final PeerHandle peerHandle;
        final boolean localInitiated;
        LinkPhase phase = LinkPhase.HANDSHAKING;
        NoiseSession noise;
        @Nullable ScheduledFuture<?> handshakeTimeoutFuture;
        @Nullable ScheduledFuture<?> idleTimeoutFuture;
        @Nullable PendingRequest pendingOutboundIntent;
        @Nullable byte[] pendingInboundRequestId;
        boolean accepted = false;
        @Nullable String remotePublicKeyHex;

        LinkRuntime(
                LinkId linkId,
                PeerHandle peerHandle,
                boolean localInitiated,
                NoiseSession noise) {
            this.linkId = linkId;
            this.peerHandle = peerHandle;
            this.localInitiated = localInitiated;
            this.noise = noise;
        }
    }

    private final Transport transport;
    private final ScheduledExecutorService msgExecutor;
    private final Clock clock;
    private final NoiseSession.LocalKeyProvider keyProvider;
    private final ContactStore contactStore;
    private final ProfileProvider profileProvider;
    private final RequestRateLimiter rateLimiter;
    private final SecureRandom random = new SecureRandom();

    private final Map<LinkId, LinkRuntime> links = new LinkedHashMap<>();
    private final Map<String, PendingRequest> pendingRequests = new LinkedHashMap<>();
    private final Map<PeerHandle, PendingRequest> queuedOutgoingByPeer = new LinkedHashMap<>();
    private final Map<String, LinkId> establishedByPubHex = new LinkedHashMap<>();

    @Nullable private Listener listener;
    private int unknownTypeCount = 0;

    public ConnectionSessionManager(
            @NonNull Transport transport,
            @NonNull ScheduledExecutorService msgExecutor,
            @NonNull Clock clock,
            @NonNull NoiseSession.LocalKeyProvider keyProvider,
            @NonNull ContactStore contactStore,
            @NonNull ProfileProvider profileProvider,
            @NonNull RequestRateLimiter rateLimiter) {
        this.transport = Objects.requireNonNull(transport);
        this.msgExecutor = Objects.requireNonNull(msgExecutor);
        this.clock = Objects.requireNonNull(clock);
        this.keyProvider = Objects.requireNonNull(keyProvider);
        this.contactStore = Objects.requireNonNull(contactStore);
        this.profileProvider = Objects.requireNonNull(profileProvider);
        this.rateLimiter = Objects.requireNonNull(rateLimiter);
    }

    public void setListener(@Nullable Listener listener) {
        msgExecutor.execute(() -> {
            this.listener = listener;
            notifyRequestsChanged();
            notifyLinksChanged();
        });
    }

    /**
     * Simultaneous connection tie-breaker ({@code project.md} §8.3, {@code docs/protocol.md} §6):
     * the device with the lower 8-byte ephemeral ID remains GATT central/initiator; the other aborts
     * its outgoing attempt.
     */
    public static boolean shouldAbortOutgoingOnSimultaneous(
            @NonNull byte[] localEphemeralId,
            @NonNull byte[] remoteEphemeralId) {
        int len = Math.min(localEphemeralId.length, remoteEphemeralId.length);
        for (int i = 0; i < len; i++) {
            int a = localEphemeralId[i] & 0xFF;
            int b = remoteEphemeralId[i] & 0xFF;
            if (a != b) {
                return a > b;
            }
        }
        return false;
    }

    /**
     * Initiates a connection (if needed), runs Noise XX, and sends a {@code CONN_REQUEST}.
     */
    public void sendConnectionRequest(
            @NonNull PeerHandle peer,
            @NonNull ProximityBucket proximity,
            @NonNull String opaqueLabel) {
        Objects.requireNonNull(peer);
        Objects.requireNonNull(proximity);
        Objects.requireNonNull(opaqueLabel);
        msgExecutor.execute(() -> {
            if (!rateLimiter.tryAcquire(peer.getId())) {
                notifyError(ErrorCode.RATE_LIMITED);
                return;
            }
            if (links.size() >= MAX_CONCURRENT_LINKS) {
                notifyError(ErrorCode.RATE_LIMITED);
                return;
            }

            byte[] reqId = new byte[ProtocolConstants.REQUEST_ID_BYTES];
            random.nextBytes(reqId);
            String reqHex = Hex.encode(reqId);
            PendingRequest outgoing = new PendingRequest(
                    reqHex,
                    PendingRequest.Direction.OUTGOING,
                    peer,
                    null,
                    null,
                    null,
                    opaqueLabel,
                    proximity,
                    clock.currentTimeMillis());
            pendingRequests.put(reqHex, outgoing);
            queuedOutgoingByPeer.put(peer, outgoing);
            notifyRequestsChanged();

            // Reuse existing established link if already open for this peer.
            LinkRuntime existing = findLinkByPeer(peer);
            if (existing != null && existing.phase == LinkPhase.ESTABLISHED) {
                sendConnRequestOnEstablishedLink(existing, outgoing);
                return;
            }

            transport.connect(peer, outcome -> msgExecutor.execute(() -> {
                if (outcome.isFailure()) {
                    pendingRequests.remove(reqHex);
                    queuedOutgoingByPeer.remove(peer);
                    notifyRequestsChanged();
                    ErrorCode err = outcome.getError() != null
                            ? outcome.getError()
                            : ErrorCode.CONNECT_TIMEOUT;
                    notifyError(err);
                }
            }));
        });
    }

    public void acceptRequest(@NonNull String requestIdHex) {
        msgExecutor.execute(() -> {
            PendingRequest req = pendingRequests.get(requestIdHex);
            if (req == null || req.getDirection() != PendingRequest.Direction.INCOMING
                    || req.getLinkId() == null) {
                return;
            }
            LinkRuntime runtime = links.get(req.getLinkId());
            if (runtime == null || runtime.phase != LinkPhase.ESTABLISHED
                    || runtime.noise.getRemotePublicKey() == null) {
                pendingRequests.remove(requestIdHex);
                notifyRequestsChanged();
                return;
            }
            byte[] reqIdBytes = Hex.decodeOrNull(requestIdHex);
            byte[] remotePub = runtime.noise.getRemotePublicKey();
            if (reqIdBytes == null || remotePub == null) {
                return;
            }

            runtime.accepted = true;
            runtime.pendingInboundRequestId = null;
            pendingRequests.remove(requestIdHex);
            notifyRequestsChanged();

            // Persist initial UNVERIFIED contact immediately; PROFILE updates name/avatar/bio.
            contactStore.upsertAcceptedContact(
                    remotePub,
                    req.getOpaqueLabel(),
                    0,
                    "",
                    TrustState.UNVERIFIED,
                    clock.currentTimeMillis());

            byte[] acceptPayload = FramePayloads.encodeConnAccept(
                    new FramePayloads.ConnAccept(reqIdBytes));
            sendSealed(runtime, FrameType.CONN_ACCEPT, acceptPayload);
            sendLocalProfile(runtime);
        });
    }

    public void rejectRequest(@NonNull String requestIdHex) {
        msgExecutor.execute(() -> {
            PendingRequest req = pendingRequests.remove(requestIdHex);
            if (req == null) {
                return;
            }
            notifyRequestsChanged();
            if (req.getDirection() == PendingRequest.Direction.OUTGOING) {
                queuedOutgoingByPeer.remove(req.getPeerHandle());
                if (req.getLinkId() != null) {
                    closeLink(req.getLinkId());
                }
                return;
            }
            if (req.getLinkId() == null) {
                return;
            }
            LinkRuntime runtime = links.get(req.getLinkId());
            byte[] reqIdBytes = Hex.decodeOrNull(requestIdHex);
            if (runtime != null && runtime.phase == LinkPhase.ESTABLISHED && reqIdBytes != null) {
                sendSealed(runtime, FrameType.CONN_REJECT,
                        FramePayloads.encodeConnReject(new FramePayloads.ConnReject(
                                reqIdBytes, ProtocolConstants.REJECT_REASON_DECLINED)));
                closeLink(runtime.linkId);
            }
        });
    }

    public void blockPeer(@NonNull byte[] publicKey) {
        byte[] copy = Arrays.copyOf(publicKey, publicKey.length);
        msgExecutor.execute(() -> {
            contactStore.setBlocked(copy, true, clock.currentTimeMillis());
            String pubHex = Hex.encode(copy);
            // Drop any pending requests or active links for this key immediately.
            var reqIt = pendingRequests.entrySet().iterator();
            boolean removedReq = false;
            while (reqIt.hasNext()) {
                PendingRequest pr = reqIt.next().getValue();
                if (pr.getPeerPublicKey() != null && Arrays.equals(pr.getPeerPublicKey(), copy)) {
                    reqIt.remove();
                    removedReq = true;
                }
            }
            if (removedReq) {
                notifyRequestsChanged();
            }
            LinkId active = establishedByPubHex.get(pubHex);
            if (active != null) {
                closeLink(active);
            }
        });
    }

    public void unblockPeer(@NonNull byte[] publicKey) {
        byte[] copy = Arrays.copyOf(publicKey, publicKey.length);
        msgExecutor.execute(() ->
                contactStore.setBlocked(copy, false, clock.currentTimeMillis()));
    }

    public void markContactVerified(@NonNull byte[] publicKey) {
        byte[] copy = Arrays.copyOf(publicKey, publicKey.length);
        msgExecutor.execute(() -> contactStore.markVerified(copy));
    }

    public void deleteContact(long contactId) {
        msgExecutor.execute(() -> contactStore.deleteContact(contactId));
    }

    /**
     * Handles {@link Transport.Listener#onLinkEvent(LinkEvent)}.
     */
    public void onLinkEvent(@NonNull LinkEvent event) {
        msgExecutor.execute(() -> {
            switch (event.getType()) {
                case CONNECTED:
                    handleLinkConnected(event);
                    break;
                case DISCONNECTED:
                case FAILED:
                    handleLinkClosed(event.getLinkId(), event.getError());
                    break;
            }
        });
    }

    /**
     * Handles {@link Transport.Listener#onFrame(LinkId, byte[])}.
     */
    public void onFrame(@NonNull LinkId linkId, @NonNull byte[] rawFrame) {
        byte[] copy = Arrays.copyOf(rawFrame, rawFrame.length);
        msgExecutor.execute(() -> handleInboundFrame(linkId, copy));
    }

    public int getUnknownTypeCount() {
        return unknownTypeCount;
    }

    public int activeLinkCount() {
        return links.size();
    }

    private void handleLinkConnected(@NonNull LinkEvent event) {
        if (links.size() >= MAX_CONCURRENT_LINKS) {
            transport.disconnect(event.getLinkId());
            return;
        }
        Outcome<NoiseSession> noiseOutcome = NoiseSession.create(
                event.isLocalInitiated(), keyProvider);
        if (noiseOutcome.isFailure()) {
            transport.disconnect(event.getLinkId());
            notifyError(ErrorCode.HANDSHAKE_FAILED);
            return;
        }
        NoiseSession noise = noiseOutcome.requireValue();
        LinkRuntime runtime = new LinkRuntime(
                event.getLinkId(),
                event.getPeerHandle(),
                event.isLocalInitiated(),
                noise);
        links.put(event.getLinkId(), runtime);

        runtime.handshakeTimeoutFuture = msgExecutor.schedule(() -> {
            if (runtime.phase == LinkPhase.HANDSHAKING) {
                NLog.w(TAG, "Handshake timeout");
                closeLink(runtime.linkId);
                notifyError(ErrorCode.HANDSHAKE_FAILED);
            }
        }, ProtocolConstants.HANDSHAKE_TIMEOUT_MS, TimeUnit.MILLISECONDS);

        if (event.isLocalInitiated()) {
            Outcome<byte[]> msg1 = noise.writeInitialMessage();
            if (msg1.isFailure()) {
                closeLink(runtime.linkId);
                notifyError(ErrorCode.HANDSHAKE_FAILED);
                return;
            }
            sendUnencryptedHandshake(runtime, msg1.requireValue());
        }
    }

    private void handleInboundFrame(@NonNull LinkId linkId, @NonNull byte[] rawFrame) {
        LinkRuntime runtime = links.get(linkId);
        if (runtime == null || runtime.phase == LinkPhase.CLOSING) {
            return;
        }

        if (runtime.phase == LinkPhase.HANDSHAKING) {
            Outcome<Frame> decoded = FrameCodec.decode(rawFrame);
            if (decoded.isFailure()) {
                ErrorCode err = decoded.getError();
                if (err == ErrorCode.UNKNOWN_FRAME_TYPE) {
                    unknownTypeCount++;
                    return;
                }
                closeLink(linkId);
                notifyError(ErrorCode.HANDSHAKE_FAILED);
                return;
            }
            Frame frame = decoded.requireValue();
            if (frame.getType() != FrameType.HANDSHAKE) {
                closeLink(linkId);
                notifyError(ErrorCode.HANDSHAKE_FAILED);
                return;
            }
            Outcome<NoiseSession.HandshakeStepResult> stepOutcome =
                    runtime.noise.onInboundHandshake(frame.getPayload());
            if (stepOutcome.isFailure()) {
                closeLink(linkId);
                notifyError(ErrorCode.HANDSHAKE_FAILED);
                return;
            }
            NoiseSession.HandshakeStepResult step = stepOutcome.requireValue();
            if (step.getOutboundHandshakePayload() != null) {
                sendUnencryptedHandshake(runtime, step.getOutboundHandshakePayload());
            }
            if (step.isComplete()) {
                onHandshakeSplit(runtime);
            }
            return;
        }

        // ESTABLISHED: decrypt and authenticate before parsing payload fields.
        Outcome<Frame> openOutcome = runtime.noise.openFrame(rawFrame);
        if (openOutcome.isFailure()) {
            if (openOutcome.getError() == ErrorCode.UNKNOWN_FRAME_TYPE) {
                unknownTypeCount++;
                return;
            }
            closeLink(linkId);
            return;
        }
        resetIdleTimeout(runtime);
        dispatchDecryptedFrame(runtime, openOutcome.requireValue());
    }

    private void onHandshakeSplit(@NonNull LinkRuntime runtime) {
        cancelFuture(runtime.handshakeTimeoutFuture);
        runtime.handshakeTimeoutFuture = null;

        byte[] remotePub = runtime.noise.getRemotePublicKey();
        if (remotePub == null) {
            closeLink(runtime.linkId);
            return;
        }
        // Silently drop links from blocked peers after handshake reveals static key.
        if (contactStore.isBlocked(remotePub)) {
            closeLink(runtime.linkId);
            return;
        }

        runtime.phase = LinkPhase.ESTABLISHED;
        runtime.remotePublicKeyHex = Hex.encode(remotePub);
        establishedByPubHex.put(runtime.remotePublicKeyHex, runtime.linkId);
        resetIdleTimeout(runtime);
        notifyLinksChanged();

        Contact existing = contactStore.findByPublicKey(remotePub);
        if (existing != null && !existing.isBlocked()) {
            runtime.accepted = true;
            sendLocalProfile(runtime);
        }

        PendingRequest queued = queuedOutgoingByPeer.remove(runtime.peerHandle);
        if (queued != null) {
            if (runtime.accepted) {
                // Already an accepted contact; clear redundant pending request.
                pendingRequests.remove(queued.getRequestIdHex());
                notifyRequestsChanged();
            } else {
                sendConnRequestOnEstablishedLink(runtime, queued);
            }
        }
    }

    private void dispatchDecryptedFrame(@NonNull LinkRuntime runtime, @NonNull Frame frame) {
        switch (frame.getType()) {
            case CONN_REQUEST:
                handleConnRequest(runtime, frame.getPayload());
                break;
            case CONN_ACCEPT:
                handleConnAccept(runtime, frame.getPayload());
                break;
            case CONN_REJECT:
                handleConnReject(runtime, frame.getPayload());
                break;
            case PROFILE:
                handleProfile(runtime, frame.getPayload());
                break;
            case PING:
                if (FramePayloads.validateEmptyPayload(frame.getPayload()).isFailure()) {
                    closeLink(runtime.linkId);
                }
                break;
            case DISCONNECT:
                closeLink(runtime.linkId);
                break;
            case MESSAGE:
            case ACK:
                if (!runtime.accepted) {
                    closeLink(runtime.linkId);
                    return;
                }
                byte[] remotePub = runtime.noise.getRemotePublicKey();
                if (listener != null && remotePub != null) {
                    listener.onEncryptedAppFrame(runtime.linkId, remotePub, frame);
                }
                break;
            default:
                unknownTypeCount++;
                break;
        }
    }

    private void handleConnRequest(@NonNull LinkRuntime runtime, @NonNull byte[] payload) {
        Outcome<FramePayloads.ConnRequest> decoded = FramePayloads.decodeConnRequest(payload);
        if (decoded.isFailure()) {
            closeLink(runtime.linkId);
            return;
        }
        byte[] remotePub = runtime.noise.getRemotePublicKey();
        if (remotePub == null || !rateLimiter.tryAcquire(Hex.encode(remotePub))) {
            closeLink(runtime.linkId);
            return;
        }
        String reqHex = Hex.encode(decoded.requireValue().getRequestId());
        runtime.pendingInboundRequestId = decoded.requireValue().getRequestId();
        PendingRequest incoming = new PendingRequest(
                reqHex,
                PendingRequest.Direction.INCOMING,
                runtime.peerHandle,
                runtime.linkId,
                remotePub,
                Fingerprint.safetyNumber(remotePub),
                "Nearby user",
                ProximityBucket.MEDIUM,
                clock.currentTimeMillis());
        pendingRequests.put(reqHex, incoming);
        notifyRequestsChanged();
    }

    private void handleConnAccept(@NonNull LinkRuntime runtime, @NonNull byte[] payload) {
        Outcome<FramePayloads.ConnAccept> decoded = FramePayloads.decodeConnAccept(payload);
        if (decoded.isFailure()) {
            closeLink(runtime.linkId);
            return;
        }
        String reqHex = Hex.encode(decoded.requireValue().getRequestId());
        PendingRequest req = pendingRequests.get(reqHex);
        if (req == null || req.getDirection() != PendingRequest.Direction.OUTGOING) {
            return;
        }
        runtime.accepted = true;
        pendingRequests.remove(reqHex);
        notifyRequestsChanged();

        byte[] remotePub = runtime.noise.getRemotePublicKey();
        if (remotePub != null) {
            contactStore.upsertAcceptedContact(
                    remotePub,
                    req.getOpaqueLabel(),
                    0,
                    "",
                    TrustState.UNVERIFIED,
                    clock.currentTimeMillis());
        }
        sendLocalProfile(runtime);
    }

    private void handleConnReject(@NonNull LinkRuntime runtime, @NonNull byte[] payload) {
        Outcome<FramePayloads.ConnReject> decoded = FramePayloads.decodeConnReject(payload);
        if (decoded.isFailure()) {
            closeLink(runtime.linkId);
            return;
        }
        String reqHex = Hex.encode(decoded.requireValue().getRequestId());
        PendingRequest removed = pendingRequests.remove(reqHex);
        if (removed != null) {
            rateLimiter.recordRejection(removed.getPeerHandle().getId());
            notifyRequestsChanged();
        }
        closeLink(runtime.linkId);
    }

    private void handleProfile(@NonNull LinkRuntime runtime, @NonNull byte[] payload) {
        if (!runtime.accepted) {
            closeLink(runtime.linkId);
            return;
        }
        Outcome<FramePayloads.Profile> decoded = FramePayloads.decodeProfile(payload);
        if (decoded.isFailure()) {
            return;
        }
        byte[] remotePub = runtime.noise.getRemotePublicKey();
        if (remotePub == null) {
            return;
        }
        FramePayloads.Profile profile = decoded.requireValue();
        contactStore.upsertAcceptedContact(
                remotePub,
                profile.getDisplayName(),
                profile.getAvatarId(),
                profile.getBio(),
                TrustState.UNVERIFIED,
                clock.currentTimeMillis());
    }

    private void sendConnRequestOnEstablishedLink(
            @NonNull LinkRuntime runtime,
            @NonNull PendingRequest outgoing) {
        byte[] reqId = Hex.decodeOrNull(outgoing.getRequestIdHex());
        if (reqId == null) {
            return;
        }
        byte[] remotePub = runtime.noise.getRemotePublicKey();
        PendingRequest bound = new PendingRequest(
                outgoing.getRequestIdHex(),
                PendingRequest.Direction.OUTGOING,
                outgoing.getPeerHandle(),
                runtime.linkId,
                remotePub,
                remotePub != null ? Fingerprint.safetyNumber(remotePub) : null,
                outgoing.getOpaqueLabel(),
                outgoing.getProximity(),
                outgoing.getCreatedAtMs());
        pendingRequests.put(bound.getRequestIdHex(), bound);
        notifyRequestsChanged();

        byte[] payload = FramePayloads.encodeConnRequest(new FramePayloads.ConnRequest(reqId));
        sendSealed(runtime, FrameType.CONN_REQUEST, payload);
    }

    private void sendLocalProfile(@NonNull LinkRuntime runtime) {
        FramePayloads.Profile local = profileProvider.getLocalProfile();
        Outcome<byte[]> encoded = FramePayloads.encodeProfile(local);
        if (encoded.isSuccess()) {
            sendSealed(runtime, FrameType.PROFILE, encoded.requireValue());
        }
    }

    private void sendUnencryptedHandshake(@NonNull LinkRuntime runtime, @NonNull byte[] msgBytes) {
        Outcome<byte[]> encoded = FrameCodec.encode(Frame.v1(FrameType.HANDSHAKE, msgBytes));
        if (encoded.isFailure()) {
            closeLink(runtime.linkId);
            return;
        }
        transport.send(runtime.linkId, encoded.requireValue(), result -> {
            if (result.isFailure()) {
                msgExecutor.execute(() -> closeLink(runtime.linkId));
            }
        });
    }

    private void sendSealed(
            @NonNull LinkRuntime runtime,
            @NonNull FrameType type,
            @NonNull byte[] plaintextPayload) {
        Outcome<byte[]> sealed = runtime.noise.sealFrame(type, plaintextPayload);
        if (sealed.isFailure()) {
            closeLink(runtime.linkId);
            return;
        }
        resetIdleTimeout(runtime);
        transport.send(runtime.linkId, sealed.requireValue(), result -> {
            if (result.isFailure()) {
                msgExecutor.execute(() -> closeLink(runtime.linkId));
            }
        });
    }

    private void resetIdleTimeout(@NonNull LinkRuntime runtime) {
        cancelFuture(runtime.idleTimeoutFuture);
        runtime.idleTimeoutFuture = msgExecutor.schedule(() -> {
            if (runtime.phase == LinkPhase.ESTABLISHED) {
                closeLink(runtime.linkId);
            }
        }, ProtocolConstants.IDLE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    private void closeLink(@NonNull LinkId linkId) {
        LinkRuntime runtime = links.get(linkId);
        if (runtime == null) {
            return;
        }
        runtime.phase = LinkPhase.CLOSING;
        transport.disconnect(linkId);
        handleLinkClosed(linkId, null);
    }

    private void handleLinkClosed(@NonNull LinkId linkId, @Nullable ErrorCode error) {
        LinkRuntime runtime = links.remove(linkId);
        if (runtime == null) {
            return;
        }
        cancelFuture(runtime.handshakeTimeoutFuture);
        cancelFuture(runtime.idleTimeoutFuture);
        runtime.noise.destroy();
        if (runtime.remotePublicKeyHex != null) {
            establishedByPubHex.remove(runtime.remotePublicKeyHex, linkId);
            notifyLinksChanged();
        }
        boolean removedPending = false;
        var it = pendingRequests.entrySet().iterator();
        while (it.hasNext()) {
            PendingRequest pr = it.next().getValue();
            if (linkId.equals(pr.getLinkId())) {
                it.remove();
                removedPending = true;
            }
        }
        if (removedPending) {
            notifyRequestsChanged();
        }
        if (error != null) {
            notifyError(error);
        }
    }

    @Nullable
    private LinkRuntime findLinkByPeer(@NonNull PeerHandle peer) {
        for (LinkRuntime rt : links.values()) {
            if (rt.peerHandle.equals(peer) && rt.phase != LinkPhase.CLOSING) {
                return rt;
            }
        }
        return null;
    }

    private void notifyRequestsChanged() {
        if (listener != null) {
            listener.onPendingRequestsChanged(
                    Collections.unmodifiableList(new ArrayList<>(pendingRequests.values())));
        }
    }

    private void notifyLinksChanged() {
        if (listener != null) {
            listener.onEstablishedLinksChanged(
                    Collections.unmodifiableMap(new LinkedHashMap<>(establishedByPubHex)));
        }
    }

    private void notifyError(@NonNull ErrorCode error) {
        if (listener != null) {
            listener.onConnectionError(error);
        }
    }

    private static void cancelFuture(@Nullable ScheduledFuture<?> future) {
        if (future != null) {
            future.cancel(false);
        }
    }
}
