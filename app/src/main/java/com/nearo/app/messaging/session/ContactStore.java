package com.nearo.app.messaging.session;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nearo.app.domain.model.Contact;
import com.nearo.app.domain.model.TrustState;

/**
 * Pure-Java contact and blocklist store contract used by {@link ConnectionSessionManager}.
 */
public interface ContactStore {

    boolean isBlocked(@NonNull byte[] publicKey);

    @Nullable
    Contact findByPublicKey(@NonNull byte[] publicKey);

    @NonNull
    Contact upsertAcceptedContact(
            @NonNull byte[] publicKey,
            @NonNull String displayName,
            int avatarId,
            @NonNull String bio,
            @NonNull TrustState defaultTrustState,
            long nowMs);

    void markVerified(@NonNull byte[] publicKey);

    void setBlocked(@NonNull byte[] publicKey, boolean blocked, long nowMs);

    void deleteContact(long contactId);
}
