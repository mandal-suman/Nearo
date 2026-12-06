package com.nearo.app.ui.onboarding;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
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
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;

import com.nearo.app.R;
import com.nearo.app.databinding.FragmentPermissionsBinding;
import com.nearo.app.transport.ble.BleCapabilityChecker;

import java.util.ArrayList;
import java.util.List;

/**
 * Explains Bluetooth and notification permissions before launching system prompts, and handles
 * granted, denied-once, and permanently-denied states ({@code uiux.md} §10.3).
 */
public class PermissionsFragment extends Fragment {

    @Nullable
    private FragmentPermissionsBinding binding;
    private boolean permanentlyDenied = false;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestMultiplePermissions(),
                    results -> evaluateAfterPrompt());

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentPermissionsBinding.inflate(inflater, container, false);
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

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            binding.notificationsNote.setVisibility(View.GONE);
        }

        binding.btnPrimaryPermissionAction.setOnClickListener(v -> {
            if (permanentlyDenied) {
                openAppSettings();
            } else {
                requestPermissions();
            }
        });

        binding.btnContinueWithoutBluetooth.setOnClickListener(v ->
                NavHostFragment.findNavController(this)
                        .navigate(R.id.action_permissions_to_bluetoothState));
    }

    @Override
    public void onResume() {
        super.onResume();
        if (BleCapabilityChecker.hasBlePermissions(requireContext())) {
            routeOnGranted();
        }
    }

    private void requestPermissions() {
        List<String> needed = new ArrayList<>();
        addIfMissing(needed, Manifest.permission.BLUETOOTH_SCAN);
        addIfMissing(needed, Manifest.permission.BLUETOOTH_ADVERTISE);
        addIfMissing(needed, Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            addIfMissing(needed, Manifest.permission.POST_NOTIFICATIONS);
        }
        if (needed.isEmpty()) {
            routeOnGranted();
            return;
        }
        permissionLauncher.launch(needed.toArray(new String[0]));
    }

    private void addIfMissing(@NonNull List<String> list, @NonNull String permission) {
        if (ContextCompat.checkSelfPermission(requireContext(), permission)
                != PackageManager.PERMISSION_GRANTED) {
            list.add(permission);
        }
    }

    private void evaluateAfterPrompt() {
        if (binding == null || !isAdded()) {
            return;
        }
        if (BleCapabilityChecker.hasBlePermissions(requireContext())) {
            routeOnGranted();
            return;
        }

        boolean canAskAgain = shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_SCAN)
                || shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_ADVERTISE)
                || shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT);

        permanentlyDenied = !canAskAgain;
        binding.permissionFeedbackText.setVisibility(View.VISIBLE);
        binding.btnContinueWithoutBluetooth.setVisibility(View.VISIBLE);

        if (permanentlyDenied) {
            binding.permissionFeedbackText.setText(R.string.permissions_denied_permanently);
            binding.btnPrimaryPermissionAction.setText(R.string.action_open_app_settings);
        } else {
            binding.permissionFeedbackText.setText(R.string.permissions_denied_once);
            binding.btnPrimaryPermissionAction.setText(R.string.action_continue_permissions);
        }
    }

    private void routeOnGranted() {
        if (!isAdded()) {
            return;
        }
        BleCapabilityChecker.Status status = BleCapabilityChecker.check(requireContext());
        if (status == BleCapabilityChecker.Status.READY) {
            NavHostFragment.findNavController(this)
                    .navigate(R.id.action_permissions_to_homePlaceholder);
        } else {
            NavHostFragment.findNavController(this)
                    .navigate(R.id.action_permissions_to_bluetoothState);
        }
    }

    private void openAppSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
        startActivity(intent);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
