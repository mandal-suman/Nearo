package com.nearo.app.ui.chats;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.fragment.NavHostFragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.nearo.app.AppContainer;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.data.prefs.LocalSettingsStore;
import com.nearo.app.databinding.FragmentConversationBinding;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.Message;
import com.nearo.app.domain.model.TrustState;
import com.nearo.app.shield.NearoShieldEngine;
import com.nearo.app.shield.ShieldAction;
import com.nearo.app.shield.ShieldDecision;
import com.nearo.app.shield.ShieldPolicy;
import com.nearo.app.transport.LinkId;
import com.nearo.app.ui.common.WindowSecurityHelper;
import com.nearo.app.ui.connections.PersonPreviewFragment;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Hex;
import com.nearo.app.util.Sanitizer;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Encrypted 1:1 conversation screen ({@code uiux.md} §10.8) enforcing {@code FLAG_SECURE},
 * sanitized text-only messaging up to 1000 characters, truthful pending/sent/delivered/failed
 * indicators, and permanent conversation deletion.
 */
public class ConversationFragment extends Fragment {

    public static final String ARG_PEER_PUBLIC_KEY_HEX = "arg_peer_public_key_hex";
    private static final int CHAR_COUNT_WARNING_THRESHOLD = 850;

    @Nullable private FragmentConversationBinding binding;
    private ChatViewModel viewModel;
    private MessageAdapter adapter;
    private LocalSettingsStore settingsStore;
    private AppContainer appContainer;

    @Nullable private String peerPubHex;
    @Nullable private byte[] peerPubBytes;
    @Nullable private Contact currentContact;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentConversationBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (binding == null) {
            return;
        }

        Bundle args = getArguments();
        peerPubHex = args != null ? args.getString(ARG_PEER_PUBLIC_KEY_HEX) : null;
        peerPubBytes = peerPubHex != null ? Hex.decodeOrNull(peerPubHex) : null;
        if (peerPubHex == null || peerPubBytes == null) {
            NavHostFragment.findNavController(this).navigateUp();
            return;
        }

        AppContainer container = ((NearoApp) requireActivity().getApplication()).getContainer();
        this.appContainer = container;
        this.settingsStore = container.getSettingsStore();
        viewModel = new ViewModelProvider(
                requireActivity(),
                new ChatViewModel.Factory(
                        container.getChatManager(),
                        container.getChatRepository(),
                        container.getContactRepository(),
                        container.getSessionManager()))
                .get(ChatViewModel.class);

        binding.toolbar.setNavigationOnClickListener(v ->
                NavHostFragment.findNavController(this).navigateUp());
        binding.toolbar.setOnMenuItemClickListener(item -> {
            int itemId = item.getItemId();
            if (itemId == R.id.action_open_contact_details) {
                openContactPreview();
                return true;
            }
            if (itemId == R.id.action_delete_conversation) {
                confirmDeleteConversation();
                return true;
            }
            return false;
        });

        adapter = new MessageAdapter(msg -> {
            if (peerPubBytes != null) {
                viewModel.retryMessage(peerPubBytes, msg.getId());
            }
        });
        adapter.setShieldPolicy(settingsStore.getShieldPolicy());
        LinearLayoutManager lm = new LinearLayoutManager(requireContext());
        lm.setStackFromEnd(true);
        binding.messagesRecyclerView.setLayoutManager(lm);
        binding.messagesRecyclerView.setAdapter(adapter);

