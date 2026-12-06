package com.nearo.app.transport;

import androidx.annotation.NonNull;

import java.util.Objects;

/**
 * Opaque handle identifying a discovered peer within the active transport session.
 * Never exposes underlying radio addresses outside {@code transport/ble}.
 */
public final class PeerHandle {

    @NonNull
    private final String id;

    public PeerHandle(@NonNull String id) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        if (id.isEmpty()) {
            throw new IllegalArgumentException("id must not be empty");
        }
    }

    @NonNull
    public String getId() {
        return id;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PeerHandle)) return false;
        return id.equals(((PeerHandle) o).id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    @NonNull
    @Override
    public String toString() {
        return "PeerHandle{" + id + "}";
    }
}
