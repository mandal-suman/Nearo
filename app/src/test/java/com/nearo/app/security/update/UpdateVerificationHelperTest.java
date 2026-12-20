package com.nearo.app.security.update;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UpdateVerificationHelperTest {

    @Test
    public void trustRootStartsUnconfiguredWithoutEmbeddedKeys() {
        assertFalse(UpdateTrustRoot.isConfigured());
        assertTrue(UpdateTrustRoot.pinnedKeys().isEmpty());
    }

    @Test
    public void readBoundedBytesEnforcesExactLimit() throws Exception {
        byte[] exact = "abcdef".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(
                exact,
                AndroidUpdateVerificationHelper.readBoundedBytes(new ByteArrayInputStream(exact), 6));

        assertNull(AndroidUpdateVerificationHelper.readBoundedBytes(
                new ByteArrayInputStream(exact), 5));

        byte[] empty = new byte[0];
        assertArrayEquals(
                empty,
                AndroidUpdateVerificationHelper.readBoundedBytes(new ByteArrayInputStream(empty), 16));
    }
}
