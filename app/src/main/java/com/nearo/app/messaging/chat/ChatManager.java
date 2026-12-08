package com.nearo.app.messaging.chat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.MessageDirection;
import com.nearo.app.domain.model.MessageState;
import com.nearo.app.messaging.frame.Frame;
import com.nearo.app.messaging.frame.FramePayloads;
import com.nearo.app.messaging.frame.FrameType;
import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.messaging.outbox.RetryPolicy;
import com.nearo.app.messaging.session.ConnectionSessionManager;
import com.nearo.app.messaging.session.ContactStore;
import com.nearo.app.transport.Callback;
import com.nearo.app.transport.LinkId;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Hex;
import com.nearo.app.util.Outcome;
import com.nearo.app.util.Sanitizer;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Coordinates encrypted 1:1 {@code MESSAGE} and {@code ACK} exchange over established
 * {@link ConnectionSessionManager} sessions, enforcing per-sender replay windows and truthful
 * monotonic delivery states on {@code msgExecutor}.
 */
public final class ChatManager {

    public interface OutboxHook {
        void onOutboxActivity(@NonNull byte[] peerPublicKey, long nextCheckAtMs);
    }

    private final ConnectionSessionManager sessionManager;
    private final ContactStore contactStore;
    private final MessageStore messageStore;
    private final ScheduledExecutorService msgExecutor;
    private final Clock clock;
    private final RetryPolicy retryPolicy;
    private final SecureRandom random = new SecureRandom();

    private final Map<String, ReplayWindow> replayWindowsByPubHex = new HashMap<>();
    @Nullable private OutboxHook outboxHook;

    private int rejectedDuplicateCount = 0;
    private int rejectedOutOfWindowCount = 0;
    private int rejectedMalformedCount = 0;

    private final ConnectionSessionManager.Listener sessionListener =
            new ConnectionSessionManager.Listener() {
                @Override
                public void onPendingRequestsChanged(
                        @NonNull List<com.nearo.app.domain.model.PendingRequest> requests) {
                }

                @Override
                public void onEstablishedLinksChanged(
                        @NonNull Map<String, LinkId> establishedByPublicKeyHex) {
                }

                @Override
                public void onConnectionError(@NonNull ErrorCode error) {
                }

                @Override
                public void onEncryptedAppFrame(
                        @NonNull LinkId linkId,
                        @NonNull byte[] peerPublicKey,
                        @NonNull Frame frame) {
                    if (frame.getType() == FrameType.MESSAGE) {
                        handleInboundMessage(peerPublicKey, frame.getPayload());
                    } else if (frame.getType() == FrameType.ACK) {
                        handleInboundAck(peerPublicKey, frame.getPayload());
                    }
                }
            };

    public ChatManager(
            @NonNull ConnectionSessionManager sessionManager,
            @NonNull ContactStore contactStore,
            @NonNull MessageStore messageStore,
            @NonNull ScheduledExecutorService msgExecutor,
            @NonNull Clock clock) {
        this(sessionManager, contactStore, messageStore, msgExecutor, clock, RetryPolicy.noAutoRetry());
    }

    public ChatManager(
            @NonNull ConnectionSessionManager sessionManager,
            @NonNull ContactStore contactStore,
            @NonNull MessageStore messageStore,
            @NonNull ScheduledExecutorService msgExecutor,
            @NonNull Clock clock,
            @NonNull RetryPolicy retryPolicy) {
        this.sessionManager = Objects.requireNonNull(sessionManager);
        this.contactStore = Objects.requireNonNull(contactStore);
        this.messageStore = Objects.requireNonNull(messageStore);
        this.msgExecutor = Objects.requireNonNull(msgExecutor);
        this.clock = Objects.requireNonNull(clock);
        this.retryPolicy = Objects.requireNonNull(retryPolicy);
        this.sessionManager.addListener(sessionListener);
    }

    public void setOutboxHook(@Nullable OutboxHook outboxHook) {
        msgExecutor.execute(() -> this.outboxHook = outboxHook);
    }

