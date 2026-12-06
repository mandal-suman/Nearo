package com.nearo.app.transport;

import androidx.annotation.NonNull;

import java.util.Objects;

/**
 * Opaque identifier for an active transport link.
 */
public final class LinkId {

    @NonNull
    private final String value;

    public LinkId(@NonNull String value) {
        this.value = Objects.requireNonNull(value, "value must not be null");
        if (value.isEmpty()) {
            throw new IllegalArgumentException("value must not be empty");
        }
    }

    @NonNull
    public String getValue() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LinkId)) return false;
        return value.equals(((LinkId) o).value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @NonNull
    @Override
    public String toString() {
        return "LinkId{" + value + "}";
    }
}
