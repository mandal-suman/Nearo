package com.nearo.app.domain.model;

/**
 * Immutable domain model for a 1:1 conversation with a {@link Contact}.
 */
public final class Conversation {

    private final long id;
    private final long contactId;
    private final long lastMessageAt;
    private final int unreadCount;

    public Conversation(long id, long contactId, long lastMessageAt, int unreadCount) {
        this.id = id;
        this.contactId = contactId;
        this.lastMessageAt = lastMessageAt;
        this.unreadCount = unreadCount;
    }

    public long getId() {
        return id;
    }

    public long getContactId() {
        return contactId;
    }

    public long getLastMessageAt() {
        return lastMessageAt;
    }

    public int getUnreadCount() {
        return unreadCount;
    }
}
