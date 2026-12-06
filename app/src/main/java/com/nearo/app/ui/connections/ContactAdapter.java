package com.nearo.app.ui.connections;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.nearo.app.R;
import com.nearo.app.databinding.ItemContactBinding;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.transport.LinkId;
import com.nearo.app.ui.common.AvatarCatalog;
import com.nearo.app.ui.common.TrustBadgeHelper;
import com.nearo.app.util.Hex;

import java.util.Collections;
import java.util.Map;

/**
 * Adapter rendering accepted contacts with trust badge and link status.
 */
public final class ContactAdapter extends ListAdapter<Contact, ContactAdapter.ViewHolder> {

    public interface OnContactClickListener {
        void onContactClick(@NonNull Contact contact);
    }

    private final OnContactClickListener clickListener;
    @NonNull private Map<String, LinkId> establishedLinks = Collections.emptyMap();

    public ContactAdapter(@NonNull OnContactClickListener clickListener) {
        super(DIFF_CALLBACK);
        this.clickListener = clickListener;
    }

    public void setEstablishedLinks(@NonNull Map<String, LinkId> links) {
        this.establishedLinks = links;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemContactBinding binding = ItemContactBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(getItem(position), establishedLinks, clickListener);
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {
        private final ItemContactBinding binding;

        ViewHolder(@NonNull ItemContactBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(
                @NonNull Contact contact,
                @NonNull Map<String, LinkId> links,
                @NonNull OnContactClickListener listener) {
            Context ctx = binding.getRoot().getContext();
            binding.contactAvatar.setImageResource(
                    AvatarCatalog.drawableFor(contact.getAvatarId()));
            binding.contactAvatar.setContentDescription(
                    ctx.getString(AvatarCatalog.descriptionFor(contact.getAvatarId())));
            binding.contactName.setText(contact.getDisplayName());

            boolean connected = links.containsKey(Hex.encode(contact.getPublicKey()));
            binding.contactStatus.setText(connected
                    ? R.string.preview_link_connected
                    : R.string.preview_link_disconnected);
            TrustBadgeHelper.bind(binding.contactTrustBadge, contact.getTrustState());
            binding.getRoot().setOnClickListener(v -> listener.onContactClick(contact));
        }
    }

    private static final DiffUtil.ItemCallback<Contact> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(@NonNull Contact oldItem, @NonNull Contact newItem) {
                    return Hex.encode(oldItem.getPublicKey())
                            .equals(Hex.encode(newItem.getPublicKey()));
                }

                @Override
                public boolean areContentsTheSame(@NonNull Contact oldItem, @NonNull Contact newItem) {
                    return oldItem.getDisplayName().equals(newItem.getDisplayName())
                            && oldItem.getAvatarId() == newItem.getAvatarId()
                            && oldItem.getBio().equals(newItem.getBio())
                            && oldItem.getTrustState().equals(newItem.getTrustState())
                            && oldItem.isBlocked() == newItem.isBlocked()
                            && oldItem.getLastConnectedAt() == newItem.getLastConnectedAt();
                }
            };
}
