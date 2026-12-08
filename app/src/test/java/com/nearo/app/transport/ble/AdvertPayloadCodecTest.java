package com.nearo.app.transport.ble;

import com.nearo.app.messaging.frame.ProtocolConstants;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class AdvertPayloadCodecTest {

    @Test
    public void serviceData_roundTripsAndRejectsBadVersionsAndLengths() {
        byte[] id = new byte[]{1, 2, 3, 4, 5, 6, 7, 8};
        byte[] encoded = AdvertPayloadCodec.encodeServiceData(id);

        assertEquals(AdvertPayloadCodec.SERVICE_DATA_BYTES, encoded.length);
        assertEquals(ProtocolConstants.PROTOCOL_VERSION, encoded[0]);
        assertArrayEquals(id, AdvertPayloadCodec.parseServiceData(encoded));

        byte[] wrongVersion = encoded.clone();
        wrongVersion[0] = 0x02;
        assertNull(AdvertPayloadCodec.parseServiceData(wrongVersion));
        assertNull(AdvertPayloadCodec.parseServiceData(new byte[]{1, 2, 3}));
        assertNull(AdvertPayloadCodec.parseServiceData(null));
    }

    @Test
    public void fuzz_randomServiceDataNeverCrashes() {
        java.util.Random rng = new java.util.Random(2026L);
        for (int i = 0; i < 5_000; i++) {
            byte[] data = new byte[rng.nextInt(64)];
            rng.nextBytes(data);
            byte[] parsed = AdvertPayloadCodec.parseServiceData(data);
            if (data.length == AdvertPayloadCodec.SERVICE_DATA_BYTES
                    && data[0] == ProtocolConstants.PROTOCOL_VERSION) {
                assertEquals(8, parsed.length);
            } else {
                assertNull(parsed);
            }
        }
    }
}
