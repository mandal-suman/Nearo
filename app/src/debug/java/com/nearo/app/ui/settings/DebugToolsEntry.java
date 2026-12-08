package com.nearo.app.ui.settings;

import android.content.Intent;
import android.view.View;

import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;
import com.nearo.app.R;
import com.nearo.app.spike.SpikeActivity;

/**
 * Debug-build hook exposing the Phase 1 BLE spike screen from Settings.
 */
final class DebugToolsEntry {

    private DebugToolsEntry() {
    }

    static void bindSpikeButton(@NonNull MaterialButton button) {
        button.setText(R.string.action_open_ble_spike);
        button.setVisibility(View.VISIBLE);
        button.setOnClickListener(v ->
                v.getContext().startActivity(new Intent(v.getContext(), SpikeActivity.class)));
    }
}
