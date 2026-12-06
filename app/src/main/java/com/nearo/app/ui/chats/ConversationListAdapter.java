package com.nearo.app.ui.chats;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.nearo.app.R;
import com.nearo.app.databinding.ItemConversationBinding;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.ConversationPreview;
import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.MessageDirection;
import com.nearo.app.ui.common.AvatarCatalog;
import com.nearo.app.util.Hex;

import java.text.DateFormat;
import java.util.Date;
import java.util.Objects;

/**
 * Adapter rendering active 1:1 conversations sorted by latest activity ({@code uiux.md} §10.7).
 */
public final class ConversationListAdapter
        extends ListAdapter<ConversationPreview, ConversationListAdapter.ViewHolder> {

    public interface OnConversationClickListener {
        void onConversationClick(@NonNull ConversationPreview preview);
    }

    private static final DiffUtil.ItemCallback<ConversationPreview> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(
                        @NonNull ConversationPreview oldItem,
                        @NonNull ConversationPreview newItem) {
                    return Hex.encode(oldItem.getContact().getPublicKey())
                            .equals(Hex.encode(newItem.getContact().getPublicKey()));
                }

                @Override
                public boolean areContentsTheSame(
                        @NonNull ConversationPreview oldItem,
                        @NonNull ConversationPreview newItem) {
                    Message om = oldItem.getLastMessage();
                    Message nm = newItem.getLastMessage();
                    return oldItem.getContact().getDisplayName()
                            .equals(newItem.getContact().getDisplayName())
                            && oldItem.getContact().getAvatarId()
                            == newItem.getContact().getAvatarId()
                            && oldItem.getConversation().getUnreadCount()
                            == newItem.getConversation().getUnreadCount()
                            && oldItem.getConversation().getLastMessageAt()
                            == newItem.getConversation().getLastMessageAt()
                            && Objects.equals(
                                    om != null ? om.getId() : null,
                                    nm != null ? nm.getId() : null)
                            && Objects.equals(
                                    om != null ? om.getState() : null,
                                    nm != null ? nm.getState() : null)
                            && Objects.equals(
                                    om != null ? om.getBody() : null,
                                    nm != null ? nm.getBody() : null);
                }
            };

    private final OnConversationClickListener listener;

    public ConversationListAdapter(@NonNull OnConversationClickListener listener) {
        super(DIFF_CALLBACK);
        this.listener = Objects.requireNonNull(listener);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemConversationBinding binding = ItemConversationBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(getItem(position), listener);
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {

        private final ItemConversationBinding binding;

        ViewHolder(@NonNull ItemConversationBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(
                @NonNull ConversationPreview preview,
                @NonNull OnConversationClickListener listener) {
            Context ctx = binding.getRoot().getContext();
            Contact contact = preview.getContact();
            binding.chatAvatar.setImageResource(AvatarCatalog.drawableFor(contact.getAvatarId()));
            binding.chatAvatar.setContentDescription(
                    ctx.getString(AvatarCatalog.descriptionFor(contact.getAvatarId())));
            binding.chatContactName.setText(contact.getDisplayName());

            Message last = preview.getLastMessage();
            if (last == null) {
                binding.chatLastMessage.setText(R.string.chat_preview_empty);
                binding.chatTimestamp.setText("");
            } else {
                String prefix = last.getDirection() == MessageDirection.OUT
                        ? stateLabel(ctx, last) + " · "
                        : "";
                binding.chatLastMessage.setText(prefix + last.getBody());
                long ts = preview.getConversation().getLastMessageAt();
                binding.chatTimestamp.setText(ts > 0L
                        ? DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(ts))
                        : "");
            }

            int unread = preview.getConversation().getUnreadCount();
            if (unread > 0) {
                binding.chatUnreadBadge.setVisibility(View.VISIBLE);
                binding.chatUnreadBadge.setText(ctx.getString(R.string.chat_unread_count, unread));
            } else {
                binding.chatUnreadBadge.setVisibility(View.GONE);
            }

            binding.getRoot().setOnClickListener(v -> listener.onConversationClick(preview));
        }

        @NonNull
        private static String stateLabel(@NonNull Context ctx, @NonNull Message msg) {
            switch (msg.getState()) {
                case QUEUED:
                    return ctx.getString(R.string.chat_state_queued);
                case SENDING:
                    return ctx.getString(R.string.chat_state_sending);
                case SENT:
                    return ctx.getString(R.string.chat_state_sent);
                case DELIVERED:
                    return ctx.getString(R.string.chat_state_delivered);
                case FAILED:
                default:
                    return ctx.getString(R.string.chat_state_failed);
            }
        }
    }
}
