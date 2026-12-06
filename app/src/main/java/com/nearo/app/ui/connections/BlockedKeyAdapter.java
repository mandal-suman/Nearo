package com.nearo.app.ui.connections;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.nearo.app.R;
import com.nearo.app.databinding.ItemBlockedKeyBinding;
import com.nearo.app.domain.model.BlockedKey;
import com.nearo.app.util.Hex;

import java.util.Arrays;

/**
 * Adapter rendering blocked public keys with an explicit unblock control.
 */
public final class BlockedKeyAdapter extends ListAdapter<BlockedKey, BlockedKeyAdapter.ViewHolder> {

    public interface OnUnblockListener {
        void onUnblock(@NonNull BlockedKey blockedKey);
    }

    private final OnUnblockListener listener;

    public BlockedKeyAdapter(@NonNull OnUnblockListener listener) {
        super(DIFF_CALLBACK);
        this.listener = listener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemBlockedKeyBinding binding = ItemBlockedKeyBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(getItem(position), listener);
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {
        private final ItemBlockedKeyBinding binding;

        ViewHolder(@NonNull ItemBlockedKeyBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(@NonNull BlockedKey key, @NonNull OnUnblockListener listener) {
            String hex = Hex.encode(key.getPublicKey());
            String shortHex = hex.length() > 12 ? hex.substring(0, 12) + "…" : hex;
            binding.blockedKeyText.setText(
                    binding.getRoot().getContext().getString(R.string.blocked_key_label, shortHex));
            binding.btnUnblock.setOnClickListener(v -> listener.onUnblock(key));
        }
    }

    private static final DiffUtil.ItemCallback<BlockedKey> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(
                        @NonNull BlockedKey oldItem,
                        @NonNull BlockedKey newItem) {
                    return Arrays.equals(oldItem.getPublicKey(), newItem.getPublicKey());
                }

                @Override
                public boolean areContentsTheSame(
                        @NonNull BlockedKey oldItem,
                        @NonNull BlockedKey newItem) {
                    return oldItem.getBlockedAt() == newItem.getBlockedAt()
                            && Arrays.equals(oldItem.getPublicKey(), newItem.getPublicKey());
                }
            };
}
