package com.nearo.app.transport;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.util.ErrorCode;

import java.util.Objects;

/**
 * Link lifecycle notification emitted to {@link Transport.Listener#onLinkEvent(LinkEvent)}.
 */
public final class LinkEvent {

    public enum Type {
        CONNECTED,
        DISCONNECTED,
        FAILED
    }

    @NonNull private final Type type;
    @NonNull private final LinkId linkId;
    @NonNull private final PeerHandle peerHandle;
    private final boolean localInitiated;
    @Nullable private final ErrorCode error;

    public LinkEvent(
            @NonNull Type type,
            @NonNull LinkId linkId,
            @NonNull PeerHandle peerHandle,
            boolean localInitiated,
            @Nullable ErrorCode error) {
        this.type = Objects.requireNonNull(type);
        this.linkId = Objects.requireNonNull(linkId);
        this.peerHandle = Objects.requireNonNull(peerHandle);
        this.localInitiated = localInitiated;
        this.error = error;
    }

    @NonNull
    public Type getType() {
        return type;
    }

    @NonNull
    public LinkId getLinkId() {
        return linkId;
    }

    @NonNull
    public PeerHandle getPeerHandle() {
        return peerHandle;
    }

    public boolean isLocalInitiated() {
        return localInitiated;
    }

    @Nullable
    public ErrorCode getError() {
        return error;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LinkEvent)) return false;
        LinkEvent linkEvent = (LinkEvent) o;
        return localInitiated == linkEvent.localInitiated
                && type == linkEvent.type
                && linkId.equals(linkEvent.linkId)
                && peerHandle.equals(linkEvent.peerHandle)
                && error == linkEvent.error;
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, linkId, peerHandle, localInitiated, error);
    }
}
