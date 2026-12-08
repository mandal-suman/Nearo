package com.nearo.app.ui.settings;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.fragment.NavHostFragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.nearo.app.AppContainer;
import com.nearo.app.BuildConfig;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.data.prefs.LocalSettingsStore;
import com.nearo.app.databinding.FragmentSettingsBinding;
import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.service.NearoForegroundService;
import com.nearo.app.spike.SpikeActivity;
import com.nearo.app.ui.common.AvatarCatalog;
import com.nearo.app.ui.onboarding.OnboardingViewModel;
import com.nearo.app.ui.onboarding.ProfileSetupFragment;

/**
 * Profile, discovery/visibility, privacy/blocking, appearance, and About screen
 * ({@code uiux.md} §§10.9-10.10, {@code project.md} §8.5).
 */
public class SettingsFragment extends Fragment {

    private static final int[] TIMEOUT_OPTIONS = {5, 10, 15, 30};

    @Nullable private FragmentSettingsBinding binding;
    private OnboardingViewModel onboardingViewModel;
    private SettingsViewModel settingsViewModel;
    private boolean updatingSwitch = false;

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

        AppContainer container = ((NearoApp) requireActivity().getApplication()).getContainer();
        onboardingViewModel = new ViewModelProvider(
                requireActivity(),
                new OnboardingViewModel.Factory(
                        container.getProfileRepository(),
                        container.getExecutors()))
                .get(OnboardingViewModel.class);

        settingsViewModel = new ViewModelProvider(
                this,
                new SettingsViewModel.Factory(
                        container.getSettingsStore(),
                        container.getDiscoveryManager(),
                        container.getContactRepository(),
                        container.getExecutors(),
                        container::resetAllLocalData))
                .get(SettingsViewModel.class);

