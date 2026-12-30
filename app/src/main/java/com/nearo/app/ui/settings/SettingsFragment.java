package com.nearo.app.ui.settings;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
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
import com.nearo.app.crypto.DeviceRiskSignal;
import com.nearo.app.crypto.DeviceSecurityPosture;
import com.nearo.app.crypto.KeySecurityLevel;
import com.nearo.app.data.prefs.LocalSettingsStore;
import com.nearo.app.databinding.FragmentSettingsBinding;
import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.security.update.AndroidUpdateVerificationHelper;
import com.nearo.app.service.NearoForegroundService;
import com.nearo.app.ui.common.AvatarCatalog;
import com.nearo.app.ui.onboarding.OnboardingViewModel;
import com.nearo.app.ui.onboarding.ProfileSetupFragment;
import com.nearo.app.util.Outcome;

/**
 * Profile, discovery/visibility, privacy/blocking, appearance, and About screen
 * ({@code uiux.md} §§10.9-10.10, {@code project.md} §8.5).
 */
public class SettingsFragment extends Fragment {

    private static final int[] TIMEOUT_OPTIONS = {5, 10, 15, 30};

    @Nullable private FragmentSettingsBinding binding;
    private OnboardingViewModel onboardingViewModel;
    private SettingsViewModel settingsViewModel;
    private AppContainer appContainer;
    @Nullable private Uri pendingManifestUri;
    private boolean updatingSwitch = false;
    private boolean updatingShieldSwitch = false;
    private boolean updatingShieldProfanitySwitch = false;
    private boolean updatingLanSwitch = false;