    public void clearReplayWindows() {
        msgExecutor.execute(() -> {
            replayWindowsByPubHex.clear();
            rejectedDuplicateCount = 0;
            rejectedOutOfWindowCount = 0;
            rejectedMalformedCount = 0;
        });
    }

    public void shutdown() {
        sessionManager.removeListener(sessionListener);
    }

    /**
     * Validates, persists, and (if a direct session is active) sends a text message to
     * {@code peerPublicKey}. If offline, stores locally as {@link MessageState#QUEUED}.
     */
    public void sendMessage(
            @NonNull byte[] peerPublicKey,
            @NonNull String rawBody,
            @Nullable Callback<Message> callback) {
        Objects.requireNonNull(peerPublicKey);
        Objects.requireNonNull(rawBody);
        byte[] keyCopy = Arrays.copyOf(peerPublicKey, peerPublicKey.length);
        msgExecutor.execute(() -> {
            if (keyCopy.length != ProtocolConstants.PUBLIC_KEY_BYTES) {
                deliverCallback(callback, Outcome.failure(ErrorCode.INVALID_INPUT, "invalid_key"));
                return;
            }
            Contact contact = contactStore.findByPublicKey(keyCopy);
            if (contact == null || contact.isBlocked()) {
                deliverCallback(callback, Outcome.failure(ErrorCode.PEER_BLOCKED, "peer_unavailable"));
                return;
            }
            String cleanBody = Sanitizer.sanitizeMessage(rawBody);
            if (cleanBody.isEmpty()) {
                deliverCallback(callback, Outcome.failure(ErrorCode.INVALID_INPUT, "empty_message"));
                return;
            }

            byte[] messageId = new byte[ProtocolConstants.MESSAGE_ID_BYTES];
            random.nextBytes(messageId);
            String msgIdHex = Hex.encode(messageId);
            long seq = messageStore.allocateNextOutgoingSeq(keyCopy);
            long now = clock.currentTimeMillis();

            Message queued = new Message(
                    msgIdHex,
                    0L,
                    MessageDirection.OUT,
                    seq,
                    cleanBody,
                    now,
                    now,
                    MessageState.QUEUED,
                    0,
                    0L);

            Outcome<byte[]> wirePayload = FramePayloads.encodeMessage(
                    new FramePayloads.Message(messageId, seq, now, cleanBody));
            if (wirePayload.isFailure()) {
                deliverCallback(callback, Outcome.failure(
                        wirePayload.getError() != null
                                ? wirePayload.getError()
                                : ErrorCode.INVALID_INPUT,
                        wirePayload.getMessage()));
                return;
            }

            messageStore.saveOutgoingMessage(keyCopy, queued);
            if (!sessionManager.isAcceptedLinkActive(keyCopy)) {
                if (outboxHook != null) {
                    outboxHook.onOutboxActivity(keyCopy, now);
                }
                deliverCallback(callback, Outcome.success(queued));
                return;
            }

            transmitEncodedMessage(keyCopy, queued, wirePayload.requireValue(), false, callback);
        });
    }

    /**
     * Retries sending an un-delivered outgoing message ({@code FAILED}, {@code QUEUED}, or
     * un-acknowledged {@code SENT}) over an active accepted link using the same ID and sequence.
     */
    public void retryMessage(
            @NonNull byte[] peerPublicKey,
            @NonNull String messageIdHex,
            @Nullable Callback<Message> callback) {
        resendInternal(peerPublicKey, messageIdHex, true, callback);
    }

    /**
     * Transmits an existing un-delivered outgoing message as part of persisted outbox flush or
     * scheduled backoff retry, preserving its {@code id}, {@code seq}, and retry counter.
     */
    public void resendExistingMessage(
            @NonNull byte[] peerPublicKey,
            @NonNull String messageIdHex,
            @Nullable Callback<Message> callback) {
        resendInternal(peerPublicKey, messageIdHex, false, callback);
    }

