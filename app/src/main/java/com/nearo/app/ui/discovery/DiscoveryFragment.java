package com.nearo.app.ui.discovery;

import android.Manifest;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.fragment.NavHostFragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.nearo.app.AppContainer;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.databinding.FragmentDiscoveryBinding;
import com.nearo.app.domain.discovery.DiscoverySessionState;
import com.nearo.app.service.NearoForegroundService;
import com.nearo.app.transport.ble.BleCapabilityChecker;
import com.nearo.app.ui.connections.PersonPreviewFragment;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Nearby Discovery screen ({@code uiux.md} §10.4, {@code project.md} §5A.B).
 *
 * <p>Implements every required state: initial, discovering (populated/empty), paused,
 * Bluetooth disabled, permission denied, BLE unsupported, advertising unsupported, and failure.
 */
public class DiscoveryFragment extends Fragment {

    @Nullable private FragmentDiscoveryBinding binding;
    private DiscoveryViewModel viewModel;
    private NearbyPeerAdapter peerAdapter;
    private boolean updatingSwitchProgrammatically = false;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestMultiplePermissions(),
                    results -> refreshEnvironmentAndMaybeStart());

    private final ActivityResultLauncher<Intent> enableBtLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> refreshEnvironment());

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentDiscoveryBinding.inflate(inflater, container, false);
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
                new DiscoveryViewModel.Factory(
                        container.getDiscoveryManager(),
                        container.getSettingsStore()))
                .get(DiscoveryViewModel.class);

        peerAdapter = new NearbyPeerAdapter(peer -> {
            Bundle args = new Bundle();
            args.putString(PersonPreviewFragment.ARG_PEER_HANDLE, peer.getHandle().getId());
            args.putString(PersonPreviewFragment.ARG_OPAQUE_LABEL, peer.getOpaqueLabel());
            args.putString(PersonPreviewFragment.ARG_PROXIMITY, peer.getProximity().name());
            NavHostFragment.findNavController(this).navigate(
                    R.id.action_global_personPreview, args);
        });
        binding.nearbyRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.nearbyRecyclerView.setAdapter(peerAdapter);

        binding.switchDiscoverable.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingSwitchProgrammatically) {
                return;
            }
            viewModel.setDiscoverable(isChecked);
        });

        binding.btnRefresh.setOnClickListener(v -> viewModel.refreshNow());
        binding.btnPauseStop.setOnClickListener(v -> {
            viewModel.pauseSession();
            NearoForegroundService.stopDiscovery(requireContext());
        });

        viewModel.getState().observe(getViewLifecycleOwner(), this::renderState);
        refreshEnvironment();
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshEnvironment();
    }

    private void refreshEnvironment() {
        if (!isAdded()) {
            return;
        }
        BleCapabilityChecker.Status cap = BleCapabilityChecker.check(requireContext());
        boolean advSupported = cap != BleCapabilityChecker.Status.ADVERTISING_UNSUPPORTED
                && cap != BleCapabilityChecker.Status.BLE_UNSUPPORTED;
        DiscoverySessionState.Status envError = mapCapabilityToError(cap);
        viewModel.updateEnvironment(advSupported, envError);
    }

    private void refreshEnvironmentAndMaybeStart() {
        refreshEnvironment();
        if (isAdded() && BleCapabilityChecker.hasBlePermissions(requireContext())) {
            BleCapabilityChecker.Status cap = BleCapabilityChecker.check(requireContext());
            if (cap == BleCapabilityChecker.Status.READY
                    || cap == BleCapabilityChecker.Status.ADVERTISING_UNSUPPORTED) {
                NearoForegroundService.startDiscovery(requireContext());
            }
        }
    }

    private void startDiscoveryFlow() {
        if (!isAdded()) {
            return;
        }
        BleCapabilityChecker.Status cap = BleCapabilityChecker.check(requireContext());
        if (cap == BleCapabilityChecker.Status.BLE_UNSUPPORTED) {
            refreshEnvironment();
            return;
        }
        if (cap == BleCapabilityChecker.Status.PERMISSION_DENIED) {
            requestBlePermissions();
            return;
        }
        if (cap == BleCapabilityChecker.Status.BLUETOOTH_DISABLED) {
            enableBluetooth();
            return;
        }
        NearoForegroundService.startDiscovery(requireContext());
    }

    private void requestBlePermissions() {
        List<String> needed = new ArrayList<>();
        needed.add(Manifest.permission.BLUETOOTH_SCAN);
        needed.add(Manifest.permission.BLUETOOTH_ADVERTISE);
        needed.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        permissionLauncher.launch(needed.toArray(new String[0]));
    }

    private void enableBluetooth() {
        try {
            enableBtLauncher.launch(BleCapabilityChecker.createEnableBluetoothIntent());
        } catch (SecurityException ex) {
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        }
    }

    private void openAppSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
        startActivity(intent);
    }

    private void renderState(@NonNull DiscoverySessionState state) {
        if (binding == null) {
            return;
        }

        updatingSwitchProgrammatically = true;
        binding.switchDiscoverable.setChecked(state.isDiscoverable());
        binding.switchDiscoverable.setEnabled(state.isAdvertisingSupported());
        updatingSwitchProgrammatically = false;

        binding.discoverableSubtitle.setText(state.isDiscoverable()
                ? R.string.discovery_discoverable_on
                : R.string.discovery_discoverable_off);

        binding.advUnsupportedBanner.setVisibility(
                !state.isAdvertisingSupported()
                        && state.getStatus() != DiscoverySessionState.Status.BLE_UNSUPPORTED
                        ? View.VISIBLE
                        : View.GONE);

        boolean discovering = state.getStatus() == DiscoverySessionState.Status.DISCOVERING;
        binding.scanProgress.setVisibility(discovering ? View.VISIBLE : View.GONE);
        binding.btnRefresh.setVisibility(discovering ? View.VISIBLE : View.GONE);
        binding.btnPauseStop.setVisibility(discovering ? View.VISIBLE : View.GONE);
        binding.sessionTimerText.setVisibility(
                discovering && state.getSessionRemainingMs() > 0 ? View.VISIBLE : View.GONE);

        if (discovering && state.getSessionRemainingMs() > 0) {
            binding.sessionTimerText.setText(getString(
                    R.string.discovery_timer_remaining,
                    formatDuration(state.getSessionRemainingMs())));
        }

        switch (state.getStatus()) {
            case DISCOVERING:
                binding.sessionStatusTitle.setText(R.string.discovery_state_scanning);
                peerAdapter.submitList(state.getPeers());
                if (state.getPeers().isEmpty()) {
                    showStateContainer(
                            R.string.discovery_state_empty_title,
                            R.string.discovery_state_empty_body,
                            R.string.action_refresh,
                            v -> viewModel.refreshNow());
                } else {
                    showList();
                }
                break;

            case PAUSED:
                binding.sessionStatusTitle.setText(R.string.discovery_state_paused);
                showStateContainer(
                        R.string.discovery_state_paused,
                        R.string.discovery_state_paused_body,
                        R.string.action_resume_discovery,
                        v -> startDiscoveryFlow());
                break;

            case BLUETOOTH_DISABLED:
                binding.sessionStatusTitle.setText(R.string.bt_state_disabled_title);
                showStateContainer(
                        R.string.bt_state_disabled_title,
                        R.string.bt_state_disabled_body,
                        R.string.action_enable_bluetooth,
                        v -> enableBluetooth());
                break;

            case PERMISSION_DENIED:
                binding.sessionStatusTitle.setText(R.string.bt_state_permission_title);
                boolean permanent = !shouldShowRequestPermissionRationale(
                        Manifest.permission.BLUETOOTH_SCAN);
                showStateContainer(
                        R.string.bt_state_permission_title,
                        R.string.bt_state_permission_body,
                        permanent ? R.string.action_open_app_settings : R.string.action_continue_permissions,
                        v -> {
                            if (permanent) {
                                openAppSettings();
                            } else {
                                requestBlePermissions();
                            }
                        });
                break;

            case BLE_UNSUPPORTED:
                binding.sessionStatusTitle.setText(R.string.bt_state_unsupported_title);
                showStateContainer(
                        R.string.bt_state_unsupported_title,
                        R.string.bt_state_unsupported_body,
                        0,
                        null);
                break;

            case FAILED:
                binding.sessionStatusTitle.setText(R.string.discovery_state_failed);
                showStateContainer(
                        R.string.discovery_state_failed,
                        R.string.discovery_state_initial_body,
                        R.string.action_retry,
                        v -> startDiscoveryFlow());
                break;

            case INITIAL:
            default:
                binding.sessionStatusTitle.setText(R.string.discovery_state_initial);
                showStateContainer(
                        R.string.discovery_state_initial,
                        R.string.discovery_state_initial_body,
                        R.string.action_start_discovery,
                        v -> startDiscoveryFlow());
                break;
        }
    }

    private void showList() {
        if (binding == null) {
            return;
        }
        binding.discoveryStateContainer.setVisibility(View.GONE);
        binding.nearbyRecyclerView.setVisibility(View.VISIBLE);
    }

    private void showStateContainer(
            int titleRes,
            int bodyRes,
            int buttonRes,
            @Nullable View.OnClickListener action) {
        if (binding == null) {
            return;
        }
        binding.nearbyRecyclerView.setVisibility(View.GONE);
        binding.discoveryStateContainer.setVisibility(View.VISIBLE);
        binding.stateContainerTitle.setText(titleRes);
        binding.stateContainerBody.setText(bodyRes);
        if (buttonRes == 0 || action == null) {
            binding.btnStatePrimary.setVisibility(View.GONE);
        } else {
            binding.btnStatePrimary.setVisibility(View.VISIBLE);
            binding.btnStatePrimary.setText(buttonRes);
            binding.btnStatePrimary.setOnClickListener(action);
        }
    }

    @Nullable
    private static DiscoverySessionState.Status mapCapabilityToError(
            @NonNull BleCapabilityChecker.Status cap) {
        switch (cap) {
            case BLE_UNSUPPORTED:
                return DiscoverySessionState.Status.BLE_UNSUPPORTED;
            case BLUETOOTH_DISABLED:
                return DiscoverySessionState.Status.BLUETOOTH_DISABLED;
            case PERMISSION_DENIED:
                return DiscoverySessionState.Status.PERMISSION_DENIED;
            case ADVERTISING_UNSUPPORTED:
            case READY:
            default:
                return null;
        }
    }

    @NonNull
    private static String formatDuration(long millis) {
        long totalSeconds = Math.max(0L, millis / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
