package com.nearo.app.ui.common;

import android.content.Context;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.nearo.app.R;
import com.nearo.app.domain.model.TrustState;

/**
 * Applies monochrome trust state icon + label ({@code VERIFIED} vs {@code UNVERIFIED}) so trust
 * is never communicated by color alone ({@code instructions.md} §8.8).
 */
public final class TrustBadgeHelper {

    private TrustBadgeHelper() {
    }

    public static void bind(@NonNull TextView badgeView, @NonNull TrustState state) {
        Context ctx = badgeView.getContext();
        if (state == TrustState.VERIFIED) {
            badgeView.setText(R.string.trust_verified);
            badgeView.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    R.drawable.ic_verified, 0, 0, 0);
            badgeView.setTextColor(ctx.getColor(R.color.nearo_on_surface));
        } else {
            badgeView.setText(R.string.trust_unverified);
            badgeView.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    R.drawable.ic_unverified, 0, 0, 0);
            badgeView.setTextColor(ctx.getColor(R.color.nearo_on_surface_variant));
        }
    }
}
