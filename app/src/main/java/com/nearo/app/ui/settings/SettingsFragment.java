package com.nearo.app.ui.settings;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.fragment.NavHostFragment;

import com.nearo.app.AppContainer;
import com.nearo.app.BuildConfig;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.databinding.FragmentSettingsBinding;
import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.spike.SpikeActivity;
import com.nearo.app.ui.common.AvatarCatalog;
import com.nearo.app.ui.onboarding.OnboardingViewModel;

/**
 * Profile and settings screen accessed from the top app bar ({@code uiux.md} §9.1, §10.9,
 * {@code ui-implementation-map.md} §8 #6).
 */
public class SettingsFragment extends Fragment {

    @Nullable
    private FragmentSettingsBinding binding;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentSettingsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (binding == null) {
            return;
        }

        binding.toolbar.setNavigationOnClickListener(v ->
                NavHostFragment.findNavController(this).navigateUp());

        binding.btnShowQr.setOnClickListener(v ->
                NavHostFragment.findNavController(this).navigate(R.id.action_global_qrShow));

        AppContainer container = ((NearoApp) requireActivity().getApplication()).getContainer();
        OnboardingViewModel viewModel = new ViewModelProvider(
                requireActivity(),
                new OnboardingViewModel.Factory(
                        container.getProfileRepository(),
                        container.getExecutors()))
                .get(OnboardingViewModel.class);

        if (BuildConfig.DEBUG) {
            binding.btnOpenSpike.setVisibility(View.VISIBLE);
            binding.btnOpenSpike.setOnClickListener(v ->
                    startActivity(new Intent(requireContext(), SpikeActivity.class)));
        }

        viewModel.getHomeSummary().observe(getViewLifecycleOwner(), outcome -> {
            if (binding == null || outcome == null || outcome.isFailure()) {
                return;
            }
            OnboardingViewModel.HomeSummary summary = outcome.requireValue();
            if (summary == null) {
                return;
            }
            LocalProfile profile = summary.profile;
            binding.settingsDisplayName.setText(profile.getDisplayName());
            if (profile.getBio().isEmpty()) {
                binding.settingsBio.setVisibility(View.GONE);
            } else {
                binding.settingsBio.setVisibility(View.VISIBLE);
                binding.settingsBio.setText(profile.getBio());
            }
            binding.settingsAvatar.setImageResource(AvatarCatalog.drawableFor(profile.getAvatarId()));
            binding.settingsAvatar.setContentDescription(
                    getString(AvatarCatalog.descriptionFor(profile.getAvatarId())));
            binding.settingsSafetyNumber.setText(summary.safetyNumber);
        });

        viewModel.loadHomeSummary();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
