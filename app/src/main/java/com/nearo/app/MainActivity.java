package com.nearo.app;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.nearo.app.databinding.ActivityMainBinding;
import com.nearo.app.spike.SpikeBleService;
import com.nearo.app.spike.SpikeProtocol;
import com.nearo.app.spike.SpikeState;
import com.nearo.app.util.NLog;

import java.util.ArrayList;
import java.util.List;

/**
 * Throwaway Phase 1 spike Activity hosting controls to verify BLE advertising, scanning,
 * GATT connect/MTU/chunking, and 100-cycle exchange reliability on real phones.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "SpikeActivity";

    private ActivityMainBinding binding;
    @Nullable private SpikeBleService spikeService;
    private boolean serviceBound = false;
    private ArrayAdapter<String> peerAdapter;
    private final List<String> peerLabels = new ArrayList<>();

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestMultiplePermissions(),
                    results -> {
                        NLog.d(TAG, "Permission prompt resolved: count=" + results.size());
                        if (spikeService != null) {
                            spikeService.refreshCapabilities();
                        }
                    });

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            spikeService = ((SpikeBleService.LocalBinder) binder).getService();
            serviceBound = true;
            spikeService.getState().observe(MainActivity.this, MainActivity.this::renderState);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            serviceBound = false;
            spikeService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.main, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        peerAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, peerLabels);
        peerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.peerSpinner.setAdapter(peerAdapter);

        wireControls();
        ensureServiceStartedAndBound();
    }

    @Override
    protected void onDestroy() {
        if (serviceBound) {
            unbindService(serviceConnection);
            serviceBound = false;
        }
        binding = null;
        super.onDestroy();
    }

    private void wireControls() {
        binding.btnPermissions.setOnClickListener(v -> requestNeededPermissions());

        binding.advertLayoutGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (spikeService == null) return;
            SpikeProtocol.AdvertLayout layout = checkedId == R.id.radioOptionB
                    ? SpikeProtocol.AdvertLayout.OPTION_B_UUID_AND_SCAN_RESPONSE
                    : SpikeProtocol.AdvertLayout.OPTION_A_SERVICE_DATA;
            spikeService.setAdvertLayout(layout);
        });

        binding.checkWriteWithResp.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (spikeService != null) {
                spikeService.setWriteWithResponse(isChecked);
            }
        });

        binding.btnAdvertise.setOnClickListener(v -> {
            if (spikeService != null) spikeService.toggleAdvertise();
        });

        binding.btnScan.setOnClickListener(v -> {
            if (spikeService != null) spikeService.toggleScan();
        });

        binding.btnConnect.setOnClickListener(v -> {
            if (spikeService != null) {
                spikeService.connectToPeer(binding.peerSpinner.getSelectedItemPosition());
            }
        });

        binding.btnDisconnect.setOnClickListener(v -> {
            if (spikeService != null) spikeService.disconnectGatt();
        });

        binding.btnSend1Kb.setOnClickListener(v -> {
            if (spikeService != null) spikeService.sendTest1KbFrame();
        });

        binding.btnSend4Kb.setOnClickListener(v -> {
            if (spikeService != null) spikeService.sendTest4KbFrame();
        });

        binding.btnRunCycles.setOnClickListener(v -> {
            if (spikeService != null) {
                spikeService.startHundredCycles(binding.peerSpinner.getSelectedItemPosition());
            }
        });

        binding.btnStopCycles.setOnClickListener(v -> {
            if (spikeService != null) spikeService.stopCycles();
        });

        binding.btnCopyLog.setOnClickListener(v -> copySpikeLog());

        binding.btnClearLog.setOnClickListener(v -> {
            if (spikeService != null) spikeService.clearLog();
        });
    }

    private void ensureServiceStartedAndBound() {
        // Bind first without promoting to a connectedDevice foreground service; promotion happens
        // only after BLE runtime permissions are granted (required on Android 14+).
        Intent intent = new Intent(this, SpikeBleService.class);
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE);
    }

    private void requestNeededPermissions() {
        List<String> needed = new ArrayList<>();
        addIfMissing(needed, Manifest.permission.BLUETOOTH_SCAN);
        addIfMissing(needed, Manifest.permission.BLUETOOTH_ADVERTISE);
        addIfMissing(needed, Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            addIfMissing(needed, Manifest.permission.POST_NOTIFICATIONS);
        }
        if (needed.isEmpty()) {
            if (spikeService != null) {
                spikeService.refreshCapabilities();
            }
            return;
        }
        permissionLauncher.launch(needed.toArray(new String[0]));
    }

    private void addIfMissing(@NonNull List<String> list, @NonNull String permission) {
        if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
            list.add(permission);
        }
    }

    private void copySpikeLog() {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null || binding == null) {
            return;
        }
        String text = binding.statusText.getText() + "\n\n" + binding.logView.getText();
        clipboard.setPrimaryClip(ClipData.newPlainText("Nearo Spike Log", text));
        Toast.makeText(this, R.string.spike_log_copied, Toast.LENGTH_SHORT).show();
    }

    private void renderState(@NonNull SpikeState state) {
        if (binding == null) {
            return;
        }
        String summary = "BLE=" + state.bluetoothSupported
                + " BT_ON=" + state.bluetoothEnabled
                + " MultiAdv=" + state.multiAdvertiseSupported
                + "\nLink=" + state.linkState
                + " ClientMTU=" + state.clientMtu
                + " ServerMTU=" + state.serverMtu
                + " Err133=" + state.error133Count
                + "\nCycles: " + state.cycleSummary;
        binding.statusText.setText(summary);

        binding.btnAdvertise.setText(state.advertising
                ? R.string.spike_stop_advertise
                : R.string.spike_start_advertise);
        binding.btnScan.setText(state.scanning
                ? R.string.spike_stop_scan
                : R.string.spike_start_scan);

        peerLabels.clear();
        for (SpikeState.DiscoveredPeer peer : state.peers) {
            peerLabels.add(peer.toString());
        }
        peerAdapter.notifyDataSetChanged();

        binding.logView.setText(state.logText);
    }
}
