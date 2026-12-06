package com.nearo.app.ui.chats;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.nearo.app.databinding.FragmentChatsBinding;

/**
 * Chats tab placeholder until Phase 5 implements encrypted one-to-one messaging ({@code uiux.md}
 * §10.7).
 */
public class ChatsFragment extends Fragment {

    @Nullable
    private FragmentChatsBinding binding;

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
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
