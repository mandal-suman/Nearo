package com.nearo.app.messaging.frame;

import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FrameCodecTest {

    @Test
    public void frameRoundTrip_succeedsForEmptyAndMaxPayload() {
        Frame empty = Frame.v1(FrameType.PING, new byte[0]);
        byte[] encodedEmpty = FrameCodec.encode(empty).requireValue();
        assertEquals(empty, FrameCodec.decode(encodedEmpty).requireValue());

        byte[] maxPayload = new byte[ProtocolConstants.MAX_PAYLOAD_BYTES];
        new Random(42).nextBytes(maxPayload);
        Frame maxFrame = Frame.v1(FrameType.MESSAGE, maxPayload);
        byte[] encodedMax = FrameCodec.encode(maxFrame).requireValue();
        assertEquals(ProtocolConstants.MAX_FRAME_BYTES, encodedMax.length);
        assertEquals(maxFrame, FrameCodec.decode(encodedMax).requireValue());
    }

    @Test
    public void decode_rejectsUnknownVersionAndUnknownTypeAndLengthMismatch() {
        assertEquals(ErrorCode.FRAME_INVALID, FrameCodec.decode(null).getError());
        assertEquals(ErrorCode.FRAME_INVALID, FrameCodec.decode(new byte[]{1, 2, 3}).getError());

        byte[] unknownVersion = new byte[]{0x02, FrameType.PING.getCode(), 0x00, 0x00};
        assertEquals(ErrorCode.UNSUPPORTED_VERSION, FrameCodec.decode(unknownVersion).getError());

        byte[] unknownType = new byte[]{0x01, (byte) 0x7F, 0x00, 0x00};
        assertEquals(ErrorCode.UNKNOWN_FRAME_TYPE, FrameCodec.decode(unknownType).getError());

        byte[] badLen = new byte[]{0x01, FrameType.PING.getCode(), 0x00, 0x05, 0x01};
        assertEquals(ErrorCode.FRAME_INVALID, FrameCodec.decode(badLen).getError());

        byte[] oversized = new byte[ProtocolConstants.MAX_FRAME_BYTES + 1];
        assertEquals(ErrorCode.FRAME_INVALID, FrameCodec.decode(oversized).getError());
    }

    @Test
    public void payloads_roundTripAndSanitize() {
        byte[] reqId = new byte[16];
        new Random(1).nextBytes(reqId);

        FramePayloads.ConnRequest req = new FramePayloads.ConnRequest(reqId);
        assertEquals(req, FramePayloads.decodeConnRequest(FramePayloads.encodeConnRequest(req)).requireValue());

        FramePayloads.ConnAccept acc = new FramePayloads.ConnAccept(reqId);
        assertEquals(acc, FramePayloads.decodeConnAccept(FramePayloads.encodeConnAccept(acc)).requireValue());

        FramePayloads.ConnReject rej = new FramePayloads.ConnReject(reqId, ProtocolConstants.REJECT_REASON_DECLINED);
        assertEquals(rej, FramePayloads.decodeConnReject(FramePayloads.encodeConnReject(rej)).requireValue());

        FramePayloads.Profile profile = new FramePayloads.Profile("Alice", 3, "Nearby builder");
        byte[] encProfile = FramePayloads.encodeProfile(profile).requireValue();
        assertEquals(profile, FramePayloads.decodeProfile(encProfile).requireValue());

        byte[] msgId = new byte[16];
        new Random(2).nextBytes(msgId);
        FramePayloads.Message msg = new FramePayloads.Message(msgId, 7L, 1700000000000L, "Hello Nearo");
        byte[] encMsg = FramePayloads.encodeMessage(msg).requireValue();
        assertEquals(msg, FramePayloads.decodeMessage(encMsg).requireValue());

        FramePayloads.Ack ack = new FramePayloads.Ack(msgId, ProtocolConstants.ACK_STATUS_RECEIVED);
        assertEquals(ack, FramePayloads.decodeAck(FramePayloads.encodeAck(ack)).requireValue());
    }

    @Test
    public void fuzz_randomInputsNeverCrashCodecOrPayloadDecoders() {
        Random rng = new Random(123456789L);
        for (int i = 0; i < 5_000; i++) {
            int len = rng.nextInt(ProtocolConstants.MAX_FRAME_BYTES + 64);
            byte[] input = new byte[len];
            rng.nextBytes(input);

            Outcome<Frame> frameOutcome = FrameCodec.decode(input);
            assertTrue(frameOutcome.isSuccess() || frameOutcome.isFailure());
            FramePayloads.decodeConnRequest(input);
            FramePayloads.decodeConnAccept(input);
            FramePayloads.decodeConnReject(input);
            FramePayloads.decodeProfile(input);
            FramePayloads.decodeMessage(input);
            FramePayloads.decodeAck(input);
            FramePayloads.validateEmptyPayload(input);
        }
        // Verify deterministic array copy isn't mutated
        byte[] id = new byte[16];
        FramePayloads.ConnRequest req = new FramePayloads.ConnRequest(id);
        byte[] copy = req.getRequestId();
        copy[0] = 0x55;
        assertArrayEquals(id, req.getRequestId());
    }
}
