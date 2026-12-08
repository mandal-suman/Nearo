package com.nearo.app.messaging.outbox;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.MessageState;
import com.nearo.app.domain.model.PendingRequest;
import com.nearo.app.messaging.chat.ChatManager;
import com.nearo.app.messaging.chat.MessageStore;
import com.nearo.app.messaging.session.ConnectionSessionManager;
import com.nearo.app.transport.LinkId;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Hex;
import com.nearo.app.util.NLog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Coordinates the persisted message outbox on {@code msgExecutor}:
 * <ul>
 *   <li>Reconciles interrupted {@code SENDING} messages across process restarts.</li>
 *   <li>Flushes pending outgoing messages strictly in ascending {@code seq} order when an
 *       accepted encrypted link becomes ready.</li>
 *   <li>Schedules exponential backoff retries and auto-reconnect attempts via {@link RetryPolicy},
 *       transitioning exhausted messages to {@link MessageState#FAILED} for manual retry.</li>
 * </ul>
 */
public final class OutboxManager {

    private static final String TAG = "OutboxMgr";

    private final ChatManager chatManager;
    private final ConnectionSessionManager sessionManager;
    private final MessageStore messageStore;
    private final RetryPolicy retryPolicy;
    private final ScheduledExecutorService msgExecutor;
    private final Clock clock;

    private final Set<String> flushingPeers = new HashSet<>();
    @Nullable private ScheduledFuture<?> retryFuture;

    private final ConnectionSessionManager.Listener sessionListener =
            new ConnectionSessionManager.Listener() {
                @Override
                public void onPendingRequestsChanged(@NonNull List<PendingRequest> requests) {
                }

                @Override
                public void onEstablishedLinksChanged(
                        @NonNull Map<String, LinkId> establishedByPublicKeyHex) {
                    rescheduleTimer();
                }

                @Override
                public void onConnectionError(@NonNull ErrorCode error) {
                }

                @Override
                public void onAcceptedLinkReady(
                        @NonNull byte[] peerPublicKey,
                        @NonNull LinkId linkId) {
                    flushPeerOutbox(peerPublicKey, true);
                }
            };

    public OutboxManager(
            @NonNull ChatManager chatManager,
            @NonNull ConnectionSessionManager sessionManager,
            @NonNull MessageStore messageStore,
            @NonNull RetryPolicy retryPolicy,
            @NonNull ScheduledExecutorService msgExecutor,
            @NonNull Clock clock) {
        this.chatManager = Objects.requireNonNull(chatManager);
        this.sessionManager = Objects.requireNonNull(sessionManager);
        this.messageStore = Objects.requireNonNull(messageStore);
        this.retryPolicy = Objects.requireNonNull(retryPolicy);
        this.msgExecutor = Objects.requireNonNull(msgExecutor);
        this.clock = Objects.requireNonNull(clock);
        this.sessionManager.addListener(sessionListener);
        this.chatManager.setOutboxHook((peerPublicKey, nextCheckAtMs) -> rescheduleTimer());
    }

    /**
     * Reconciles any interrupted {@code SENDING} messages from a prior process and arms the
     * retry scheduler.
     */
    public void start() {
        msgExecutor.execute(() -> {
            messageStore.reconcileInterruptedSending();
            rescheduleTimer();
        });
    }

    /**
     * Triggers an immediate outbox sweep on {@code msgExecutor} (useful after environment changes
     * or in deterministic {@link Clock} tests).
     */
    public void triggerRetrySweep() {
        msgExecutor.execute(this::processDueRetries);
    }

    public void clear() {
        msgExecutor.execute(() -> {
            if (retryFuture != null) {
                retryFuture.cancel(false);
                retryFuture = null;
            }
            flushingPeers.clear();
        });
    }

    public void shutdown() {
        clear();
        sessionManager.removeListener(sessionListener);
        chatManager.setOutboxHook(null);
    }

    private void flushPeerOutbox(@NonNull byte[] peerPublicKey, boolean includeAllPendingOnReconnect) {
        String pubHex = Hex.encode(peerPublicKey);
        if (flushingPeers.contains(pubHex) || !sessionManager.isAcceptedLinkActive(peerPublicKey)) {
            return;
        }
        List<Message> allPending = messageStore.getPendingOutgoingForPeer(peerPublicKey);
        long now = clock.currentTimeMillis();
        List<Message> toFlush = new ArrayList<>();
        for (Message m : allPending) {
            if (includeAllPendingOnReconnect) {
                // On a newly established link, flush all QUEUED/SENDING and any un-ACKed SENT.
                toFlush.add(m);
            } else if (m.getState() == MessageState.QUEUED && m.getNextRetryAt() <= now) {
                toFlush.add(m);
            } else if (m.getState() == MessageState.SENT
                    && m.getNextRetryAt() > 0L
                    && m.getNextRetryAt() <= now) {
                if (retryPolicy.canRetry(m.getRetryCount())) {
                    toFlush.add(m);
                } else {
                    messageStore.updateOutgoingDelivery(
                            peerPublicKey, m.getId(), MessageState.FAILED, m.getRetryCount(), 0L);
                }
            }
        }
        if (toFlush.isEmpty()) {
            rescheduleTimer();
            return;
        }
        flushingPeers.add(pubHex);
        flushSequentially(peerPublicKey, pubHex, toFlush, 0);
    }

    private void flushSequentially(
            @NonNull byte[] peerPublicKey,
            @NonNull String pubHex,
            @NonNull List<Message> batch,
            int index) {
        if (index >= batch.size() || !sessionManager.isAcceptedLinkActive(peerPublicKey)) {
            flushingPeers.remove(pubHex);
            rescheduleTimer();
            return;
        }
        Message current = batch.get(index);
        Message latest = messageStore.findMessageForPeer(peerPublicKey, current.getId());
        if (latest == null || latest.getState() == MessageState.DELIVERED) {
            flushSequentially(peerPublicKey, pubHex, batch, index + 1);
            return;
        }
        if (latest.getState() == MessageState.SENT && !retryPolicy.canRetry(latest.getRetryCount())) {
            messageStore.updateOutgoingDelivery(
                    peerPublicKey, latest.getId(), MessageState.FAILED, latest.getRetryCount(), 0L);
            flushSequentially(peerPublicKey, pubHex, batch, index + 1);
            return;
        }

        // If re-sending an un-acknowledged SENT message due to ACK timeout, bump retry count.
        if (latest.getState() == MessageState.SENT && latest.getNextRetryAt() > 0L
                && latest.getNextRetryAt() <= clock.currentTimeMillis()) {
            messageStore.updateOutgoingDelivery(
                    peerPublicKey,
                    latest.getId(),
                    MessageState.QUEUED,
                    latest.getRetryCount() + 1,
                    0L);
        }

        chatManager.resendExistingMessage(peerPublicKey, current.getId(), outcome ->
                msgExecutor.execute(() -> {
                    if (outcome.isSuccess()) {
                        flushSequentially(peerPublicKey, pubHex, batch, index + 1);
                    } else {
                        // Stop flushing this peer to preserve seq ordering until link recovers.
                        flushingPeers.remove(pubHex);
                        rescheduleTimer();
                    }
                }));
    }

    private void processDueRetries() {
        retryFuture = null;
        long now = clock.currentTimeMillis();
        List<byte[]> peers = messageStore.getPeersWithPendingOutgoing();
        for (byte[] peerKey : peers) {
            if (sessionManager.isAcceptedLinkActive(peerKey)) {
                flushPeerOutbox(peerKey, false);
                continue;
            }
            if (!retryPolicy.isAutoRetryEnabled() || !sessionManager.hasReconnectHandle(peerKey)) {
                continue;
            }
            List<Message> pending = messageStore.getPendingOutgoingForPeer(peerKey);
            boolean hasDueRetryable = false;
            for (Message m : pending) {
                if ((m.getState() == MessageState.QUEUED || m.getState() == MessageState.SENT)
                        && m.getNextRetryAt() <= now) {
                    if (retryPolicy.canRetry(m.getRetryCount())) {
                        hasDueRetryable = true;
                        break;
                    } else {
                        messageStore.updateOutgoingDelivery(
                                peerKey, m.getId(), MessageState.FAILED, m.getRetryCount(), 0L);
                    }
                }
            }
            if (hasDueRetryable) {
                sessionManager.reconnectPeer(peerKey, outcome -> msgExecutor.execute(() -> {
                    if (outcome.isFailure()) {
                        ErrorCode err = outcome.getError();
                        if (err != ErrorCode.RATE_LIMITED) {
                            onReconnectAttemptFailed(peerKey);
                        }
                        rescheduleTimer();
                    }
                }));
            }
        }
        rescheduleTimer();
    }

    private void onReconnectAttemptFailed(@NonNull byte[] peerKey) {
        long now = clock.currentTimeMillis();
        List<Message> pending = messageStore.getPendingOutgoingForPeer(peerKey);
        for (Message m : pending) {
            if ((m.getState() == MessageState.QUEUED || m.getState() == MessageState.SENT)
                    && m.getNextRetryAt() <= now) {
                int currentRetries = m.getRetryCount();
                if (retryPolicy.canRetry(currentRetries)) {
                    int nextCount = currentRetries + 1;
                    long nextAt = retryPolicy.nextRetryAt(currentRetries, now);
                    messageStore.updateOutgoingDelivery(
                            peerKey, m.getId(), MessageState.QUEUED, nextCount, nextAt);
                } else {
                    NLog.w(TAG, "Outbox retry cap reached; marking message failed");
                    messageStore.updateOutgoingDelivery(
                            peerKey, m.getId(), MessageState.FAILED, currentRetries, 0L);
                }
            }
        }
    }

    private void rescheduleTimer() {
        if (retryFuture != null) {
            retryFuture.cancel(false);
            retryFuture = null;
        }
        long now = clock.currentTimeMillis();
        long earliestAt = Long.MAX_VALUE;
        for (byte[] peerKey : messageStore.getPeersWithPendingOutgoing()) {
            boolean linkActive = sessionManager.isAcceptedLinkActive(peerKey);
            boolean canReconnect = retryPolicy.isAutoRetryEnabled()
                    && sessionManager.hasReconnectHandle(peerKey);
            if (!linkActive && !canReconnect) {
                continue;
            }
            for (Message m : messageStore.getPendingOutgoingForPeer(peerKey)) {
                if (m.getState() == MessageState.QUEUED) {
                    earliestAt = Math.min(earliestAt, m.getNextRetryAt());
                } else if (m.getState() == MessageState.SENT && m.getNextRetryAt() > 0L) {
                    earliestAt = Math.min(earliestAt, m.getNextRetryAt());
                }
            }
        }
        if (earliestAt == Long.MAX_VALUE) {
            return;
        }
        long delayMs = Math.max(0L, earliestAt - now);
        retryFuture = msgExecutor.schedule(this::processDueRetries, delayMs, TimeUnit.MILLISECONDS);
    }
}
