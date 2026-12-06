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
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.snackbar.Snackbar;
import com.nearo.app.AppContainer;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.databinding.FragmentConnectionsBinding;
import com.nearo.app.domain.model.BlockedKey;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.PendingRequest;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Hex;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Connections tab separating incoming requests, outgoing requests, accepted connections, and
 * blocked keys ({@code uiux.md} §10.6).
 */
public class ConnectionsFragment extends Fragment {

    @Nullable private FragmentConnectionsBinding binding;
    private ConnectionsViewModel viewModel;

    private PendingRequestAdapter incomingAdapter;
    private PendingRequestAdapter outgoingAdapter;
    private ContactAdapter contactAdapter;
    private BlockedKeyAdapter blockedAdapter;

    private List<PendingRequest> latestRequests = Collections.emptyList();
    private List<Contact> latestContacts = Collections.emptyList();
    private List<BlockedKey> latestBlocked = Collections.emptyList();

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentConnectionsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (binding == null) {
            return;
        }

        AppContainer container = ((NearoApp) requireActivity().getApplication()).getContainer();
        viewModel = new ViewModelProvider(
                requireActivity(),
                new ConnectionsViewModel.Factory(
                        container.getSessionManager(),
                        container.getContactRepository()))
                .get(ConnectionsViewModel.class);

        PendingRequestAdapter.Actions reqActions = new PendingRequestAdapter.Actions() {
            @Override
            public void onAccept(@NonNull PendingRequest request) {
                viewModel.acceptRequest(request.getRequestIdHex());
            }

            @Override
            public void onRejectOrCancel(@NonNull PendingRequest request) {
                viewModel.rejectRequest(request.getRequestIdHex());
            }
        };

        incomingAdapter = new PendingRequestAdapter(reqActions);
        outgoingAdapter = new PendingRequestAdapter(reqActions);
        contactAdapter = new ContactAdapter(this::openContactPreview);
        blockedAdapter = new BlockedKeyAdapter(key -> viewModel.unblockPeer(key.getPublicKey()));

        binding.incomingRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.incomingRecyclerView.setAdapter(incomingAdapter);

        binding.outgoingRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.outgoingRecyclerView.setAdapter(outgoingAdapter);

        binding.acceptedRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.acceptedRecyclerView.setAdapter(contactAdapter);

        binding.blockedRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.blockedRecyclerView.setAdapter(blockedAdapter);

        binding.btnShowMyQr.setOnClickListener(v ->
                NavHostFragment.findNavController(this).navigate(R.id.action_global_qrShow));
        binding.btnScanQr.setOnClickListener(v ->
                NavHostFragment.findNavController(this).navigate(R.id.action_global_qrScan));

        observeViewModel();
    }

    private void observeViewModel() {
        viewModel.getPendingRequests().observe(getViewLifecycleOwner(), list -> {
            latestRequests = list != null ? list : Collections.emptyList();
            renderSections();
        });
        viewModel.getActiveContacts().observe(getViewLifecycleOwner(), list -> {
            latestContacts = list != null ? list : Collections.emptyList();
            renderSections();
        });
        viewModel.getBlockedKeys().observe(getViewLifecycleOwner(), list -> {
            latestBlocked = list != null ? list : Collections.emptyList();
            renderSections();
        });
        viewModel.getEstablishedLinks().observe(getViewLifecycleOwner(), map -> {
            if (contactAdapter != null && map != null) {
                contactAdapter.setEstablishedLinks(map);
            }
        });
        viewModel.getErrorEvent().observe(getViewLifecycleOwner(), error -> {
            if (error == null || binding == null) {
                return;
            }
            int msgRes = error == ErrorCode.RATE_LIMITED
                    ? R.string.preview_request_rate_limited
                    : R.string.error_connection_failed;
            Snackbar.make(binding.getRoot(), msgRes, Snackbar.LENGTH_SHORT).show();
            viewModel.clearErrorEvent();
        });
    }

    private void renderSections() {
        if (binding == null) {
            return;
        }
        List<PendingRequest> incoming = new ArrayList<>();
        List<PendingRequest> outgoing = new ArrayList<>();
        for (PendingRequest req : latestRequests) {
            if (req.getDirection() == PendingRequest.Direction.INCOMING) {
                incoming.add(req);
            } else {
                outgoing.add(req);
            }
        }

        incomingAdapter.submitList(incoming);
        outgoingAdapter.submitList(outgoing);
        contactAdapter.submitList(latestContacts);
        blockedAdapter.submitList(latestBlocked);

        int inVis = incoming.isEmpty() ? View.GONE : View.VISIBLE;
        binding.incomingHeader.setVisibility(inVis);
        binding.incomingRecyclerView.setVisibility(inVis);

        int outVis = outgoing.isEmpty() ? View.GONE : View.VISIBLE;
        binding.outgoingHeader.setVisibility(outVis);
        binding.outgoingRecyclerView.setVisibility(outVis);

        int accVis = latestContacts.isEmpty() ? View.GONE : View.VISIBLE;
        binding.acceptedHeader.setVisibility(accVis);
        binding.acceptedRecyclerView.setVisibility(accVis);

        int blkVis = latestBlocked.isEmpty() ? View.GONE : View.VISIBLE;
        binding.blockedHeader.setVisibility(blkVis);
        binding.blockedRecyclerView.setVisibility(blkVis);

        boolean allEmpty = incoming.isEmpty()
                && outgoing.isEmpty()
                && latestContacts.isEmpty()
                && latestBlocked.isEmpty();
        binding.connectionsEmptyState.setVisibility(allEmpty ? View.VISIBLE : View.GONE);
    }

    private void openContactPreview(@NonNull Contact contact) {
        Bundle args = new Bundle();
        args.putString(PersonPreviewFragment.ARG_PUBLIC_KEY_HEX, Hex.encode(contact.getPublicKey()));
        NavHostFragment.findNavController(this).navigate(R.id.action_global_personPreview, args);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
