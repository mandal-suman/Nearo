package com.nearo.app.ui.qr;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;

import com.nearo.app.AppContainer;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.crypto.Fingerprint;
import com.nearo.app.databinding.FragmentQrShowBinding;
import com.nearo.app.domain.model.LocalProfile;
import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.util.Outcome;

/**
 * Displays the user's QR verification code (protocol version, public key, display name) and
 * 40-digit safety number with {@code FLAG_SECURE} enforced ({@code project.md} §8.5).
 */
public class QrShowFragment extends Fragment {

    private static final int QR_BITMAP_PX = 512;

    @Nullable private FragmentQrShowBinding binding;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentQrShowBinding.inflate(inflater, container, false);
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
        binding.btnOpenQrScanner.setOnClickListener(v ->
                NavHostFragment.findNavController(this).navigate(R.id.action_global_qrScan));

        AppContainer container = ((NearoApp) requireActivity().getApplication()).getContainer();
        container.getExecutors().db().execute(() -> {
            LocalProfile profile = container.getProfileRepository().getProfile();
            Outcome<byte[]> pubOutcome = container.getProfileRepository().getOrCreatePublicKey();
            if (pubOutcome.isFailure()) {
                return;
            }
            byte[] pub = pubOutcome.requireValue();
            String safetyNumber = Fingerprint.safetyNumber(pub);
            String name = profile.getDisplayName().isEmpty()
                    ? "Nearo user"
                    : profile.getDisplayName();
            Outcome<String> qrOutcome = Fingerprint.encodeQrPayload(
                    ProtocolConstants.PROTOCOL_VERSION, pub, name);
            if (qrOutcome.isFailure()) {
                return;
            }
            Bitmap bmp = QrBitmapCodec.encodeBitmap(qrOutcome.requireValue(), QR_BITMAP_PX);
            container.getExecutors().postToMain(() -> {
                if (binding == null) {
                    return;
                }
                binding.qrDisplayName.setText(name);
                binding.qrSafetyNumber.setText(safetyNumber);
                if (bmp != null) {
                    binding.qrBitmapView.setImageBitmap(bmp);
                }
            });
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        requireActivity().getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    @Override
    public void onPause() {
        requireActivity().getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
