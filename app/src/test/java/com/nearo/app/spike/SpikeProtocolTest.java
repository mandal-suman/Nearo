package com.nearo.app.spike;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SpikeProtocolTest {

    @Test
    public void serviceData_roundTripsValidPayload() {
        byte[] id = SpikeProtocol.generateEphemeralId();
        assertEquals(SpikeProtocol.EPHEMERAL_ID_BYTES, id.length);

        byte[] data = SpikeProtocol.buildServiceData(id);
        assertEquals(SpikeProtocol.SERVICE_DATA_BYTES, data.length);
        assertEquals(SpikeProtocol.PROTOCOL_VERSION, data[0]);

        byte[] parsed = SpikeProtocol.parseServiceData(data);
        assertNotNull(parsed);
        assertArrayEquals(id, parsed);
    }

    @Test
    public void parseServiceData_rejectsBadLengthOrVersion() {
        assertNull(SpikeProtocol.parseServiceData(null));
        assertNull(SpikeProtocol.parseServiceData(new byte[4]));

        byte[] wrongVersion = new byte[SpikeProtocol.SERVICE_DATA_BYTES];
        wrongVersion[0] = 0x02;
        assertNull(SpikeProtocol.parseServiceData(wrongVersion));
    }

    @Test
    public void testPayload_buildsAndValidates1KbAnd4KbFrames() {
        byte[] payload1k = SpikeProtocol.buildTestPayload(7, 1024);
        assertTrue(SpikeProtocol.isValidTestPayload(payload1k, 1024));
        assertTrue(SpikeProtocol.isValidTestPayload(payload1k));

        byte[] payload4k = SpikeProtocol.buildTestPayload(99, SpikeProtocol.MAX_FRAME_BYTES);
        assertTrue(SpikeProtocol.isValidTestPayload(payload4k, SpikeProtocol.MAX_FRAME_BYTES));
        assertTrue(SpikeProtocol.isValidTestPayload(payload4k));

        byte[] corrupted = payload1k.clone();
        corrupted[512] ^= 0x01;
        assertFalse(SpikeProtocol.isValidTestPayload(corrupted, 1024));
        assertFalse(SpikeProtocol.isValidTestPayload(corrupted));
    }
}
