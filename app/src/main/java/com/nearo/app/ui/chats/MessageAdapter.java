package com.nearo.app.ui.chats;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.nearo.app.R;
import com.nearo.app.databinding.ItemMessageInBinding;
import com.nearo.app.databinding.ItemMessageOutBinding;
import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.MessageDirection;
import com.nearo.app.domain.model.MessageState;

import java.text.DateFormat;
import java.util.Date;
import java.util.Objects;

/**
 * Monochrome chronological message adapter supporting alignment-based sent/received bubbles and
 * truthful delivery state labels ({@code uiux.md} §10.8).
 */
public final class MessageAdapter extends ListAdapter<Message, RecyclerView.ViewHolder> {

    public interface OnRetryClickListener {
        void onRetryClick(@NonNull Message message);
    }

    private static final int VIEW_TYPE_IN = 1;
    private static final int VIEW_TYPE_OUT = 2;

    private static final DiffUtil.ItemCallback<Message> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(
                        @NonNull Message oldItem,
                        @NonNull Message newItem) {
                    return oldItem.getId().equals(newItem.getId());
                }

                @Override
                public boolean areContentsTheSame(
                        @NonNull Message oldItem,
                        @NonNull Message newItem) {
                    return Objects.equals(oldItem.getState(), newItem.getState())
                            && oldItem.getSeq() == newItem.getSeq()
                            && oldItem.getReceivedAt() == newItem.getReceivedAt()
                            && oldItem.getBody().equals(newItem.getBody());
                }
            };

    private final OnRetryClickListener retryListener;

    public MessageAdapter(@NonNull OnRetryClickListener retryListener) {
        super(DIFF_CALLBACK);
        this.retryListener = Objects.requireNonNull(retryListener);
    }

    @Override
    public int getItemViewType(int position) {
        return getItem(position).getDirection() == MessageDirection.OUT
                ? VIEW_TYPE_OUT
                : VIEW_TYPE_IN;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == VIEW_TYPE_OUT) {
            return new OutViewHolder(ItemMessageOutBinding.inflate(inflater, parent, false));
        }
        return new InViewHolder(ItemMessageInBinding.inflate(inflater, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Message msg = getItem(position);
        if (holder instanceof OutViewHolder) {
            ((OutViewHolder) holder).bind(msg, retryListener);
        } else if (holder instanceof InViewHolder) {
            ((InViewHolder) holder).bind(msg);
        }
    }

    private static String formatShortTime(long epochMs) {
        if (epochMs <= 0L) {
            return "";
        }
        return DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(epochMs));
    }

    static final class InViewHolder extends RecyclerView.ViewHolder {

        private final ItemMessageInBinding binding;

        InViewHolder(@NonNull ItemMessageInBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(@NonNull Message msg) {
            binding.messageBody.setText(msg.getBody());
            binding.messageMeta.setText(formatShortTime(msg.getReceivedAt()));
        }
    }

    static final class OutViewHolder extends RecyclerView.ViewHolder {

        private final ItemMessageOutBinding binding;

        OutViewHolder(@NonNull ItemMessageOutBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(@NonNull Message msg, @NonNull OnRetryClickListener retryListener) {
            Context ctx = binding.getRoot().getContext();
            binding.messageBody.setText(msg.getBody());

            String time = formatShortTime(msg.getReceivedAt());
            String state = stateText(ctx, msg.getState());
            binding.messageMeta.setText(time.isEmpty() ? state : (time + " · " + state));

            boolean canRetry = msg.getState() == MessageState.FAILED
                    || msg.getState() == MessageState.QUEUED;
            binding.messageMeta.setOnClickListener(
                    canRetry ? v -> retryListener.onRetryClick(msg) : null);
        }

        @NonNull
        private static String stateText(@NonNull Context ctx, @NonNull MessageState state) {
            switch (state) {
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
