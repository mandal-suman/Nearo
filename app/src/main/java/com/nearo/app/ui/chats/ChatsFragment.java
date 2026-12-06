package com.nearo.app.ui.chats;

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

import com.nearo.app.AppContainer;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.databinding.FragmentChatsBinding;
import com.nearo.app.domain.model.ConversationPreview;
import com.nearo.app.util.Hex;

import java.util.Collections;
import java.util.List;

/**
 * Chats tab listing encrypted 1:1 conversations sorted by latest activity ({@code uiux.md} §10.7).
 */
public class ChatsFragment extends Fragment {

    @Nullable private FragmentChatsBinding binding;
    private ChatViewModel viewModel;
    private ConversationListAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentChatsBinding.inflate(inflater, container, false);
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
                new ChatViewModel.Factory(
                        container.getChatManager(),
                        container.getChatRepository(),
                        container.getContactRepository(),
                        container.getSessionManager()))
                .get(ChatViewModel.class);

        adapter = new ConversationListAdapter(this::openConversation);
        binding.chatsRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.chatsRecyclerView.setAdapter(adapter);

        viewModel.observeConversations().observe(getViewLifecycleOwner(), previews -> {
            if (binding == null) {
                return;
            }
            List<ConversationPreview> list = previews != null ? previews : Collections.emptyList();
            adapter.submitList(list);
            boolean empty = list.isEmpty();
            binding.chatsEmptyContainer.setVisibility(empty ? View.VISIBLE : View.GONE);
            binding.chatsRecyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
        });
    }

    private void openConversation(@NonNull ConversationPreview preview) {
        Bundle args = new Bundle();
        args.putString(
                ConversationFragment.ARG_PEER_PUBLIC_KEY_HEX,
                Hex.encode(preview.getContact().getPublicKey()));
        NavHostFragment.findNavController(this).navigate(R.id.action_global_conversation, args);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
