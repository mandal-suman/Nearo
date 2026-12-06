package com.nearo.app.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * Immutable result wrapper representing either a success value or a typed {@link ErrorCode}.
 * Used to handle expected failures explicitly without using exceptions for control flow.
 *
 * @param <T> the type of the success value
 */
public final class Outcome<T> {

    @Nullable
    private final T value;
    @Nullable
    private final ErrorCode error;
    @Nullable
    private final String message;

    private Outcome(@Nullable T value, @Nullable ErrorCode error, @Nullable String message) {
        this.value = value;
        this.error = error;
        this.message = message;
    }

    /**
     * Creates a successful outcome holding {@code value} (may be null for {@code Void} results).
     */
    @NonNull
    public static <T> Outcome<T> success(@Nullable T value) {
        return new Outcome<>(value, null, null);
    }

    /**
     * Creates a failed outcome with the given non-null {@link ErrorCode}.
     */
    @NonNull
    public static <T> Outcome<T> failure(@NonNull ErrorCode error) {
        Objects.requireNonNull(error, "error must not be null");
        return new Outcome<>(null, error, null);
    }

    /**
     * Creates a failed outcome with a non-null {@link ErrorCode} and a non-sensitive diagnostic message.
     */
    @NonNull
    public static <T> Outcome<T> failure(@NonNull ErrorCode error, @Nullable String message) {
        Objects.requireNonNull(error, "error must not be null");
        return new Outcome<>(null, error, message);
    }

    public boolean isSuccess() {
        return error == null;
    }

    public boolean isFailure() {
        return error != null;
    }

    /**
     * Returns the success value if present, or {@code null} on failure (or for Void successes).
     */
    @Nullable
    public T getValueOrNull() {
        return value;
    }

    /**
     * Returns the success value or throws {@link IllegalStateException} if this outcome is a failure.
     */
    @Nullable
    public T requireValue() {
        if (error != null) {
            throw new IllegalStateException("Outcome is failure: " + error);
        }
        return value;
    }

    @Nullable
    public ErrorCode getError() {
        return error;
    }

    @Nullable
    public String getMessage() {
        return message;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Outcome<?>)) return false;
        Outcome<?> outcome = (Outcome<?>) o;
        return Objects.equals(value, outcome.value)
                && error == outcome.error
                && Objects.equals(message, outcome.message);
    }

    @Override
    public int hashCode() {
        return Objects.hash(value, error, message);
    }

    @NonNull
    @Override
    public String toString() {
        // Deliberately omit value and message to avoid leaking sensitive payloads in logs.
        if (error == null) {
            return "Outcome{success}";
        }
        return "Outcome{failure=" + error + "}";
    }
}
