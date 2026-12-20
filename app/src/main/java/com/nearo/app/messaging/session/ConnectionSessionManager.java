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
import com.nearo.app.transport.Callback;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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

        default void onAcceptedLinkReady(
                @NonNull byte[] peerPublicKey,
                @NonNull LinkId linkId) {
        }
    }

    public static final int MAX_CONCURRENT_LINKS = 3;
    private static final String TAG = "SessionMgr";

    private enum LinkPhase {
        HANDSHAKING,
        NEGOTIATING,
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
        @Nullable ScheduledFuture<?> negotiationTimeoutFuture;
        @Nullable ScheduledFuture<?> idleTimeoutFuture;
        @Nullable PendingRequest pendingOutboundIntent;
        @Nullable byte[] pendingInboundRequestId;
        @Nullable Capabilities.SessionCapabilities sessionCapabilities;
        boolean capabilitiesSent = false;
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
    private final Capabilities localCapabilities;
    private final SecureRandom random = new SecureRandom();

    private final Map<LinkId, LinkRuntime> links = new LinkedHashMap<>();
    private final Map<String, PendingRequest> pendingRequests = new LinkedHashMap<>();
    private final Map<PeerHandle, PendingRequest> queuedOutgoingByPeer = new LinkedHashMap<>();
    private final Map<String, LinkId> establishedByPubHex = new LinkedHashMap<>();
    private final Map<String, PeerHandle> lastPeerHandleByPubHex = new LinkedHashMap<>();
    private final Set<String> reconnectingPubHexes = new HashSet<>();
    private final Map<PeerHandle, Long> legacyFallbackHandles = new LinkedHashMap<>();
    private final Map<String, Integer> downgradePinnedProfiles = new LinkedHashMap<>();

    private final List<Listener> listeners = new ArrayList<>();
    private int unknownTypeCount = 0;

    public ConnectionSessionManager(
            @NonNull Transport transport,
            @NonNull ScheduledExecutorService msgExecutor,
            @NonNull Clock clock,
            @NonNull NoiseSession.LocalKeyProvider keyProvider,
            @NonNull ContactStore contactStore,
            @NonNull ProfileProvider profileProvider,
            @NonNull RequestRateLimiter rateLimiter) {
        this(transport, msgExecutor, clock, keyProvider, contactStore, profileProvider,
                rateLimiter, Capabilities.defaultV1_1());
    }

    public ConnectionSessionManager(
            @NonNull Transport transport,
            @NonNull ScheduledExecutorService msgExecutor,
            @NonNull Clock clock,
            @NonNull NoiseSession.LocalKeyProvider keyProvider,
            @NonNull ContactStore contactStore,
            @NonNull ProfileProvider profileProvider,
            @NonNull RequestRateLimiter rateLimiter,
            @NonNull Capabilities localCapabilities) {
        this.transport = Objects.requireNonNull(transport);
        this.msgExecutor = Objects.requireNonNull(msgExecutor);
        this.clock = Objects.requireNonNull(clock);
        this.keyProvider = Objects.requireNonNull(keyProvider);
        this.contactStore = Objects.requireNonNull(contactStore);
        this.profileProvider = Objects.requireNonNull(profileProvider);
        this.rateLimiter = Objects.requireNonNull(rateLimiter);
        this.localCapabilities = Objects.requireNonNull(localCapabilities);
    }

    public void setListener(@Nullable Listener listener) {
        msgExecutor.execute(() -> {
            listeners.clear();
            if (listener != null) {
                listeners.add(listener);
                listener.onPendingRequestsChanged(
                        Collections.unmodifiableList(new ArrayList<>(pendingRequests.values())));
                listener.onEstablishedLinksChanged(
                        Collections.unmodifiableMap(new LinkedHashMap<>(establishedByPubHex)));
            }
        });
    }

    public void addListener(@NonNull Listener listener) {
        Objects.requireNonNull(listener);
        msgExecutor.execute(() -> {
            if (!listeners.contains(listener)) {
                listeners.add(listener);
            }
            listener.onPendingRequestsChanged(
                    Collections.unmodifiableList(new ArrayList<>(pendingRequests.values())));
            listener.onEstablishedLinksChanged(
                    Collections.unmodifiableMap(new LinkedHashMap<>(establishedByPubHex)));
        });
    }

    public void removeListener(@NonNull Listener listener) {
        Objects.requireNonNull(listener);
        msgExecutor.execute(() -> listeners.remove(listener));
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
            notifyAcceptedLinkReady(remotePub, runtime.linkId);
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

    /**
     * Sends an encrypted application frame ({@code MESSAGE} or {@code ACK}) over an active
     * accepted session with {@code peerPublicKey}.
     */
    public void sendEncryptedFrame(
            @NonNull byte[] peerPublicKey,
            @NonNull FrameType type,
            @NonNull byte[] plaintextPayload,
            @NonNull Callback<Void> callback) {
        Objects.requireNonNull(peerPublicKey);
        Objects.requireNonNull(type);
        Objects.requireNonNull(plaintextPayload);
        Objects.requireNonNull(callback);
        byte[] keyCopy = Arrays.copyOf(peerPublicKey, peerPublicKey.length);
        byte[] payloadCopy = Arrays.copyOf(plaintextPayload, plaintextPayload.length);
        msgExecutor.execute(() -> {
            if (contactStore.isBlocked(keyCopy)) {
                callback.onResult(Outcome.failure(ErrorCode.PEER_BLOCKED, "peer_blocked"));
                return;
            }
            String pubHex = Hex.encode(keyCopy);
            LinkId linkId = establishedByPubHex.get(pubHex);
            LinkRuntime runtime = linkId != null ? links.get(linkId) : null;
            if (runtime == null || runtime.phase != LinkPhase.ESTABLISHED || !runtime.accepted) {
                callback.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "no_accepted_link"));
                return;
            }
            sendSealed(runtime, type, payloadCopy, callback);
        });
    }

    /**
     * Returns whether an established, user-accepted encrypted session currently exists for
     * {@code peerPublicKey}.
     */
    public boolean isAcceptedLinkActive(@NonNull byte[] peerPublicKey) {
        String pubHex = Hex.encode(peerPublicKey);
        LinkId linkId = establishedByPubHex.get(pubHex);
        LinkRuntime runtime = linkId != null ? links.get(linkId) : null;
        return runtime != null
                && runtime.phase == LinkPhase.ESTABLISHED
                && runtime.accepted
                && !contactStore.isBlocked(peerPublicKey);
    }

    /**
     * Returns whether a recent {@link PeerHandle} is known in-memory for {@code peerPublicKey}.
     */
    public boolean hasReconnectHandle(@NonNull byte[] peerPublicKey) {
        return lastPeerHandleByPubHex.containsKey(Hex.encode(peerPublicKey));
    }

    /**
     * Attempts an automatic transport reconnection to a previously connected accepted contact using
     * its last known {@link PeerHandle}. Must not bypass blocking or concurrent link caps.
     */
    public void reconnectPeer(
            @NonNull byte[] peerPublicKey,
            @Nullable Callback<LinkId> callback) {
        Objects.requireNonNull(peerPublicKey);
        byte[] keyCopy = Arrays.copyOf(peerPublicKey, peerPublicKey.length);
        msgExecutor.execute(() -> {
            if (contactStore.isBlocked(keyCopy) || contactStore.findByPublicKey(keyCopy) == null) {
                if (callback != null) {
                    callback.onResult(Outcome.failure(ErrorCode.PEER_BLOCKED, "peer_unavailable"));
                }
                return;
            }
            String pubHex = Hex.encode(keyCopy);
            if (isAcceptedLinkActive(keyCopy)) {
                LinkId existing = establishedByPubHex.get(pubHex);
                if (callback != null && existing != null) {
                    callback.onResult(Outcome.success(existing));
                }
                return;
            }
            PeerHandle handle = lastPeerHandleByPubHex.get(pubHex);
            if (handle == null) {
                if (callback != null) {
                    callback.onResult(Outcome.failure(ErrorCode.LINK_CLOSED, "no_peer_handle"));
                }
                return;
            }
            if (links.size() >= MAX_CONCURRENT_LINKS || reconnectingPubHexes.contains(pubHex)) {
                if (callback != null) {
                    callback.onResult(Outcome.failure(ErrorCode.RATE_LIMITED, "connect_busy"));
                }
                return;
            }
            LinkRuntime existingForPeer = findLinkByPeer(handle);
            if (existingForPeer != null) {
                if (callback != null) {
                    callback.onResult(Outcome.failure(ErrorCode.RATE_LIMITED, "link_in_progress"));
                }
                return;
            }
            reconnectingPubHexes.add(pubHex);
            transport.connect(handle, outcome -> msgExecutor.execute(() -> {
                reconnectingPubHexes.remove(pubHex);
                if (callback != null) {
                    callback.onResult(outcome);
                }
            }));
        });
    }

    /**
     * Sends the updated local {@code PROFILE} frame over all currently active accepted links.
     */
    public void broadcastLocalProfile() {
        msgExecutor.execute(() -> {
            for (LinkRuntime rt : new ArrayList<>(links.values())) {
                if (rt.phase == LinkPhase.ESTABLISHED && rt.accepted) {
                    sendLocalProfile(rt);
                }
            }
        });
    }

    /**
     * Returns the negotiated {@link Capabilities.SessionCapabilities} for an active link with
     * {@code peerPublicKey}, or {@code null} if no established link exists.
     */
    @Nullable
    public Capabilities.SessionCapabilities getSessionCapabilities(@NonNull byte[] peerPublicKey) {
        String pubHex = Hex.encode(peerPublicKey);
        LinkId linkId = establishedByPubHex.get(pubHex);
        LinkRuntime runtime = linkId != null ? links.get(linkId) : null;
        return runtime != null ? runtime.sessionCapabilities : null;
    }

    /**
     * Closes all active links and clears transient session state (used during full local data wipe).
     */
    public void closeAllLinks() {
        msgExecutor.execute(() -> {
            for (LinkId id : new ArrayList<>(links.keySet())) {
                closeLink(id);
            }
            pendingRequests.clear();
            queuedOutgoingByPeer.clear();
            lastPeerHandleByPubHex.clear();
            reconnectingPubHexes.clear();
            legacyFallbackHandles.clear();
            downgradePinnedProfiles.clear();
            notifyRequestsChanged();
            notifyLinksChanged();
        });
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
            if (step.isComplete()) {
                if (!handleHandshakeComplete(runtime)) {
                    return;
                }
            }
            if (step.getOutboundHandshakePayload() != null) {
                sendUnencryptedHandshake(runtime, step.getOutboundHandshakePayload());
            }
            if (step.isComplete()) {
                afterHandshakeSent(runtime);
            }
            return;
        }

        // NEGOTIATING / ESTABLISHED: decrypt and authenticate before parsing payload fields.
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
        Frame decrypted = openOutcome.requireValue();
        if (runtime.phase == LinkPhase.NEGOTIATING) {
            handleNegotiatingFrame(runtime, decrypted);
            return;
        }
        dispatchDecryptedFrame(runtime, decrypted);
    }

    private boolean handleHandshakeComplete(@NonNull LinkRuntime runtime) {
        cancelFuture(runtime.handshakeTimeoutFuture);
        runtime.handshakeTimeoutFuture = null;

        byte[] remotePub = runtime.noise.getRemotePublicKey();
        if (remotePub == null) {
            closeLink(runtime.linkId);
            return false;
        }
        // Silently drop links from blocked peers after handshake reveals static key.
        if (contactStore.isBlocked(remotePub)) {
            closeLink(runtime.linkId);
            return false;
        }

        runtime.remotePublicKeyHex = Hex.encode(remotePub);
        if (consumeLegacyFallbackIfAllowed(runtime)) {
            runtime.sessionCapabilities = Capabilities.SessionCapabilities.legacyBaseline();
            promoteToEstablished(runtime, remotePub);
            return true;
        }

        runtime.phase = LinkPhase.NEGOTIATING;
        return true;
    }

    private void afterHandshakeSent(@NonNull LinkRuntime runtime) {
        if (runtime.phase == LinkPhase.NEGOTIATING) {
            startCapabilityNegotiation(runtime);
        } else if (runtime.phase == LinkPhase.ESTABLISHED) {
            onPostHandshakeEstablished(runtime);
        }
    }

    private void startCapabilityNegotiation(@NonNull LinkRuntime runtime) {
        if (runtime.phase != LinkPhase.NEGOTIATING || runtime.capabilitiesSent) {
            return;
        }
        Outcome<byte[]> encoded = Capabilities.encode(localCapabilities);
        if (encoded.isFailure()) {
            closeLink(runtime.linkId);
            notifyError(ErrorCode.CRYPTO_ERROR);
            return;
        }
        runtime.capabilitiesSent = true;
        boolean finishingNow = runtime.sessionCapabilities != null;
        if (finishingNow) {
            // Promote BEFORE transport.send() so a synchronous peer (e.g. FakeTransport) that
            // immediately responds with PROFILE/CONN_REQUEST sees us in ESTABLISHED state.
            Outcome<byte[]> sealed = runtime.noise.sealFrame(
                    FrameType.CAPABILITIES, encoded.requireValue());
            if (sealed.isFailure()) {
                closeLink(runtime.linkId);
                notifyError(sealed.getError() != null ? sealed.getError() : ErrorCode.CRYPTO_ERROR);
                return;
            }
            byte[] remotePub = runtime.noise.getRemotePublicKey();
            if (remotePub == null) {
                closeLink(runtime.linkId);
                return;
            }
            cancelFuture(runtime.negotiationTimeoutFuture);
            runtime.negotiationTimeoutFuture = null;
            promoteToEstablished(runtime, remotePub);
            transport.send(runtime.linkId, sealed.requireValue(), result -> {
                if (result.isFailure()) {
                    msgExecutor.execute(() -> closeLink(runtime.linkId));
                }
            });
            if (runtime.phase == LinkPhase.ESTABLISHED) {
                onPostHandshakeEstablished(runtime);
            }
            return;
        }

        runtime.negotiationTimeoutFuture = msgExecutor.schedule(() -> {
            if (runtime.phase == LinkPhase.NEGOTIATING) {
                NLog.w(TAG, "Capability negotiation timeout");
                handleLegacyFallbackOrFail(runtime, ErrorCode.CAPABILITY_MISMATCH);
            }
        }, ProtocolConstants.NEGOTIATION_TIMEOUT_MS, TimeUnit.MILLISECONDS);

        sendSealed(runtime, FrameType.CAPABILITIES, encoded.requireValue());
    }

    private void handleNegotiatingFrame(@NonNull LinkRuntime runtime, @NonNull Frame frame) {
        if (frame.getType() != FrameType.CAPABILITIES) {
            // Option A (ADR-0001): a v1.0.0 peer sends app frames directly after Noise split.
            // Because v1.0.0 dropped our encrypted 0x0A frame before decryptWithAd(), its AEAD
            // nonce is now out of sync; close this link and retry cleanly on a fresh link.
            handleLegacyFallbackOrFail(runtime, ErrorCode.CAPABILITY_MISMATCH);
            return;
        }

        cancelFuture(runtime.negotiationTimeoutFuture);
        runtime.negotiationTimeoutFuture = null;

        Outcome<Capabilities> decoded = Capabilities.decode(frame.getPayload());
        if (decoded.isFailure()) {
            ErrorCode err = decoded.getError() != null
                    ? decoded.getError()
                    : ErrorCode.FRAME_INVALID;
            closeLink(runtime.linkId);
            notifyError(err);
            return;
        }

        Outcome<Capabilities.SessionCapabilities> negotiated =
                Capabilities.negotiate(localCapabilities, decoded.requireValue());
        if (negotiated.isFailure()) {
            ErrorCode err = negotiated.getError() != null
                    ? negotiated.getError()
                    : ErrorCode.CAPABILITY_MISMATCH;
            closeLink(runtime.linkId);
            notifyError(err);
            return;
        }

        Capabilities.SessionCapabilities sessionCaps = negotiated.requireValue();
        byte[] remotePub = runtime.noise.getRemotePublicKey();
        if (remotePub == null) {
            closeLink(runtime.linkId);
            return;
        }

        // Enforce downgrade pin for known contacts that previously negotiated a stronger profile.
        String pubHex = Hex.encode(remotePub);
        Integer pinnedProfile = downgradePinnedProfiles.get(pubHex);
        if (pinnedProfile != null && sessionCaps.getActiveSecurityProfile() < pinnedProfile) {
            closeLink(runtime.linkId);
            notifyError(ErrorCode.CAPABILITY_MISMATCH);
            return;
        }
        if (sessionCaps.getActiveSecurityProfile()
                > (ProtocolConstants.SECURITY_PROFILE_BASELINE_NOISE_XX & 0xFF)) {
            int updatedPin = pinnedProfile == null
                    ? sessionCaps.getActiveSecurityProfile()
                    : Math.max(pinnedProfile, sessionCaps.getActiveSecurityProfile());
            downgradePinnedProfiles.put(pubHex, updatedPin);
        }

        runtime.sessionCapabilities = sessionCaps;
        maybeFinishNegotiation(runtime);
    }

    private void maybeFinishNegotiation(@NonNull LinkRuntime runtime) {
        if (runtime.phase != LinkPhase.NEGOTIATING
                || !runtime.capabilitiesSent
                || runtime.sessionCapabilities == null) {
            return;
        }
        byte[] remotePub = runtime.noise.getRemotePublicKey();
        if (remotePub == null) {
            closeLink(runtime.linkId);
            return;
        }
        cancelFuture(runtime.negotiationTimeoutFuture);
        runtime.negotiationTimeoutFuture = null;
        promoteToEstablished(runtime, remotePub);
        onPostHandshakeEstablished(runtime);
    }

    private void promoteToEstablished(@NonNull LinkRuntime runtime, @NonNull byte[] remotePub) {
        runtime.phase = LinkPhase.ESTABLISHED;
        runtime.remotePublicKeyHex = Hex.encode(remotePub);
        establishedByPubHex.put(runtime.remotePublicKeyHex, runtime.linkId);
        lastPeerHandleByPubHex.put(runtime.remotePublicKeyHex, runtime.peerHandle);
        Contact existing = contactStore.findByPublicKey(remotePub);
        if (existing != null && !existing.isBlocked()) {
            runtime.accepted = true;
        }
        resetIdleTimeout(runtime);
        notifyLinksChanged();
    }

    private boolean consumeLegacyFallbackIfAllowed(@NonNull LinkRuntime runtime) {
        Long expiresAt = legacyFallbackHandles.remove(runtime.peerHandle);
        if (expiresAt == null || clock.currentTimeMillis() > expiresAt) {
            return false;
        }
        return canFallbackToBaseline(runtime.remotePublicKeyHex);
    }

    private boolean canFallbackToBaseline(@Nullable String remotePubHex) {
        if (localCapabilities.getMinSecurityProfile()
                != (ProtocolConstants.SECURITY_PROFILE_BASELINE_NOISE_XX & 0xFF)) {
            return false;
        }
        if (remotePubHex == null) {
            return false;
        }
        Integer pinned = downgradePinnedProfiles.get(remotePubHex);
        return pinned == null
                || pinned <= (ProtocolConstants.SECURITY_PROFILE_BASELINE_NOISE_XX & 0xFF);
    }

    private void handleLegacyFallbackOrFail(
            @NonNull LinkRuntime runtime,
            @NonNull ErrorCode failureError) {
        if (!canFallbackToBaseline(runtime.remotePublicKeyHex)) {
            closeLink(runtime.linkId);
            notifyError(failureError);
            return;
        }
        PeerHandle handle = runtime.peerHandle;
        legacyFallbackHandles.put(handle, clock.currentTimeMillis() + ProtocolConstants.LEGACY_FALLBACK_TTL_MS);
        closeLink(runtime.linkId);
        transport.connect(handle, outcome -> msgExecutor.execute(() -> {
            if (outcome.isFailure()) {
                legacyFallbackHandles.remove(handle);
                notifyError(failureError);
            }
        }));
    }

    private void onPostHandshakeEstablished(@NonNull LinkRuntime runtime) {
        if (runtime.phase != LinkPhase.ESTABLISHED) {
            return;
        }
        byte[] remotePub = runtime.noise.getRemotePublicKey();
        if (remotePub == null) {
            closeLink(runtime.linkId);
            return;
        }

        if (runtime.accepted) {
            sendLocalProfile(runtime);
            notifyAcceptedLinkReady(remotePub, runtime.linkId);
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
                if (remotePub != null && !listeners.isEmpty()) {
                    byte[] pubCopy = Arrays.copyOf(remotePub, remotePub.length);
                    for (Listener l : new ArrayList<>(listeners)) {
                        l.onEncryptedAppFrame(runtime.linkId, pubCopy, frame);
                    }
                }
                break;
            case CAPABILITIES:
                // Duplicate CAPABILITIES frame post-negotiation is a downgrade/renegotiation error.
                closeLink(runtime.linkId);
                notifyError(ErrorCode.FRAME_INVALID);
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
        if (remotePub != null) {
            notifyAcceptedLinkReady(remotePub, runtime.linkId);
        }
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
        sendSealed(runtime, type, plaintextPayload, null);
    }

    private void sendSealed(
            @NonNull LinkRuntime runtime,
            @NonNull FrameType type,
            @NonNull byte[] plaintextPayload,
            @Nullable Callback<Void> callback) {
        Outcome<byte[]> sealed = runtime.noise.sealFrame(type, plaintextPayload);
        if (sealed.isFailure()) {
            closeLink(runtime.linkId);
            if (callback != null) {
                callback.onResult(Outcome.failure(
                        sealed.getError() != null ? sealed.getError() : ErrorCode.CRYPTO_ERROR,
                        sealed.getMessage()));
            }
            return;
        }
        resetIdleTimeout(runtime);
        transport.send(runtime.linkId, sealed.requireValue(), result -> {
            if (result.isFailure()) {
                msgExecutor.execute(() -> closeLink(runtime.linkId));
            }
            if (callback != null) {
                callback.onResult(result);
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
        cancelFuture(runtime.negotiationTimeoutFuture);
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
        if (listeners.isEmpty()) {
            return;
        }
        List<PendingRequest> snapshot =
                Collections.unmodifiableList(new ArrayList<>(pendingRequests.values()));
        for (Listener l : new ArrayList<>(listeners)) {
            l.onPendingRequestsChanged(snapshot);
        }
    }

    private void notifyLinksChanged() {
        if (listeners.isEmpty()) {
            return;
        }
        Map<String, LinkId> snapshot =
                Collections.unmodifiableMap(new LinkedHashMap<>(establishedByPubHex));
        for (Listener l : new ArrayList<>(listeners)) {
            l.onEstablishedLinksChanged(snapshot);
        }
    }

    private void notifyAcceptedLinkReady(@NonNull byte[] remotePub, @NonNull LinkId linkId) {
        if (listeners.isEmpty()) {
            return;
        }
        byte[] pubCopy = Arrays.copyOf(remotePub, remotePub.length);
        for (Listener l : new ArrayList<>(listeners)) {
            l.onAcceptedLinkReady(pubCopy, linkId);
        }
    }

    private void notifyError(@NonNull ErrorCode error) {
        if (listeners.isEmpty()) {
            return;
        }
        for (Listener l : new ArrayList<>(listeners)) {
            l.onConnectionError(error);
        }
    }

    private static void cancelFuture(@Nullable ScheduledFuture<?> future) {
        if (future != null) {
            future.cancel(false);
        }
    }
}
