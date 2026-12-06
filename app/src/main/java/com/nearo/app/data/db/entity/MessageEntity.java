package com.nearo.app.data.db.entity;

import androidx.annotation.NonNull;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

import com.nearo.app.domain.model.MessageDirection;
import com.nearo.app.domain.model.MessageState;

/**
 * Room entity for encrypted-at-rest local messages and outbox items.
 */
@Entity(
        tableName = "messages",
        foreignKeys = @ForeignKey(
                entity = ConversationEntity.class,
                parentColumns = "id",
                childColumns = "conversation_id",
                onDelete = ForeignKey.CASCADE
        ),
        indices = {
                @Index(value = {"conversation_id", "seq"}),
                @Index(value = {"state", "next_retry_at"})
        }
)
public class MessageEntity {

    @PrimaryKey
    @NonNull
    @ColumnInfo(name = "id")
    public String id;

    @ColumnInfo(name = "conversation_id")
    public long conversationId;

    @NonNull
    @ColumnInfo(name = "direction")
    public MessageDirection direction;

    @ColumnInfo(name = "seq")
    public long seq;

    @NonNull
    @ColumnInfo(name = "body")
    public String body;

    @ColumnInfo(name = "sent_at")
    public long sentAt;

    @ColumnInfo(name = "received_at")
    public long receivedAt;

    @NonNull
    @ColumnInfo(name = "state")
    public MessageState state;

    @ColumnInfo(name = "retry_count")
    public int retryCount;

    @ColumnInfo(name = "next_retry_at")
    public long nextRetryAt;

    public MessageEntity(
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
        this.id = id;
        this.conversationId = conversationId;
        this.direction = direction;
        this.seq = seq;
        this.body = body;
        this.sentAt = sentAt;
        this.receivedAt = receivedAt;
        this.state = state;
        this.retryCount = retryCount;
        this.nextRetryAt = nextRetryAt;
    }
}