    private void resendInternal(
            @NonNull byte[] peerPublicKey,
            @NonNull String messageIdHex,
            boolean resetRetries,
            @Nullable Callback<Message> callback) {
        Objects.requireNonNull(peerPublicKey);
        Objects.requireNonNull(messageIdHex);
        byte[] keyCopy = Arrays.copyOf(peerPublicKey, peerPublicKey.length);
        msgExecutor.execute(() -> {
            Contact contact = contactStore.findByPublicKey(keyCopy);
            if (contact == null || contact.isBlocked()) {
                deliverCallback(callback, Outcome.failure(ErrorCode.PEER_BLOCKED, "peer_unavailable"));
                return;
            }
            Message existing = messageStore.findMessageForPeer(keyCopy, messageIdHex);
            if (existing == null || existing.getDirection() != MessageDirection.OUT) {
                deliverCallback(callback, Outcome.failure(ErrorCode.INVALID_INPUT, "missing_message"));
                return;
            }
            if (existing.getState() == MessageState.DELIVERED) {
                deliverCallback(callback, Outcome.success(existing));
                return;
            }
            if (!sessionManager.isAcceptedLinkActive(keyCopy)) {
                deliverCallback(callback, Outcome.failure(ErrorCode.LINK_CLOSED, "not_connected"));
                return;
            }
            byte[] idBytes = Hex.decodeOrNull(messageIdHex);
            if (idBytes == null || idBytes.length != ProtocolConstants.MESSAGE_ID_BYTES) {
                deliverCallback(callback, Outcome.failure(ErrorCode.INVALID_INPUT, "bad_message_id"));
                return;
            }
            Outcome<byte[]> wirePayload = FramePayloads.encodeMessage(
                    new FramePayloads.Message(
                            idBytes,
                            existing.getSeq(),
                            existing.getSentAt(),
                            existing.getBody()));
            if (wirePayload.isFailure()) {
                deliverCallback(callback, Outcome.failure(ErrorCode.INVALID_INPUT, "encode_failed"));
                return;
            }
            transmitEncodedMessage(keyCopy, existing, wirePayload.requireValue(), resetRetries, callback);
        });
    }

    public int getRejectedDuplicateCount() {
        return rejectedDuplicateCount;
    }

    public int getRejectedOutOfWindowCount() {
        return rejectedOutOfWindowCount;
    }

    public int getRejectedMalformedCount() {
        return rejectedMalformedCount;
    }

    private void transmitEncodedMessage(
            @NonNull byte[] keyCopy,
            @NonNull Message msg,
            @NonNull byte[] wirePayload,
            boolean resetRetries,
            @Nullable Callback<Message> callback) {
        int currentRetries = resetRetries ? 0 : msg.getRetryCount();
        messageStore.updateOutgoingDelivery(
                keyCopy, msg.getId(), MessageState.SENDING, currentRetries, 0L);
        sessionManager.sendEncryptedFrame(keyCopy, FrameType.MESSAGE, wirePayload, result ->
                msgExecutor.execute(() -> {
                    if (result.isSuccess()) {
                        long now = clock.currentTimeMillis();
                        long ackDeadline = retryPolicy.ackDeadline(now);
                        messageStore.updateOutgoingDelivery(
                                keyCopy, msg.getId(), MessageState.SENT, currentRetries, ackDeadline);
                        if (ackDeadline > 0L && outboxHook != null) {
                            outboxHook.onOutboxActivity(keyCopy, ackDeadline);
                        }
                        Message latest = messageStore.findMessageForPeer(keyCopy, msg.getId());
                        deliverCallback(callback, Outcome.success(latest != null ? latest : msg));
                    } else {
                        if (retryPolicy.canRetry(currentRetries)) {
                            int nextCount = currentRetries + 1;
                            long nextRetryAt = retryPolicy.nextRetryAt(
                                    currentRetries, clock.currentTimeMillis());
                            messageStore.updateOutgoingDelivery(
                                    keyCopy, msg.getId(), MessageState.QUEUED, nextCount, nextRetryAt);
                            if (outboxHook != null) {
                                outboxHook.onOutboxActivity(keyCopy, nextRetryAt);
                            }
                        } else {
                            messageStore.updateOutgoingDelivery(
                                    keyCopy, msg.getId(), MessageState.FAILED, currentRetries, 0L);
                        }
                        deliverCallback(callback, Outcome.failure(
                                result.getError() != null
                                        ? result.getError()
                                        : ErrorCode.LINK_CLOSED,
                                result.getMessage()));
                    }
                }));
    }

