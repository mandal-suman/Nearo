package com.nearo.app.util;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class HexTest {

    @Test
    public void roundTrip_encodesAndDecodesBytes() {
        byte[] input = new byte[]{0x00, 0x0f, (byte) 0xa5, (byte) 0xff};
        String hex = Hex.encode(input);
        assertEquals("000fa5ff", hex);
        assertArrayEquals(input, Hex.decodeOrNull(hex));
    }

    @Test
    public void decodeOrNull_rejectsInvalidInputs() {
        assertNull(Hex.decodeOrNull(null));
        assertNull(Hex.decodeOrNull("abc"));
        assertNull(Hex.decodeOrNull("zzzz"));
    }
}
