package com.nearo.app.data.db.dao;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import com.nearo.app.data.db.entity.ConversationEntity;

import java.util.List;

@Dao
public interface ConversationDao {

    @Query("SELECT * FROM conversations ORDER BY last_message_at DESC")
    @NonNull
    LiveData<List<ConversationEntity>> observeAll();

    @Query("SELECT * FROM conversations ORDER BY last_message_at DESC")
    @NonNull
    List<ConversationEntity> getAllSync();

    @Query("SELECT * FROM conversations WHERE contact_id = :contactId LIMIT 1")
    @Nullable
    ConversationEntity findByContactId(long contactId);

    @Insert(onConflict = OnConflictStrategy.ABORT)
    long insert(@NonNull ConversationEntity conversation);

    @Query("UPDATE conversations SET last_message_at = :lastMessageAt, unread_count = unread_count + 1 WHERE id = :conversationId")
    void recordIncomingMessage(long conversationId, long lastMessageAt);

    @Query("UPDATE conversations SET last_message_at = :lastMessageAt WHERE id = :conversationId")
    void updateLastMessageAt(long conversationId, long lastMessageAt);

    @Query("UPDATE conversations SET unread_count = 0 WHERE id = :conversationId")
    void clearUnread(long conversationId);

    @Query("DELETE FROM conversations WHERE id = :conversationId")
    void deleteById(long conversationId);

    @Query("DELETE FROM conversations")
    void deleteAll();
}
