package com.nearo.app.transport;

import android.content.Context;

import androidx.annotation.NonNull;

import com.nearo.app.util.Clock;

import java.util.concurrent.Executor;

/**
 * {@code bleOnly} edition no-op transport hook (ADR-0011).
 *
 * <p>Preserves {@code com.nearo.app} as strictly BLE-only with zero network classes, sockets,
 * mDNS discovery, or network permissions.
 */
public final class EditionTransportHooks {

    public EditionTransportHooks(
            @NonNull Context context,
            @NonNull Clock clock,
            @NonNull Executor ioExecutor) {
    }

    public boolean isLanSupported() {
        return false;
    }

    public boolean isLanActive() {
        return false;
    }

    @NonNull
    public Transport wrapTransport(@NonNull Transport bleTransport) {
        return bleTransport;
    }

    public void setLanEnabled(boolean enabled, @NonNull byte[] ephemeralId) {
    }

    public boolean isLanLink(@NonNull LinkId linkId) {
        return false;
    }

    public void shutdown() {
    }
}
