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
import com.nearo.app.shield.NearoShieldEngine;
import com.nearo.app.shield.ShieldAction;
import com.nearo.app.shield.ShieldCategory;
import com.nearo.app.shield.ShieldDecision;
import com.nearo.app.shield.ShieldPolicy;

import java.text.DateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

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
    private final Set<String> revealedMessageIds = new HashSet<>();
    @NonNull private ShieldPolicy shieldPolicy = ShieldPolicy.disabled();

    public MessageAdapter(@NonNull OnRetryClickListener retryListener) {
        super(DIFF_CALLBACK);
        this.retryListener = Objects.requireNonNull(retryListener);
    }

    public void setShieldPolicy(@NonNull ShieldPolicy policy) {
        Objects.requireNonNull(policy);
        if (samePolicy(this.shieldPolicy, policy)) {
            return;
        }
        this.shieldPolicy = policy;
        if (!policy.isEnabled()) {
            revealedMessageIds.clear();
        }
        notifyDataSetChanged();
    }

    private static boolean samePolicy(@NonNull ShieldPolicy a, @NonNull ShieldPolicy b) {
        return a.isEnabled() == b.isEnabled()
                && a.getThreatAction() == b.getThreatAction()
                && a.getHateAction() == b.getHateAction()
                && a.getHarassmentAction() == b.getHarassmentAction()
                && a.getProfanityAction() == b.getProfanityAction();
    }

    static int shieldCategoryLabelRes(@NonNull ShieldCategory category) {
        switch (category) {
            case THREAT:
                return R.string.shield_category_threat;
            case HARASSMENT:
                return R.string.shield_category_harassment;
            case HATE_RELIGION:
                return R.string.shield_category_hate_religion;
            case HATE_CASTE:
                return R.string.shield_category_hate_caste;
            case HATE_NATIONALITY:
                return R.string.shield_category_hate_nationality;
            case PROFANITY:
                return R.string.shield_category_profanity;
            case NONE:
            default:
                return R.string.shield_category_generic;
        }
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
            ((InViewHolder) holder).bind(msg, shieldPolicy, revealedMessageIds, id -> {
                revealedMessageIds.add(id);
                int pos = holder.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    notifyItemChanged(pos);
                }
            });
        }
    }

    private static String formatShortTime(long epochMs) {
        if (epochMs <= 0L) {
            return "";
        }
        return DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(epochMs));
    }

    interface OnRevealClickListener {
        void onReveal(@NonNull String messageId);
    }

    static final class InViewHolder extends RecyclerView.ViewHolder {

        private final ItemMessageInBinding binding;

        InViewHolder(@NonNull ItemMessageInBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(
                @NonNull Message msg,
                @NonNull ShieldPolicy shieldPolicy,
                @NonNull Set<String> revealedMessageIds,
                @NonNull OnRevealClickListener revealListener) {
            Context ctx = binding.getRoot().getContext();
            String time = formatShortTime(msg.getReceivedAt());
            ShieldDecision decision = shieldPolicy.isEnabled()
                    ? NearoShieldEngine.evaluate(msg.getBody(), shieldPolicy)
                    : null;

            if (decision != null
                    && decision.getAction() == ShieldAction.BLOCK
                    && !revealedMessageIds.contains(msg.getId())) {
                String category = ctx.getString(shieldCategoryLabelRes(decision.getCategory()));
                binding.messageBody.setText(ctx.getString(R.string.shield_incoming_hidden, category));
                binding.messageBody.setTextIsSelectable(false);
                binding.messageBody.setOnClickListener(v -> revealListener.onReveal(msg.getId()));
                binding.messageMeta.setText(time);
                return;
            }

            binding.messageBody.setOnClickListener(null);
            binding.messageBody.setText(msg.getBody());
            binding.messageBody.setTextIsSelectable(true);

            if (decision != null && decision.getAction() == ShieldAction.WARN) {
                String category = ctx.getString(shieldCategoryLabelRes(decision.getCategory()));
                String note = ctx.getString(R.string.shield_incoming_warning, category);
                binding.messageMeta.setText(time.isEmpty() ? note : (time + " · " + note));
            } else {
                binding.messageMeta.setText(time);
            }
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
