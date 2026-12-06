package com.nearo.app.ui.connections;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.nearo.app.R;
import com.nearo.app.databinding.ItemRequestBinding;
import com.nearo.app.domain.model.PendingRequest;

/**
 * Adapter for incoming and outgoing connection requests ({@code uiux.md} §10.6).
 */
public final class PendingRequestAdapter
        extends ListAdapter<PendingRequest, PendingRequestAdapter.ViewHolder> {

    public interface Actions {
        void onAccept(@NonNull PendingRequest request);

        void onRejectOrCancel(@NonNull PendingRequest request);
    }

    private final Actions actions;

    public PendingRequestAdapter(@NonNull Actions actions) {
        super(DIFF_CALLBACK);
        this.actions = actions;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemRequestBinding binding = ItemRequestBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(getItem(position), actions);
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {
        private final ItemRequestBinding binding;

        ViewHolder(@NonNull ItemRequestBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(@NonNull PendingRequest req, @NonNull Actions actions) {
            binding.requestTitle.setText(req.getOpaqueLabel());
            if (req.getDirection() == PendingRequest.Direction.INCOMING) {
                binding.requestSubtitle.setText(R.string.request_incoming_subtitle);
                if (req.getSafetyNumber() != null) {
                    binding.requestFingerprint.setVisibility(View.VISIBLE);
                    binding.requestFingerprint.setText(req.getSafetyNumber());
                } else {
                    binding.requestFingerprint.setVisibility(View.GONE);
                }
                binding.btnRequestPrimary.setText(R.string.action_accept);
                binding.btnRequestPrimary.setOnClickListener(v -> actions.onAccept(req));
                binding.btnRequestSecondary.setVisibility(View.VISIBLE);
                binding.btnRequestSecondary.setText(R.string.action_decline);
                binding.btnRequestSecondary.setOnClickListener(v -> actions.onRejectOrCancel(req));
            } else {
                binding.requestSubtitle.setText(R.string.request_outgoing_subtitle);
                binding.requestFingerprint.setVisibility(View.GONE);
                binding.btnRequestPrimary.setText(R.string.action_cancel_request);
                binding.btnRequestPrimary.setOnClickListener(v -> actions.onRejectOrCancel(req));
                binding.btnRequestSecondary.setVisibility(View.GONE);
            }
        }
    }

    private static final DiffUtil.ItemCallback<PendingRequest> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(
                        @NonNull PendingRequest oldItem,
                        @NonNull PendingRequest newItem) {
                    return oldItem.getRequestIdHex().equals(newItem.getRequestIdHex());
                }

                @Override
                public boolean areContentsTheSame(
                        @NonNull PendingRequest oldItem,
                        @NonNull PendingRequest newItem) {
                    return oldItem.equals(newItem);
                }
            };
}
