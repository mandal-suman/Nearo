package com.nearo.app.data.db.entity;

import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * Room entity for a 1:1 conversation bound to a {@link ContactEntity}.
 */
@Entity(
        tableName = "conversations",
        foreignKeys = @ForeignKey(
                entity = ContactEntity.class,
                parentColumns = "id",
                childColumns = "contact_id",
                onDelete = ForeignKey.CASCADE
        ),
        indices = {@Index(value = {"contact_id"}, unique = true)}
)
public class ConversationEntity {

    @PrimaryKey(autoGenerate = true)
    public long id;

    @ColumnInfo(name = "contact_id")
    public long contactId;

    @ColumnInfo(name = "last_message_at")
    public long lastMessageAt;

    @ColumnInfo(name = "unread_count")
    public int unreadCount;

    public ConversationEntity(long contactId, long lastMessageAt, int unreadCount) {
        this.contactId = contactId;
        this.lastMessageAt = lastMessageAt;
        this.unreadCount = unreadCount;
    }
}
