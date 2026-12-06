package com.nearo.app.domain.model;

import androidx.annotation.NonNull;

import java.util.Objects;

/**
 * Immutable domain model for a persisted message.
 */
public final class Message {

    @NonNull private final String id;
    private final long conversationId;
    @NonNull private final MessageDirection direction;
    private final long seq;
    @NonNull private final String body;
    private final long sentAt;
    private final long receivedAt;
    @NonNull private final MessageState state;
    private final int retryCount;
    private final long nextRetryAt;

    public Message(
            @NonNull String id,
            long conversationId,
            @NonNull MessageDirection direction,
            long seq,
            @NonNull String body,
            long sentAt,
            long receivedAt,
            @NonNull MessageState state,
            int retryCount,
            long nextRetryAt) {
        this.id = Objects.requireNonNull(id);
        this.conversationId = conversationId;
        this.direction = Objects.requireNonNull(direction);
        this.seq = seq;
        this.body = Objects.requireNonNull(body);
        this.sentAt = sentAt;
        this.receivedAt = receivedAt;
        this.state = Objects.requireNonNull(state);
        this.retryCount = retryCount;
        this.nextRetryAt = nextRetryAt;
    }

    @NonNull
    public String getId() {
        return id;
    }

    public long getConversationId() {
        return conversationId;
    }

    @NonNull
    public MessageDirection getDirection() {
        return direction;
    }

    public long getSeq() {
        return seq;
    }

    @NonNull
    public String getBody() {
        return body;
    }

    public long getSentAt() {
        return sentAt;
    }

    public long getReceivedAt() {
        return receivedAt;
    }

    @NonNull
    public MessageState getState() {
        return state;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public long getNextRetryAt() {
        return nextRetryAt;
    }
}
