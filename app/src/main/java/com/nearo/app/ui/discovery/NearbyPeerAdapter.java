package com.nearo.app.ui.discovery;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.nearo.app.R;
import com.nearo.app.databinding.ItemNearbyPeerBinding;
import com.nearo.app.domain.discovery.NearbyPeer;
import com.nearo.app.domain.discovery.ProximityBucket;

/**
 * RecyclerView adapter rendering discovered opaque nearby peers and coarse proximity buckets.
 */
public final class NearbyPeerAdapter
        extends ListAdapter<NearbyPeer, NearbyPeerAdapter.PeerViewHolder> {

    public interface OnPeerClickListener {
        void onPeerClick(@NonNull NearbyPeer peer);
    }

    private final OnPeerClickListener clickListener;

    public NearbyPeerAdapter(@NonNull OnPeerClickListener clickListener) {
        super(DIFF_CALLBACK);
        this.clickListener = clickListener;
    }

    @NonNull
    @Override
    public PeerViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemNearbyPeerBinding binding = ItemNearbyPeerBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new PeerViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull PeerViewHolder holder, int position) {
        holder.bind(getItem(position), clickListener);
    }

    static final class PeerViewHolder extends RecyclerView.ViewHolder {
        private final ItemNearbyPeerBinding binding;

        PeerViewHolder(@NonNull ItemNearbyPeerBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(@NonNull NearbyPeer peer, @NonNull OnPeerClickListener listener) {
            Context ctx = binding.getRoot().getContext();
            binding.peerLabel.setText(peer.getOpaqueLabel());
            String proxLabel = proximityLabel(ctx, peer.getProximity());
            binding.peerProximity.setText(proxLabel);
            binding.peerProximity.setContentDescription(
                    ctx.getString(R.string.proximity_approx_desc, proxLabel));
            binding.getRoot().setOnClickListener(v -> listener.onPeerClick(peer));
        }

        @NonNull
        private static String proximityLabel(
                @NonNull Context ctx,
                @NonNull ProximityBucket bucket) {
            switch (bucket) {
                case NEAR:
                    return ctx.getString(R.string.proximity_near);
                case MEDIUM:
                    return ctx.getString(R.string.proximity_medium);
                case FAR:
                default:
                    return ctx.getString(R.string.proximity_far);
            }
        }
    }

    private static final DiffUtil.ItemCallback<NearbyPeer> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(
                        @NonNull NearbyPeer oldItem,
                        @NonNull NearbyPeer newItem) {
                    return oldItem.getEphemeralIdHex().equals(newItem.getEphemeralIdHex());
                }

                @Override
                public boolean areContentsTheSame(
                        @NonNull NearbyPeer oldItem,
                        @NonNull NearbyPeer newItem) {
                    return oldItem.equals(newItem);
                }
            };
}
