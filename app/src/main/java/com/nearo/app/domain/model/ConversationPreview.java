package com.nearo.app.domain.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * Immutable summary combining a {@link Conversation}, its {@link Contact}, and its most recent
 * {@link Message} (if any) for the Chats list.
 */
public final class ConversationPreview {

    @NonNull private final Conversation conversation;
    @NonNull private final Contact contact;
    @Nullable private final Message lastMessage;

    public ConversationPreview(
            @NonNull Conversation conversation,
            @NonNull Contact contact,
            @Nullable Message lastMessage) {
        this.conversation = Objects.requireNonNull(conversation);
        this.contact = Objects.requireNonNull(contact);
        this.lastMessage = lastMessage;
    }

    @NonNull
    public Conversation getConversation() {
        return conversation;
    }

    @NonNull
    public Contact getContact() {
        return contact;
    }

    @Nullable
    public Message getLastMessage() {
        return lastMessage;
    }
}
