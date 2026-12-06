package com.nearo.app.ui.home;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.nearo.app.AppContainer;
import com.nearo.app.BuildConfig;
import com.nearo.app.NearoApp;
import com.nearo.app.databinding.FragmentHomePlaceholderBinding;
import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.spike.SpikeActivity;
import com.nearo.app.ui.common.AvatarCatalog;
import com.nearo.app.ui.onboarding.OnboardingViewModel;

/**
 * Post-onboarding Phase 2 summary screen displaying the local profile and safety number while
 * Discovery, Connections, and Chat screens are built in Phases 3–5.
 */
public class HomePlaceholderFragment extends Fragment {

    @Nullable
    private FragmentHomePlaceholderBinding binding;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentHomePlaceholderBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (binding == null) {
            return;
        }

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
            binding.homeDisplayName.setText(profile.getDisplayName());
            if (profile.getBio().isEmpty()) {
                binding.homeBio.setVisibility(View.GONE);
            } else {
                binding.homeBio.setVisibility(View.VISIBLE);
                binding.homeBio.setText(profile.getBio());
            }
            binding.homeAvatar.setImageResource(AvatarCatalog.drawableFor(profile.getAvatarId()));
            binding.homeAvatar.setContentDescription(
                    getString(AvatarCatalog.descriptionFor(profile.getAvatarId())));
            binding.homeSafetyNumber.setText(summary.safetyNumber);
        });

        viewModel.loadHomeSummary();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
