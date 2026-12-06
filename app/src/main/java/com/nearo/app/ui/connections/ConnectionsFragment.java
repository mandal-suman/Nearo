package com.nearo.app.ui.connections;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.nearo.app.databinding.FragmentConnectionsBinding;

/**
 * Connections tab placeholder until Phase 4 implements handshake and request consent ({@code uiux.md}
 * §10.6).
 */
public class ConnectionsFragment extends Fragment {

    @Nullable
    private FragmentConnectionsBinding binding;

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
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
