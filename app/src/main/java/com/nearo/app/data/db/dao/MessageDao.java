package com.nearo.app.data.db.dao;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import com.nearo.app.data.db.entity.MessageEntity;
import com.nearo.app.domain.model.MessageState;

import java.util.List;

@Dao
public interface MessageDao {

    @Query("SELECT * FROM messages WHERE conversation_id = :conversationId ORDER BY seq ASC")
    @NonNull
    LiveData<List<MessageEntity>> observeForConversation(long conversationId);

    @Query("SELECT * FROM messages WHERE conversation_id = :conversationId ORDER BY received_at ASC, seq ASC")
    @NonNull
    List<MessageEntity> getForConversationSync(long conversationId);

    @Query("SELECT * FROM messages WHERE conversation_id = :conversationId ORDER BY received_at DESC, seq DESC LIMIT 1")
    @androidx.annotation.Nullable
    MessageEntity getLatestForConversationSync(long conversationId);

    @Query("SELECT * FROM messages WHERE id = :messageId LIMIT 1")
    @androidx.annotation.Nullable
    MessageEntity findByIdSync(@NonNull String messageId);

    @Query("SELECT COUNT(*) FROM messages WHERE id = :messageId")
    int countById(@NonNull String messageId);

    @Query("SELECT COALESCE(MAX(seq), 0) FROM messages WHERE conversation_id = :conversationId AND direction = 'OUT'")
    long getMaxOutgoingSeq(long conversationId);

    @Query("SELECT COALESCE(MAX(seq), 0) FROM messages WHERE conversation_id = :conversationId AND direction = 'IN'")
    long getMaxIncomingSeq(long conversationId);

    @Query("SELECT * FROM messages WHERE state IN ('QUEUED', 'SENDING') AND next_retry_at <= :nowMs ORDER BY seq ASC")
    @NonNull
    List<MessageEntity> findDueForRetry(long nowMs);

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    long insert(@NonNull MessageEntity message);

    @Query("UPDATE messages SET state = :state, retry_count = :retryCount, next_retry_at = :nextRetryAt WHERE id = :messageId")
    void updateDeliveryState(
            @NonNull String messageId,
            @NonNull MessageState state,
            int retryCount,
            long nextRetryAt);

    @Query("DELETE FROM messages WHERE conversation_id = :conversationId")
    void deleteForConversation(long conversationId);

    @Query("DELETE FROM messages")
    void deleteAll();
}