        wireClickListeners();
        observeViewModels();
        onboardingViewModel.loadHomeSummary();
        settingsViewModel.refreshSettings();
    }

    private void wireClickListeners() {
        if (binding == null) {
            return;
        }
        binding.rowEditProfile.setOnClickListener(v -> {
            Bundle args = new Bundle();
            args.putBoolean(ProfileSetupFragment.ARG_EDIT_MODE, true);
            NavHostFragment.findNavController(this)
                    .navigate(R.id.action_settings_to_editProfile, args);
        });

        binding.btnShowQr.setOnClickListener(v ->
                NavHostFragment.findNavController(this).navigate(R.id.action_global_qrShow));

        binding.switchSettingsDiscoverable.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!updatingSwitch) {
                settingsViewModel.setDiscoverable(isChecked);
            }
        });

        binding.rowSessionTimeout.setOnClickListener(v -> showSessionTimeoutDialog());
        binding.rowBatteryGuidance.setOnClickListener(v -> showBatteryGuidanceDialog());
        binding.rowBlockedKeys.setOnClickListener(v ->
                NavHostFragment.findNavController(this).navigate(R.id.action_settings_to_connections));
        binding.rowDeleteAllData.setOnClickListener(v -> showDeleteAllDataDialog());
        binding.rowTheme.setOnClickListener(v -> showThemeDialog());

        binding.settingsAboutVersion.setText(
                getString(R.string.settings_about_version, BuildConfig.VERSION_NAME));

        if (BuildConfig.DEBUG) {
            binding.btnOpenSpike.setVisibility(View.VISIBLE);
            binding.btnOpenSpike.setOnClickListener(v ->
                    startActivity(new Intent(requireContext(), SpikeActivity.class)));
        }
    }

    private void observeViewModels() {
        onboardingViewModel.getHomeSummary().observe(getViewLifecycleOwner(), outcome -> {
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

        settingsViewModel.getDiscoverable().observe(getViewLifecycleOwner(), enabled -> {
            if (binding == null || enabled == null) {
                return;
            }
            updatingSwitch = true;
            binding.switchSettingsDiscoverable.setChecked(enabled);
            updatingSwitch = false;
            binding.settingsDiscoverableSummary.setText(enabled
                    ? R.string.settings_discoverable_on_desc
                    : R.string.settings_discoverable_off_desc);
        });

        settingsViewModel.getSessionTimeoutMinutes().observe(getViewLifecycleOwner(), minutes -> {
            if (binding == null || minutes == null) {
                return;
            }
            binding.settingsTimeoutValue.setText(
                    getString(R.string.settings_session_timeout_value, minutes));
        });

        settingsViewModel.observeBlockedKeys().observe(getViewLifecycleOwner(), keys -> {
            if (binding == null) {
                return;
            }
            int count = keys != null ? keys.size() : 0;
            if (count == 0) {
                binding.settingsBlockedCount.setText(R.string.settings_blocked_keys_count_zero);
            } else if (count == 1) {
                binding.settingsBlockedCount.setText(R.string.settings_blocked_keys_count_one);
            } else {
                binding.settingsBlockedCount.setText(
                        getString(R.string.settings_blocked_keys_count_many, count));
            }
        });

        settingsViewModel.getThemeMode().observe(getViewLifecycleOwner(), mode -> {
            if (binding == null || mode == null) {
                return;
            }
            binding.settingsThemeValue.setText(themeLabelFor(mode));
        });

        settingsViewModel.getWiping().observe(getViewLifecycleOwner(), wiping -> {
            if (binding != null) {
                binding.rowDeleteAllData.setEnabled(!Boolean.TRUE.equals(wiping));
            }
        });

        settingsViewModel.getWipeCompleted().observe(getViewLifecycleOwner(), completed -> {
            if (Boolean.TRUE.equals(completed) && isAdded()) {
                settingsViewModel.clearWipeCompleted();
                NearoForegroundService.stopDiscovery(requireContext());
                onboardingViewModel.resetAfterWipe();
                NavHostFragment.findNavController(this)
                        .navigate(R.id.action_global_welcome_reset);
            }
        });
    }

    private void showSessionTimeoutDialog() {
        String[] labels = new String[]{
                getString(R.string.settings_timeout_option_5),
                getString(R.string.settings_timeout_option_10),
                getString(R.string.settings_timeout_option_15),
                getString(R.string.settings_timeout_option_30)
        };
        Integer current = settingsViewModel.getSessionTimeoutMinutes().getValue();
        int checked = 1;
        if (current != null) {
            for (int i = 0; i < TIMEOUT_OPTIONS.length; i++) {
                if (TIMEOUT_OPTIONS[i] == current) {
                    checked = i;
                    break;
                }
            }
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_session_timeout_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settingsViewModel.setSessionTimeoutMinutes(TIMEOUT_OPTIONS[which]);
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel_request, null)
                .show();
    }

    private void showBatteryGuidanceDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_battery_title)
                .setMessage(R.string.settings_battery_dialog_body)
                .setPositiveButton(R.string.action_open_battery_settings, (d, w) ->
                        openBatterySettings())
                .setNegativeButton(R.string.action_cancel_request, null)
                .show();
    }

    private void openBatterySettings() {
        Intent batteryIntent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        try {
            startActivity(batteryIntent);
        } catch (ActivityNotFoundException ignored) {
            Intent appSettings = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            appSettings.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
            startActivity(appSettings);
        }
    }

    private void showDeleteAllDataDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_delete_all_confirm_title)
                .setMessage(R.string.settings_delete_all_confirm_body)
                .setPositiveButton(R.string.action_delete_all_data, (d, w) ->
                        settingsViewModel.wipeAllLocalData())
                .setNegativeButton(R.string.action_cancel_request, null)
                .show();
    }

    private void showThemeDialog() {
        String[] labels = new String[]{
                getString(R.string.settings_theme_system),
                getString(R.string.settings_theme_light),
                getString(R.string.settings_theme_dark)
        };
        Integer current = settingsViewModel.getThemeMode().getValue();
        int checked = current != null ? current : LocalSettingsStore.THEME_SYSTEM;
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_theme_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    settingsViewModel.setThemeMode(which);
                    AppCompatDelegate.setDefaultNightMode(LocalSettingsStore.toNightMode(which));
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.action_cancel_request, null)
                .show();
    }

    private int themeLabelFor(int mode) {
        switch (mode) {
            case LocalSettingsStore.THEME_LIGHT:
                return R.string.settings_theme_light;
            case LocalSettingsStore.THEME_DARK:
                return R.string.settings_theme_dark;
            case LocalSettingsStore.THEME_SYSTEM:
            default:
                return R.string.settings_theme_system;
        }
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
