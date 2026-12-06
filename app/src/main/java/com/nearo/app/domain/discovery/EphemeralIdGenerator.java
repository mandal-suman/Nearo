package com.nearo.app.domain.discovery;

import androidx.annotation.NonNull;

import com.nearo.app.messaging.frame.ProtocolConstants;

import java.security.SecureRandom;

/**
 * Generates independent random 8-byte ephemeral IDs for BLE advertisements.
 * Never derived from the device's X25519 identity key.
 */
public interface EphemeralIdGenerator {

    @NonNull
    byte[] nextId();

    final class Secure implements EphemeralIdGenerator {
        private final SecureRandom random = new SecureRandom();

        @NonNull
        @Override
        public byte[] nextId() {
            byte[] id = new byte[ProtocolConstants.EPHEMERAL_ID_BYTES];
            random.nextBytes(id);
            return id;
        }
    }
}
