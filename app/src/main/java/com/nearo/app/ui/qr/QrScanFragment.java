package com.nearo.app.ui.qr;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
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
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.fragment.NavHostFragment;

import com.google.common.util.concurrent.ListenableFuture;
import com.nearo.app.AppContainer;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.databinding.FragmentQrScanBinding;
import com.nearo.app.domain.model.Contact;
import com.nearo.app.ui.common.WindowSecurityHelper;
import com.nearo.app.ui.connections.ConnectionsViewModel;
import com.nearo.app.util.Hex;
import com.nearo.app.util.NLog;
import com.nearo.app.util.Outcome;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Offline CameraX + ZXing QR verification scanner with lazy {@code CAMERA} permission handling
 * and {@code FLAG_SECURE} ({@code project.md} §5A.C, §8.5, §16).
 */
public class QrScanFragment extends Fragment {

    public static final String ARG_EXPECTED_PUB_HEX = "arg_expected_pub_hex";
    private static final String TAG = "QrScan";

    @Nullable private FragmentQrScanBinding binding;
    @Nullable private ExecutorService cameraExecutor;
    @Nullable private ProcessCameraProvider cameraProvider;
    @Nullable private String expectedPublicKeyHex;
    private ConnectionsViewModel viewModel;
    private boolean handledScan = false;
    private boolean permanentlyDenied = false;

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    granted -> evaluatePermissionState());

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentQrScanBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (binding == null) {
            return;
        }
        Bundle args = getArguments();
        if (args != null) {
            expectedPublicKeyHex = args.getString(ARG_EXPECTED_PUB_HEX);
        }

        binding.toolbar.setNavigationOnClickListener(v ->
                NavHostFragment.findNavController(this).navigateUp());

        AppContainer container = ((NearoApp) requireActivity().getApplication()).getContainer();
        viewModel = new ViewModelProvider(
                requireActivity(),
                new ConnectionsViewModel.Factory(
                        container.getSessionManager(),
                        container.getContactRepository()))
                .get(ConnectionsViewModel.class);

        cameraExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "nearo-qr-scan"));

        binding.btnCameraPermission.setOnClickListener(v -> {
            if (permanentlyDenied) {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
                startActivity(intent);
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
            }
        });

        evaluatePermissionState();
    }

    @Override
    public void onResume() {
        super.onResume();
        WindowSecurityHelper.enableSecureWindow(this);
        if (hasCameraPermission() && cameraProvider == null) {
            startCamera();
        }
    }

    @Override
    public void onPause() {
        WindowSecurityHelper.clearSecureWindow(this);
        super.onPause();
    }

    private void evaluatePermissionState() {
        if (binding == null || !isAdded()) {
            return;
        }
        if (hasCameraPermission()) {
            binding.cameraPermissionContainer.setVisibility(View.GONE);
            binding.cameraPreview.setVisibility(View.VISIBLE);
            startCamera();
        } else {
            binding.cameraPreview.setVisibility(View.GONE);
            binding.cameraPermissionContainer.setVisibility(View.VISIBLE);
            boolean canAsk = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
            permanentlyDenied = !canAsk && binding.btnCameraPermission.getTag() != null;
            binding.btnCameraPermission.setTag(Boolean.TRUE);
            if (permanentlyDenied) {
                binding.cameraPermissionBody.setText(R.string.qr_camera_denied);
                binding.btnCameraPermission.setText(R.string.action_open_app_settings);
            } else {
                binding.cameraPermissionBody.setText(R.string.qr_camera_permission_body);
                binding.btnCameraPermission.setText(R.string.action_continue_permissions);
            }
        }
    }

    private void startCamera() {
        if (binding == null || !isAdded()) {
            return;
        }
        ListenableFuture<ProcessCameraProvider> future =
                ProcessCameraProvider.getInstance(requireContext());
        future.addListener(() -> {
            if (binding == null || !isAdded()) {
                return;
            }
            try {
                cameraProvider = future.get();
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(binding.cameraPreview.getSurfaceProvider());

                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();
                if (cameraExecutor != null) {
                    analysis.setAnalyzer(cameraExecutor, this::analyzeFrame);
                }

                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(
                        getViewLifecycleOwner(),
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis);
            } catch (Exception e) {
                NLog.w(TAG, "Camera initialization failed: " + e.getClass().getSimpleName());
            }
        }, ContextCompat.getMainExecutor(requireContext()));
    }

    private void analyzeFrame(@NonNull ImageProxy image) {
        try {
            if (handledScan) {
                return;
            }
            ImageProxy.PlaneProxy[] planes = image.getPlanes();
            if (planes.length == 0) {
                return;
            }
            ByteBuffer yBuf = planes[0].getBuffer();
            byte[] yBytes = new byte[yBuf.remaining()];
            yBuf.get(yBytes);
            String raw = QrBitmapCodec.decodeYuvPlane(yBytes, image.getWidth(), image.getHeight());
            if (raw != null) {
                android.app.Activity activity = getActivity();
                if (activity != null) {
                    activity.runOnUiThread(() -> onQrDecoded(raw));
                }
            }
        } finally {
            image.close();
        }
    }

    private void onQrDecoded(@NonNull String rawQr) {
        if (binding == null || handledScan) {
            return;
        }
        Outcome<Fingerprint.QrPayload> parsed = Fingerprint.decodeQrPayload(rawQr);
        if (parsed.isFailure()) {
            binding.qrScanStatusText.setText(R.string.qr_scan_invalid);
            return;
        }
        Fingerprint.QrPayload payload = parsed.requireValue();
        byte[] scannedPub = payload.getPublicKey();

        if (expectedPublicKeyHex != null) {
            byte[] expected = Hex.decodeOrNull(expectedPublicKeyHex);
            if (expected == null || !Arrays.equals(expected, scannedPub)) {
                binding.qrScanStatusText.setText(R.string.qr_scan_mismatch);
                return;
            }
            handledScan = true;
            viewModel.markContactVerified(scannedPub);
            binding.qrScanStatusText.setText(
                    getString(R.string.qr_scan_verified_success, payload.getDisplayName()));
            return;
        }

        // General scan from Connections tab: match against existing accepted contact if present.
        Contact match = ((NearoApp) requireActivity().getApplication())
                .getContainer()
                .getContactRepository()
                .findByPublicKey(scannedPub);
        if (match == null) {
            binding.qrScanStatusText.setText(
                    getString(R.string.qr_scan_unknown_contact, payload.getDisplayName()));
            return;
        }
        handledScan = true;
        viewModel.markContactVerified(scannedPub);
        binding.qrScanStatusText.setText(
                getString(R.string.qr_scan_verified_success, match.getDisplayName()));
    }

    private boolean hasCameraPermission() {
        return ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onDestroyView() {
        if (cameraProvider != null) {
            cameraProvider.unbindAll();
            cameraProvider = null;
        }
        if (cameraExecutor != null) {
            cameraExecutor.shutdownNow();
            cameraExecutor = null;
        }
        binding = null;
        super.onDestroyView();
    }
}