        wireComposer();
        observeState();
    }

    @Override
    public void onResume() {
        super.onResume();
        WindowSecurityHelper.enableSecureWindow(this);
        if (adapter != null && settingsStore != null) {
            adapter.setShieldPolicy(settingsStore.getShieldPolicy());
        }
        if (peerPubHex != null) {
            viewModel.setActiveConversation(peerPubHex);
        }
    }

    @Override
    public void onPause() {
        viewModel.setActiveConversation(null);
        WindowSecurityHelper.clearSecureWindow(this);
        super.onPause();
    }

    private void wireComposer() {
        if (binding == null) {
            return;
        }
        binding.messageInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateComposerState();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        binding.messageInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitMessage();
                return true;
            }
            return false;
        });

        binding.btnSendMessage.setOnClickListener(v -> submitMessage());
        updateComposerState();
    }

    private void observeState() {
        if (peerPubHex == null) {
            return;
        }
        viewModel.observeActiveContacts().observe(getViewLifecycleOwner(), contacts -> {
            currentContact = findContact(contacts, peerPubHex);
            renderHeaderAndStatus();
        });

        viewModel.getEstablishedLinks().observe(getViewLifecycleOwner(), links ->
                renderHeaderAndStatus());

        viewModel.observeMessages(peerPubHex).observe(getViewLifecycleOwner(), messages -> {
            if (binding == null) {
                return;
            }
            List<Message> list = messages != null ? messages : Collections.emptyList();
            adapter.submitList(list, () -> {
                if (binding != null && !list.isEmpty()) {
                    binding.messagesRecyclerView.scrollToPosition(list.size() - 1);
                }
            });
            boolean empty = list.isEmpty();
            binding.conversationEmptyContainer.setVisibility(empty ? View.VISIBLE : View.GONE);
            binding.messagesRecyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
        });

        viewModel.getErrorEvent().observe(getViewLifecycleOwner(), err -> {
            if (err == null || binding == null) {
                return;
            }
            if (err == ErrorCode.LINK_CLOSED) {
                Snackbar.make(binding.getRoot(), R.string.chat_error_not_connected, Snackbar.LENGTH_SHORT)
                        .show();
            }
            viewModel.clearErrorEvent();
        });
    }

    private void renderHeaderAndStatus() {
        if (binding == null || !isAdded()) {
            return;
        }
        if (currentContact != null) {
            binding.toolbar.setTitle(currentContact.getDisplayName());
            binding.toolbar.setSubtitle(currentContact.getTrustState() == TrustState.VERIFIED
                    ? R.string.trust_verified
                    : R.string.trust_unverified);
        } else {
            binding.toolbar.setTitle(R.string.preview_title_contact);
            binding.toolbar.setSubtitle(null);
        }

        boolean blocked = currentContact != null && currentContact.isBlocked();
        Map<String, LinkId> links = viewModel.getEstablishedLinks().getValue();
        LinkId activeLink = (!blocked && peerPubHex != null && links != null)
                ? links.get(peerPubHex)
                : null;
        if (blocked || currentContact == null) {
            binding.conversationConnectionBanner.setText(R.string.chat_status_blocked);
        } else if (activeLink != null) {
            boolean isLan = appContainer != null
                    && appContainer.getEditionTransportHooks().isLanLink(activeLink);
            binding.conversationConnectionBanner.setText(isLan
                    ? R.string.chat_status_connected_lan
                    : R.string.chat_status_connected);
        } else {
            binding.conversationConnectionBanner.setText(R.string.chat_status_disconnected);
        }
        updateComposerState();
    }

    private void updateComposerState() {
        if (binding == null) {
            return;
        }
        CharSequence raw = binding.messageInput.getText();
        String text = raw != null ? raw.toString() : "";
        int len = text.length();
        if (len >= CHAR_COUNT_WARNING_THRESHOLD) {
            binding.composerCharCount.setVisibility(View.VISIBLE);
            binding.composerCharCount.setText(getString(R.string.chat_char_count, len));
        } else {
            binding.composerCharCount.setVisibility(View.GONE);
        }
        boolean canSend = currentContact != null
                && !currentContact.isBlocked()
                && !Sanitizer.sanitizeMessage(text).isEmpty();
        binding.messageInput.setEnabled(currentContact != null && !currentContact.isBlocked());
        binding.btnSendMessage.setEnabled(canSend);
        binding.btnSendMessage.setAlpha(canSend ? 1.0f : 0.4f);
    }

    private void submitMessage() {
        if (binding == null || peerPubBytes == null) {
            return;
        }
        CharSequence raw = binding.messageInput.getText();
        String clean = Sanitizer.sanitizeMessage(raw != null ? raw.toString() : "");
        if (clean.isEmpty() || currentContact == null || currentContact.isBlocked()) {
            return;
        }
        ShieldPolicy policy = settingsStore != null
                ? settingsStore.getShieldPolicy()
                : ShieldPolicy.disabled();
        if (policy.isEnabled()) {
            ShieldDecision decision = NearoShieldEngine.evaluate(clean, policy);
            if (decision.getAction() == ShieldAction.BLOCK) {
                String category = getString(
                        MessageAdapter.shieldCategoryLabelRes(decision.getCategory()));
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.shield_send_blocked_title)
                        .setMessage(getString(R.string.shield_send_blocked_body, category))
                        .setPositiveButton(R.string.shield_action_edit, null)
                        .show();
                return;
            }
            if (decision.getAction() == ShieldAction.WARN) {
                String category = getString(
                        MessageAdapter.shieldCategoryLabelRes(decision.getCategory()));
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.shield_send_warn_title)
                        .setMessage(getString(R.string.shield_send_warn_body, category))
                        .setPositiveButton(R.string.shield_action_send_anyway, (d, w) -> {
                            if (binding != null && peerPubBytes != null) {
                                binding.messageInput.setText("");
                                viewModel.sendMessage(peerPubBytes, clean);
                            }
                        })
                        .setNegativeButton(R.string.shield_action_edit, null)
                        .show();
                return;
            }
        }
        binding.messageInput.setText("");
        viewModel.sendMessage(peerPubBytes, clean);
    }

    private void openContactPreview() {
        if (peerPubHex == null) {
            return;
        }
        Bundle args = new Bundle();
        args.putString(PersonPreviewFragment.ARG_PUBLIC_KEY_HEX, peerPubHex);
        NavHostFragment.findNavController(this).navigate(R.id.action_global_personPreview, args);
    }

    private void confirmDeleteConversation() {
        if (peerPubHex == null) {
            return;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.chat_confirm_delete_title)
                .setMessage(R.string.chat_confirm_delete_body)
                .setPositiveButton(R.string.chat_delete_confirm_action, (d, w) -> {
                    viewModel.deleteConversation(peerPubHex);
                    NavHostFragment.findNavController(this).navigateUp();
                })
                .setNegativeButton(R.string.action_cancel_request, null)
                .show();
    }

    @Nullable
    private static Contact findContact(
            @Nullable List<Contact> contacts,
            @NonNull String pubHex) {
        if (contacts == null) {
            return null;
        }
        for (Contact c : contacts) {
            if (Hex.encode(c.getPublicKey()).equals(pubHex)) {
                return c;
            }
        }
        return null;
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
