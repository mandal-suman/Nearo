package com.nearo.app.ui.connections;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.fragment.NavHostFragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.nearo.app.AppContainer;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.databinding.FragmentPersonPreviewBinding;
import com.nearo.app.domain.discovery.ProximityBucket;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.PendingRequest;
import com.nearo.app.domain.model.TrustState;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.ui.chats.ConversationFragment;
import com.nearo.app.ui.common.AvatarCatalog;
import com.nearo.app.ui.common.TrustBadgeHelper;
import com.nearo.app.ui.qr.QrScanFragment;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Hex;

import java.util.List;

/**
 * Person profile preview screen enforcing pre-accept privacy rules ({@code project.md} §8.3,
 * {@code uiux.md} §10.5):
 * <ul>
 *   <li>Before connection acceptance: shows ONLY opaque ephemeral label and coarse proximity.</li>
 *   <li>After connection acceptance: shows profile, trust badge, safety number, QR verify, block,
 *   and delete actions.</li>
 * </ul>
 */
public class PersonPreviewFragment extends Fragment {

    public static final String ARG_PEER_HANDLE = "arg_peer_handle";
    public static final String ARG_OPAQUE_LABEL = "arg_opaque_label";
    public static final String ARG_PROXIMITY = "arg_proximity";
    public static final String ARG_PUBLIC_KEY_HEX = "arg_public_key_hex";

    @Nullable private FragmentPersonPreviewBinding binding;
    private ConnectionsViewModel viewModel;

    @Nullable private String argPeerHandle;
    @Nullable private String argOpaqueLabel;
    @NonNull private ProximityBucket argProximity = ProximityBucket.MEDIUM;
    @Nullable private String argPublicKeyHex;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentPersonPreviewBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (binding == null) {
            return;
        }

        Bundle args = getArguments();
        if (args != null) {
            argPeerHandle = args.getString(ARG_PEER_HANDLE);
            argOpaqueLabel = args.getString(ARG_OPAQUE_LABEL);
            String proxStr = args.getString(ARG_PROXIMITY);
            if (proxStr != null) {
                try {
                    argProximity = ProximityBucket.valueOf(proxStr);
                } catch (IllegalArgumentException ignored) {
                }
            }
            argPublicKeyHex = args.getString(ARG_PUBLIC_KEY_HEX);
        }

        binding.toolbar.setNavigationOnClickListener(v ->
                NavHostFragment.findNavController(this).navigateUp());

        AppContainer container = ((NearoApp) requireActivity().getApplication()).getContainer();
        viewModel = new ViewModelProvider(
                requireActivity(),
                new ConnectionsViewModel.Factory(
                        container.getSessionManager(),
                        container.getContactRepository()))
                .get(ConnectionsViewModel.class);

        viewModel.getActiveContacts().observe(getViewLifecycleOwner(), contacts -> render());
        viewModel.getPendingRequests().observe(getViewLifecycleOwner(), reqs -> render());
        viewModel.getEstablishedLinks().observe(getViewLifecycleOwner(), links -> render());
        viewModel.getErrorEvent().observe(getViewLifecycleOwner(), err -> {
            if (err == null || binding == null) {
                return;
            }
            int msgRes = err == ErrorCode.RATE_LIMITED
                    ? R.string.preview_request_rate_limited
                    : R.string.error_connection_failed;
            Snackbar.make(binding.getRoot(), msgRes, Snackbar.LENGTH_SHORT).show();
            viewModel.clearErrorEvent();
        });

