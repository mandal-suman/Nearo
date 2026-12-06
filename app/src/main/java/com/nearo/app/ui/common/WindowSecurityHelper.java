package com.nearo.app.ui.common;

import android.app.Activity;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

/**
 * Applies and clears {@link WindowManager.LayoutParams#FLAG_SECURE} consistently across sensitive
 * screens (QR verification and encrypted conversations).
 */
public final class WindowSecurityHelper {

    private WindowSecurityHelper() {
    }

    public static void enableSecureWindow(@NonNull Fragment fragment) {
        Activity activity = fragment.getActivity();
        if (activity != null) {
            activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    public static void clearSecureWindow(@NonNull Fragment fragment) {
        Activity activity = fragment.getActivity();
        if (activity != null) {
            activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }
}
