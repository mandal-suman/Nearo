package com.nearo.app.ui.onboarding;

import android.content.Intent;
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
import androidx.navigation.fragment.NavHostFragment;

import com.nearo.app.R;
import com.nearo.app.databinding.FragmentBluetoothStateBinding;
import com.nearo.app.transport.ble.BleCapabilityChecker;

/**
 * Surfaces actionable Bluetooth hardware, power, permission, and advertising capability states
 * ({@code uiux.md} §10.4, §11.1, {@code ui-implementation-map.md} §8 #12).
 */
public class BluetoothStateFragment extends Fragment {

    @Nullable
    private FragmentBluetoothStateBinding binding;
    @NonNull
    private BleCapabilityChecker.Status currentStatus = BleCapabilityChecker.Status.READY;

    private final ActivityResultLauncher<Intent> enableBtLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> renderStatus());

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentBluetoothStateBinding.inflate(inflater, container, false);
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
        binding.btnBtSecondary.setOnClickListener(v -> renderStatus());
        renderStatus();
    }

    @Override
    public void onResume() {
        super.onResume();
        renderStatus();
    }

    private void renderStatus() {
        if (binding == null || !isAdded()) {
            return;
        }
        currentStatus = BleCapabilityChecker.check(requireContext());
        binding.btnBtSecondary.setVisibility(View.VISIBLE);

        switch (currentStatus) {
            case BLE_UNSUPPORTED:
                binding.btStateTitle.setText(R.string.bt_state_unsupported_title);
                binding.btStateBody.setText(R.string.bt_state_unsupported_body);
                binding.btnBtPrimary.setText(R.string.action_continue);
                binding.btnBtSecondary.setVisibility(View.GONE);
                binding.btnBtPrimary.setOnClickListener(v -> navigateHome());
                break;

            case PERMISSION_DENIED:
                binding.btStateTitle.setText(R.string.bt_state_permission_title);
                binding.btStateBody.setText(R.string.bt_state_permission_body);
                binding.btnBtPrimary.setText(R.string.action_continue_permissions);
                binding.btnBtPrimary.setOnClickListener(v ->
                        NavHostFragment.findNavController(this).navigateUp());
                break;

            case BLUETOOTH_DISABLED:
                binding.btStateTitle.setText(R.string.bt_state_disabled_title);
                binding.btStateBody.setText(R.string.bt_state_disabled_body);
                binding.btnBtPrimary.setText(R.string.action_enable_bluetooth);
                binding.btnBtPrimary.setOnClickListener(v -> enableBluetoothOrOpenSettings());
                break;

            case ADVERTISING_UNSUPPORTED:
                binding.btStateTitle.setText(R.string.bt_state_adv_unsupported_title);
                binding.btStateBody.setText(R.string.bt_state_adv_unsupported_body);
                binding.btnBtPrimary.setText(R.string.action_continue);
                binding.btnBtPrimary.setOnClickListener(v -> navigateHome());
                break;

            case READY:
            default:
                binding.btStateTitle.setText(R.string.bt_state_ready_title);
                binding.btStateBody.setText(R.string.bt_state_ready_body);
                binding.btnBtPrimary.setText(R.string.action_continue);
                binding.btnBtSecondary.setVisibility(View.GONE);
                binding.btnBtPrimary.setOnClickListener(v -> navigateHome());
                break;
        }
    }

    private void enableBluetoothOrOpenSettings() {
        try {
            enableBtLauncher.launch(BleCapabilityChecker.createEnableBluetoothIntent());
        } catch (SecurityException e) {
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        }
    }

    private void navigateHome() {
        if (!isAdded()) {
            return;
        }
        NavHostFragment.findNavController(this)
                .navigate(R.id.action_bluetoothState_to_homePlaceholder);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
