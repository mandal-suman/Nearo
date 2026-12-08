package com.nearo.app.ui.settings;

import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;

/**
 * Release no-op stub ensuring no debug/spike hooks exist in release builds.
 */
final class DebugToolsEntry {

    private DebugToolsEntry() {
    }

    static void bindSpikeButton(@NonNull MaterialButton button) {
        // Intentionally no-op in release builds.
    }
}
