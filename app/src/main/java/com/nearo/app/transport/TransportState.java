package com.nearo.app.transport;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.util.ErrorCode;

import java.util.Objects;

/**
 * Lifecycle state of a {@link Transport} instance.
 */
public final class TransportState {

    public enum Status {
        OFF,
        STARTING,
        READY,
        ERROR
    }

    @NonNull private final Status status;
    @Nullable private final ErrorCode error;

    private TransportState(@NonNull Status status, @Nullable ErrorCode error) {
        this.status = Objects.requireNonNull(status);
        this.error = error;
    }

    @NonNull
    public static TransportState off() {
        return new TransportState(Status.OFF, null);
    }

    @NonNull
    public static TransportState starting() {
        return new TransportState(Status.STARTING, null);
    }

    @NonNull
    public static TransportState ready() {
        return new TransportState(Status.READY, null);
    }

    @NonNull
    public static TransportState error(@NonNull ErrorCode error) {
        return new TransportState(Status.ERROR, Objects.requireNonNull(error));
    }

    @NonNull
    public Status getStatus() {
        return status;
    }

    @Nullable
    public ErrorCode getError() {
        return error;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TransportState)) return false;
        TransportState that = (TransportState) o;
        return status == that.status && error == that.error;
    }

    @Override
    public int hashCode() {
        return Objects.hash(status, error);
    }
}