        render();
    }

    private void render() {
        if (binding == null || !isAdded()) {
            return;
        }

        if (argPublicKeyHex != null) {
            Contact contact = findContactByHex(argPublicKeyHex);
            if (contact != null) {
                renderAcceptedContact(contact);
                return;
            }
        }

        renderPreAcceptPeer();
    }

    private void renderAcceptedContact(@NonNull Contact contact) {
        if (binding == null) {
            return;
        }
        binding.toolbar.setTitle(R.string.preview_title_contact);
        binding.previewAvatar.setVisibility(View.VISIBLE);
        binding.previewAvatar.setImageResource(AvatarCatalog.drawableFor(contact.getAvatarId()));
        binding.previewAvatar.setContentDescription(
                getString(AvatarCatalog.descriptionFor(contact.getAvatarId())));

        binding.previewName.setText(contact.getDisplayName());
        boolean connected = viewModel.getEstablishedLinks().getValue() != null
                && viewModel.getEstablishedLinks().getValue()
                .containsKey(Hex.encode(contact.getPublicKey()));
        binding.previewSubstatus.setText(connected
                ? R.string.preview_link_connected
                : R.string.preview_link_disconnected);

        if (contact.getBio().isEmpty()) {
            binding.previewBio.setVisibility(View.GONE);
        } else {
            binding.previewBio.setVisibility(View.VISIBLE);
            binding.previewBio.setText(contact.getBio());
        }

        binding.previewPrivacyNote.setVisibility(View.GONE);
        binding.previewTrustBadge.setVisibility(View.VISIBLE);
        TrustBadgeHelper.bind(binding.previewTrustBadge, contact.getTrustState());

        boolean unverified = contact.getTrustState() == TrustState.UNVERIFIED;
        binding.previewTrustNote.setVisibility(unverified ? View.VISIBLE : View.GONE);

        binding.previewSafetyLabel.setVisibility(View.VISIBLE);
        binding.previewSafetyNumber.setVisibility(View.VISIBLE);
        binding.previewSafetyNumber.setText(contact.getFingerprint());

        if (!contact.isBlocked()) {
            binding.btnPreviewChat.setVisibility(View.VISIBLE);
            binding.btnPreviewChat.setOnClickListener(v -> {
                Bundle args = new Bundle();
                args.putString(
                        ConversationFragment.ARG_PEER_PUBLIC_KEY_HEX,
                        Hex.encode(contact.getPublicKey()));
                NavHostFragment.findNavController(this)
                        .navigate(R.id.action_global_conversation, args);
            });
        } else {
            binding.btnPreviewChat.setVisibility(View.GONE);
        }

        binding.btnPreviewPrimary.setVisibility(View.VISIBLE);
        binding.btnPreviewPrimary.setText(R.string.action_verify_qr);
        binding.btnPreviewPrimary.setOnClickListener(v -> {
            Bundle args = new Bundle();
            args.putString(QrScanFragment.ARG_EXPECTED_PUB_HEX, Hex.encode(contact.getPublicKey()));
            NavHostFragment.findNavController(this).navigate(R.id.action_global_qrScan, args);
        });

        if (unverified) {
            binding.btnPreviewSecondary.setVisibility(View.VISIBLE);
            binding.btnPreviewSecondary.setText(R.string.action_confirm_safety_number);
            binding.btnPreviewSecondary.setOnClickListener(v -> confirmManualVerify(contact));
        } else {
            binding.btnPreviewSecondary.setVisibility(View.GONE);
        }

        binding.btnPreviewBlock.setVisibility(View.VISIBLE);
        binding.btnPreviewBlock.setText(contact.isBlocked()
                ? R.string.action_unblock
                : R.string.action_block);
        binding.btnPreviewBlock.setOnClickListener(v -> {
            if (contact.isBlocked()) {
                viewModel.unblockPeer(contact.getPublicKey());
            } else {
                confirmBlock(contact.getPublicKey());
            }
        });

        binding.btnPreviewDelete.setVisibility(View.VISIBLE);
        binding.btnPreviewDelete.setOnClickListener(v -> confirmDelete(contact));
    }

    private void renderPreAcceptPeer() {
        if (binding == null) {
            return;
        }
        binding.toolbar.setTitle(R.string.preview_title_nearby);
        binding.previewAvatar.setVisibility(View.GONE);
        binding.previewBio.setVisibility(View.GONE);
        binding.previewTrustBadge.setVisibility(View.GONE);
        binding.previewTrustNote.setVisibility(View.GONE);
        binding.btnPreviewChat.setVisibility(View.GONE);
        binding.btnPreviewBlock.setVisibility(View.GONE);
        binding.btnPreviewDelete.setVisibility(View.GONE);

        binding.previewName.setText(argOpaqueLabel != null ? argOpaqueLabel : getString(R.string.preview_title_nearby));
        binding.previewSubstatus.setText(
                getString(R.string.proximity_approx_desc, proximityLabel(argProximity)));
        binding.previewPrivacyNote.setVisibility(View.VISIBLE);

        PendingRequest pending = findPendingForHandle(argPeerHandle);
        if (pending != null && pending.getSafetyNumber() != null) {
            binding.previewSafetyLabel.setVisibility(View.VISIBLE);
            binding.previewSafetyNumber.setVisibility(View.VISIBLE);
            binding.previewSafetyNumber.setText(pending.getSafetyNumber());
        } else {
            binding.previewSafetyLabel.setVisibility(View.GONE);
            binding.previewSafetyNumber.setVisibility(View.GONE);
        }

        if (pending == null) {
            binding.btnPreviewPrimary.setVisibility(View.VISIBLE);
            binding.btnPreviewPrimary.setText(R.string.action_send_request);
            binding.btnPreviewPrimary.setEnabled(argPeerHandle != null);
            binding.btnPreviewPrimary.setOnClickListener(v -> {
                if (argPeerHandle != null) {
                    viewModel.sendConnectionRequest(
                            new PeerHandle(argPeerHandle),
                            argProximity,
                            argOpaqueLabel != null ? argOpaqueLabel : "Nearby user");
                }
            });
            binding.btnPreviewSecondary.setVisibility(View.GONE);
        } else if (pending.getDirection() == PendingRequest.Direction.OUTGOING) {
            binding.btnPreviewPrimary.setVisibility(View.VISIBLE);
            binding.btnPreviewPrimary.setText(R.string.request_outgoing_subtitle);
            binding.btnPreviewPrimary.setEnabled(false);

            binding.btnPreviewSecondary.setVisibility(View.VISIBLE);
            binding.btnPreviewSecondary.setText(R.string.action_cancel_request);
            binding.btnPreviewSecondary.setOnClickListener(v ->
                    viewModel.rejectRequest(pending.getRequestIdHex()));
        } else {
            binding.btnPreviewPrimary.setVisibility(View.VISIBLE);
            binding.btnPreviewPrimary.setText(R.string.action_accept);
            binding.btnPreviewPrimary.setEnabled(true);
            binding.btnPreviewPrimary.setOnClickListener(v ->
                    viewModel.acceptRequest(pending.getRequestIdHex()));

            binding.btnPreviewSecondary.setVisibility(View.VISIBLE);
            binding.btnPreviewSecondary.setText(R.string.action_decline);
            binding.btnPreviewSecondary.setOnClickListener(v ->
                    viewModel.rejectRequest(pending.getRequestIdHex()));
        }
    }

    @Nullable
    private Contact findContactByHex(@NonNull String pubHex) {
        List<Contact> list = viewModel.getActiveContacts().getValue();
        if (list == null) {
            return null;
        }
        for (Contact c : list) {
            if (Hex.encode(c.getPublicKey()).equals(pubHex)) {
                return c;
            }
        }
        return null;
    }

    @Nullable
    private PendingRequest findPendingForHandle(@Nullable String handle) {
        if (handle == null) {
            return null;
        }
        List<PendingRequest> list = viewModel.getPendingRequests().getValue();
        if (list == null) {
            return null;
        }
        for (PendingRequest req : list) {
            if (req.getPeerHandle().getId().equals(handle)) {
                return req;
            }
        }
        return null;
    }

    private void confirmManualVerify(@NonNull Contact contact) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.preview_confirm_verify_title)
                .setMessage(getString(R.string.preview_confirm_verify_body, contact.getFingerprint()))
                .setPositiveButton(R.string.trust_verified, (d, w) ->
                        viewModel.markContactVerified(contact.getPublicKey()))
                .setNegativeButton(R.string.action_cancel_request, null)
                .show();
    }

    private void confirmBlock(@NonNull byte[] publicKey) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.preview_confirm_block_title)
                .setMessage(R.string.preview_confirm_block_body)
                .setPositiveButton(R.string.action_block, (d, w) -> {
                    viewModel.blockPeer(publicKey);
                    NavHostFragment.findNavController(this).navigateUp();
                })
                .setNegativeButton(R.string.action_cancel_request, null)
                .show();
    }

    private void confirmDelete(@NonNull Contact contact) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.preview_confirm_delete_title)
                .setMessage(R.string.preview_confirm_delete_body)
                .setPositiveButton(R.string.action_delete_connection, (d, w) -> {
                    viewModel.deleteContact(contact.getId());
                    NavHostFragment.findNavController(this).navigateUp();
                })
                .setNegativeButton(R.string.action_cancel_request, null)
                .show();
    }

    @NonNull
    private String proximityLabel(@NonNull ProximityBucket bucket) {
        switch (bucket) {
            case NEAR:
                return getString(R.string.proximity_near);
            case MEDIUM:
                return getString(R.string.proximity_medium);
            case FAR:
            default:
                return getString(R.string.proximity_far);
        }
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