    private final ActivityResultLauncher<String[]> apkPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                Uri manifestUri = pendingManifestUri;
                pendingManifestUri = null;
                if (uri == null || manifestUri == null || appContainer == null || !isAdded()) {
                    return;
                }
                appContainer.getExecutors().db().execute(() -> {
                    Outcome<AndroidUpdateVerificationHelper.VerificationResult> result =
                            appContainer.getUpdateVerificationHelper()
                                    .verifyOfflineUpdate(manifestUri, uri);
                    if (!isAdded()) {
                        return;
                    }
                    requireActivity().runOnUiThread(() -> showUpdateVerificationResult(result));
                });
            });

    private final ActivityResultLauncher<String[]> manifestPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null || !isAdded()) {
                    return;
                }
                pendingManifestUri = uri;
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.settings_verify_update_pick_apk_title)
                        .setMessage(R.string.settings_verify_update_pick_apk_body)
                        .setPositiveButton(R.string.action_continue, (d, w) ->
                                apkPickerLauncher.launch(new String[]{
                                        "application/vnd.android.package-archive", "*/*"}))
                        .setNegativeButton(R.string.action_cancel_request, (d, w) ->
                                pendingManifestUri = null)
                        .show();
            });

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
        this.appContainer = container;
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
                        container.getDevicePostureProvider()::evaluateCurrentPosture,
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
        if (appContainer != null && appContainer.getEditionTransportHooks().isLanSupported()) {
            boolean lanEnabled = appContainer.getSettingsStore().isLanDiscoveryEnabled();
            binding.rowLanDiscovery.setVisibility(View.VISIBLE);
            updatingLanSwitch = true;
            binding.switchLanDiscovery.setChecked(lanEnabled);
            updatingLanSwitch = false;
            binding.settingsLanSummary.setText(lanEnabled
                    ? R.string.settings_lan_subtitle_on
                    : R.string.settings_lan_subtitle_off);
            binding.rowLanDiscovery.setOnClickListener(v -> showLanInfoDialog());
            binding.switchLanDiscovery.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (!updatingLanSwitch && appContainer != null) {
                    appContainer.setLanDiscoveryEnabled(isChecked);
                    binding.settingsLanSummary.setText(isChecked
                            ? R.string.settings_lan_subtitle_on
                            : R.string.settings_lan_subtitle_off);
                }
            });
        } else {
            binding.rowLanDiscovery.setVisibility(View.GONE);
        }
        binding.rowBlockedKeys.setOnClickListener(v ->
                NavHostFragment.findNavController(this).navigate(R.id.action_settings_to_connections));
        binding.rowDeviceSecurity.setOnClickListener(v -> showDeviceSecurityDialog());
        binding.rowShield.setOnClickListener(v -> showShieldInfoDialog());
        binding.switchShieldEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!updatingShieldSwitch) {
                settingsViewModel.setShieldEnabled(isChecked);
            }
        });
        binding.switchShieldProfanity.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!updatingShieldProfanitySwitch) {
                settingsViewModel.setShieldProfanityWarn(isChecked);
            }
        });
        binding.rowDeleteAllData.setOnClickListener(v -> showDeleteAllDataDialog());
        binding.rowTheme.setOnClickListener(v -> showThemeDialog());
        binding.rowVerifyUpdate.setOnClickListener(v -> startOfflineUpdateVerification());

        binding.settingsAboutVersion.setText(
                getString(R.string.settings_about_version, BuildConfig.VERSION_NAME));

        DebugToolsEntry.bindSpikeButton(binding.btnOpenSpike);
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

        settingsViewModel.getShieldEnabled().observe(getViewLifecycleOwner(), enabled -> {
            if (binding == null || enabled == null) {
                return;
            }
            updatingShieldSwitch = true;
            binding.switchShieldEnabled.setChecked(enabled);
            updatingShieldSwitch = false;
            binding.settingsShieldSummary.setText(enabled
                    ? R.string.settings_shield_subtitle_on
                    : R.string.settings_shield_subtitle_off);
            binding.rowShieldProfanity.setVisibility(enabled ? View.VISIBLE : View.GONE);
        });

        settingsViewModel.getShieldProfanityWarn().observe(getViewLifecycleOwner(), enabled -> {
            if (binding == null || enabled == null) {
                return;
            }
            updatingShieldProfanitySwitch = true;
            binding.switchShieldProfanity.setChecked(enabled);
            updatingShieldProfanitySwitch = false;
        });

        settingsViewModel.getDevicePosture().observe(getViewLifecycleOwner(), posture -> {
            if (binding == null || posture == null) {
                return;
            }
            binding.settingsKeySecurityValue.setText(keySecurityLabelFor(posture.getKeySecurityLevel()));
            int count = posture.getRiskSignals().size();
            binding.settingsDeviceWarnings.setVisibility(View.VISIBLE);
            if (count == 0) {
                binding.settingsDeviceWarnings.setText(R.string.settings_device_security_no_warnings);
            } else if (count == 1) {
                binding.settingsDeviceWarnings.setText(R.string.settings_device_security_warning_one);
            } else {
                binding.settingsDeviceWarnings.setText(
                        getString(R.string.settings_device_security_warning_many, count));
            }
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

    private void showLanInfoDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_lan_info_title)
                .setMessage(R.string.settings_lan_info_body)
                .setPositiveButton(R.string.action_close, null)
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

    private void showDeviceSecurityDialog() {
        DeviceSecurityPosture posture = settingsViewModel.getDevicePosture().getValue();
        if (posture == null) {
            return;
        }
        StringBuilder body = new StringBuilder();
        body.append(getString(
                R.string.settings_device_security_dialog_level,
                getString(keySecurityLabelFor(posture.getKeySecurityLevel()))));
        body.append("\n\n");
        if (posture.hasWarnings()) {
            body.append(getString(R.string.settings_device_security_dialog_signals)).append('\n');
            for (DeviceRiskSignal signal : posture.getRiskSignals()) {
                body.append(getString(riskSignalLabelFor(signal))).append('\n');
            }
            body.append('\n');
        }
        body.append(getString(R.string.settings_device_security_dialog_note));

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_device_security_title)
                .setMessage(body.toString())
                .setPositiveButton(R.string.action_close, null)
                .show();
    }

    private int keySecurityLabelFor(@NonNull KeySecurityLevel level) {
        switch (level) {
            case STRONGBOX:
                return R.string.settings_key_level_strongbox;
            case TRUSTED_ENVIRONMENT:
                return R.string.settings_key_level_tee;
            case SOFTWARE:
                return R.string.settings_key_level_software;
            case UNKNOWN:
            default:
                return R.string.settings_key_level_unknown;
        }
    }

    private int riskSignalLabelFor(@NonNull DeviceRiskSignal signal) {
        switch (signal) {
            case SOFTWARE_ONLY_KEYSTORE:
                return R.string.settings_risk_software_keystore;
            case KEY_LEVEL_UNKNOWN:
                return R.string.settings_risk_key_level_unknown;
            case DEBUGGER_ATTACHED:
                return R.string.settings_risk_debugger;
            case DEBUGGABLE_BUILD:
                return R.string.settings_risk_debuggable_build;
            case TEST_KEYS_BUILD:
                return R.string.settings_risk_test_keys;
            case EMULATOR_INDICATORS:
                return R.string.settings_risk_emulator;
            case ROOT_BINARY_PRESENT:
            default:
                return R.string.settings_risk_root_binary;
        }
    }

    private void showShieldInfoDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_shield_info_title)
                .setMessage(R.string.settings_shield_info_body)
                .setPositiveButton(R.string.action_close, null)
                .show();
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

    private void startOfflineUpdateVerification() {
        if (appContainer == null || !isAdded()) {
            return;
        }
        if (!appContainer.getUpdateVerificationHelper().isTrustRootConfigured()) {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.settings_verify_update_unconfigured_title)
                    .setMessage(R.string.settings_verify_update_unconfigured_body)
                    .setPositiveButton(R.string.action_close, null)
                    .show();
            return;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_verify_update_pick_manifest_title)
                .setMessage(R.string.settings_verify_update_pick_manifest_body)
                .setPositiveButton(R.string.action_continue, (d, w) ->
                        manifestPickerLauncher.launch(new String[]{"*/*"}))
                .setNegativeButton(R.string.action_cancel_request, null)
                .show();
    }

    private void showUpdateVerificationResult(
            @NonNull Outcome<AndroidUpdateVerificationHelper.VerificationResult> outcome) {
        if (!isAdded()) {
            return;
        }
        if (outcome.isSuccess() && outcome.requireValue() != null) {
            String ver = outcome.requireValue().getManifest().getVersionName();
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.settings_verify_update_passed_title)
                    .setMessage(getString(R.string.settings_verify_update_passed_body, ver))
                    .setPositiveButton(R.string.action_close, null)
                    .show();
        } else {
            String reason = outcome.getMessage() != null ? outcome.getMessage() : "verification_failed";
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.settings_verify_update_failed_title)
                    .setMessage(getString(R.string.settings_verify_update_failed_body, reason))
                    .setPositiveButton(R.string.action_close, null)
                    .show();
        }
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