    private void handleInboundMessage(@NonNull byte[] peerPublicKey, @NonNull byte[] payload) {
        if (contactStore.isBlocked(peerPublicKey)
                || contactStore.findByPublicKey(peerPublicKey) == null) {
            return;
        }
        Outcome<FramePayloads.Message> decoded = FramePayloads.decodeMessage(payload);
        if (decoded.isFailure()) {
            rejectedMalformedCount++;
            return;
        }
        FramePayloads.Message msg = decoded.requireValue();
        String msgIdHex = Hex.encode(msg.getMessageId());

        Message already = messageStore.findMessageForPeer(peerPublicKey, msgIdHex);
        if (already != null) {
            rejectedDuplicateCount++;
            if (already.getDirection() == MessageDirection.IN
                    && already.getSeq() == msg.getSeq()) {
                sendAck(peerPublicKey, msg.getMessageId());
            }
            return;
        }
        // Reject messageId reuse across conversations as well.
        if (messageStore.findMessage(msgIdHex) != null) {
            rejectedDuplicateCount++;
            return;
        }

        ReplayWindow window = getOrCreateWindow(peerPublicKey);
        ReplayWindow.Acceptance acc = window.tryAccept(msg.getSeq());
        if (acc == ReplayWindow.Acceptance.DUPLICATE) {
            rejectedDuplicateCount++;
            return;
        }
        if (acc != ReplayWindow.Acceptance.ACCEPTED) {
            rejectedOutOfWindowCount++;
            return;
        }

        long now = clock.currentTimeMillis();
        boolean incrementUnread = !messageStore.isConversationActive(peerPublicKey);
        Message inbound = new Message(
                msgIdHex,
                0L,
                MessageDirection.IN,
                msg.getSeq(),
                msg.getBody(),
                msg.getTimestampMs(),
                now,
                MessageState.DELIVERED,
                0,
                0L);
        if (messageStore.saveIncomingMessage(peerPublicKey, inbound, incrementUnread)) {
            sendAck(peerPublicKey, msg.getMessageId());
        }
    }

    private void handleInboundAck(@NonNull byte[] peerPublicKey, @NonNull byte[] payload) {
        if (contactStore.isBlocked(peerPublicKey)) {
            return;
        }
        Outcome<FramePayloads.Ack> decoded = FramePayloads.decodeAck(payload);
        if (decoded.isFailure()) {
            rejectedMalformedCount++;
            return;
        }
        FramePayloads.Ack ack = decoded.requireValue();
        if (ack.getStatus() != ProtocolConstants.ACK_STATUS_RECEIVED) {
            return;
        }
        String msgIdHex = Hex.encode(ack.getMessageId());
        Message existing = messageStore.findMessageForPeer(peerPublicKey, msgIdHex);
        if (existing != null && existing.getDirection() == MessageDirection.OUT) {
            messageStore.updateOutgoingState(peerPublicKey, msgIdHex, MessageState.DELIVERED);
        }
    }

    private void sendAck(@NonNull byte[] peerPublicKey, @NonNull byte[] messageId) {
        byte[] ackPayload = FramePayloads.encodeAck(
                new FramePayloads.Ack(messageId, ProtocolConstants.ACK_STATUS_RECEIVED));
        sessionManager.sendEncryptedFrame(peerPublicKey, FrameType.ACK, ackPayload, r -> {
        });
    }

    @NonNull
    private ReplayWindow getOrCreateWindow(@NonNull byte[] peerPublicKey) {
        String pubHex = Hex.encode(peerPublicKey);
        ReplayWindow existing = replayWindowsByPubHex.get(pubHex);
        if (existing != null) {
            return existing;
        }
        long seededMax = messageStore.getMaxInboundSeq(peerPublicKey);
        ReplayWindow created = new ReplayWindow(seededMax);
        replayWindowsByPubHex.put(pubHex, created);
        return created;
    }

    private static <T> void deliverCallback(
            @Nullable Callback<T> callback,
            @NonNull Outcome<T> outcome) {
        if (callback != null) {
            callback.onResult(outcome);
        }
    }
}
