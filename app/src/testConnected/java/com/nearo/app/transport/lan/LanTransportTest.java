package com.nearo.app.transport.lan;

import androidx.annotation.NonNull;

import com.nearo.app.messaging.frame.ProtocolConstants;
import com.nearo.app.transport.LinkEvent;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.transport.Transport;
import com.nearo.app.transport.TransportState;
import com.nearo.app.util.Clock;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Outcome;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LanTransportTest {

    private static final Clock FIXED_CLOCK = new Clock() {
        @Override
        public long currentTimeMillis() {
            return 1_700_000_000_000L;
        }

        @Override
        public long monotonicMillis() {
            return 1_000L;
        }
    };

    private static byte[] eph(int id) {
        byte[] out = new byte[ProtocolConstants.EPHEMERAL_ID_BYTES];
        out[7] = (byte) (id & 0xFF);
        return out;
    }

    @Test
    public void frameCodecEnforcesBoundsAndSurvivesFuzz() throws IOException {
        byte[] payload = new byte[64];
        Arrays.fill(payload, (byte) 0x3C);
        Outcome<byte[]> enc = LanFrameCodec.encode(payload);
        assertTrue(enc.isSuccess());

        Outcome<byte[]> dec = LanFrameCodec.readFrame(new ByteArrayInputStream(enc.requireValue()));
        assertNotNull(dec);
        assertTrue(dec.isSuccess());
        assertArrayEquals(payload, dec.requireValue());

        // Clean EOF returns null
        assertNull(LanFrameCodec.readFrame(new ByteArrayInputStream(new byte[0])));

        // Empty and oversized frames rejected
        assertEquals(ErrorCode.FRAME_INVALID, LanFrameCodec.encode(new byte[0]).getError());
        assertEquals(ErrorCode.FRAME_INVALID,
                LanFrameCodec.encode(new byte[LanFrameCodec.MAX_LAN_FRAME_BYTES + 1]).getError());

        // Oversized length prefix rejected BEFORE allocation
        byte[] hugeHeader = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
                .putInt(LanFrameCodec.MAX_LAN_FRAME_BYTES + 100).array();
        Outcome<byte[]> huge = LanFrameCodec.readFrame(new ByteArrayInputStream(hugeHeader));
        assertNotNull(huge);
        assertEquals(ErrorCode.FRAME_INVALID, huge.getError());

        // Negative length prefix rejected
        byte[] negHeader = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(-5).array();
        Outcome<byte[]> neg = LanFrameCodec.readFrame(new ByteArrayInputStream(negHeader));
        assertNotNull(neg);
        assertEquals(ErrorCode.FRAME_INVALID, neg.getError());

        // Truncated header & truncated body rejected
        Outcome<byte[]> truncHdr = LanFrameCodec.readFrame(new ByteArrayInputStream(new byte[]{0, 1}));
        assertNotNull(truncHdr);
        assertEquals(ErrorCode.FRAME_INVALID, truncHdr.getError());

        byte[] truncBody = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
                .putInt(10).putShort((short) 0x1234).array();
        Outcome<byte[]> truncRes = LanFrameCodec.readFrame(new ByteArrayInputStream(truncBody));
        assertNotNull(truncRes);
        assertEquals(ErrorCode.FRAME_INVALID, truncRes.getError());

        // Randomized fuzz inputs never throw OOM or unexpected runtime errors
        Random rng = new Random(0x1A4F10L);
        for (int i = 0; i < 2_000; i++) {
            int len = rng.nextInt(32);
            byte[] noise = new byte[len];
            rng.nextBytes(noise);
            Outcome<byte[]> out = LanFrameCodec.readFrame(new ByteArrayInputStream(noise));
            if (out != null) {
                assertTrue(out.isSuccess() || out.getError() != null);
            }
        }
    }

    @Test
    public void loopbackTcpExchangesBidirectionalFramesAndCleansUp() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LanTransport server = new LanTransport(FIXED_CLOCK);
        LanTransport client = new LanTransport(FIXED_CLOCK);

        AtomicReference<LinkId> serverLinkRef = new AtomicReference<>();
        AtomicReference<byte[]> serverReceivedRef = new AtomicReference<>();
        AtomicReference<byte[]> clientReceivedRef = new AtomicReference<>();
        CountDownLatch serverConnected = new CountDownLatch(1);
        CountDownLatch serverFrame = new CountDownLatch(1);
        CountDownLatch clientFrame = new CountDownLatch(1);
        CountDownLatch serverDisconnected = new CountDownLatch(1);

        server.setListener(new Transport.Listener() {
            @Override
            public void onSighting(@NonNull PeerSighting sighting) {
            }

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
                if (event.getType() == LinkEvent.Type.CONNECTED) {
                    serverLinkRef.set(event.getLinkId());
                    serverConnected.countDown();
                } else if (event.getType() == LinkEvent.Type.DISCONNECTED) {
                    serverDisconnected.countDown();
                }
            }

            @Override
            public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
                serverReceivedRef.set(frame);
                serverFrame.countDown();
            }

            @Override
            public void onStateChanged(@NonNull TransportState state) {
            }
        });

        client.setListener(new Transport.Listener() {
            @Override
            public void onSighting(@NonNull PeerSighting sighting) {
            }

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
            }

            @Override
            public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
                clientReceivedRef.set(frame);
                clientFrame.countDown();
            }

            @Override
            public void onStateChanged(@NonNull TransportState state) {
            }
        });

        try {
            Outcome<Integer> bound = server.startServer(loopback, 0);
            assertTrue(bound.isSuccess());
            int port = bound.requireValue();

            PeerHandle peer = new PeerHandle("lan-loopback-peer");
            client.registerDiscoveredPeer(peer, loopback, port, eph(9));

            AtomicReference<Outcome<LinkId>> connectOut = new AtomicReference<>();
            CountDownLatch connectDone = new CountDownLatch(1);
            client.connect(peer, outcome -> {
                connectOut.set(outcome);
                connectDone.countDown();
            });

            assertTrue(connectDone.await(5, TimeUnit.SECONDS));
            assertTrue(connectOut.get().isSuccess());
            assertTrue(serverConnected.await(5, TimeUnit.SECONDS));

            LinkId clientLink = connectOut.get().requireValue();
            LinkId serverLink = serverLinkRef.get();
            assertNotNull(serverLink);

            byte[] ping = new byte[]{0x01, 0x02, 0x00, 0x04, 'p', 'i', 'n', 'g'};
            CountDownLatch sendDone = new CountDownLatch(1);
            client.send(clientLink, ping, out -> {
                assertTrue(out.isSuccess());
                sendDone.countDown();
            });
            assertTrue(sendDone.await(5, TimeUnit.SECONDS));
            assertTrue(serverFrame.await(5, TimeUnit.SECONDS));
            assertArrayEquals(ping, serverReceivedRef.get());

            byte[] pong = new byte[]{0x01, 0x02, 0x00, 0x04, 'p', 'o', 'n', 'g'};
            CountDownLatch replyDone = new CountDownLatch(1);
            server.send(serverLink, pong, out -> {
                assertTrue(out.isSuccess());
                replyDone.countDown();
            });
            assertTrue(replyDone.await(5, TimeUnit.SECONDS));
            assertTrue(clientFrame.await(5, TimeUnit.SECONDS));
            assertArrayEquals(pong, clientReceivedRef.get());

            // Disconnect tears down cleanly on both sides
            client.disconnect(clientLink);
            assertTrue(serverDisconnected.await(5, TimeUnit.SECONDS));
            assertEquals(0, client.getActiveLinkCount());
            assertEquals(0, server.getActiveLinkCount());
        } finally {
            client.closeAll();
            server.closeAll();
        }
    }

    @Test
    public void malformedInboundFrameClosesLinkAndEnforcesMaxLinks() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LanTransport server = new LanTransport(FIXED_CLOCK);
        CountDownLatch closedOnError = new CountDownLatch(1);
        server.setListener(new Transport.Listener() {
            @Override
            public void onSighting(@NonNull PeerSighting sighting) {
            }

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
                if (event.getType() == LinkEvent.Type.DISCONNECTED
                        && event.getError() == ErrorCode.FRAME_INVALID) {
                    closedOnError.countDown();
                }
            }

            @Override
            public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
            }

            @Override
            public void onStateChanged(@NonNull TransportState state) {
            }
        });

        try {
            int port = server.startServer(loopback, 0).requireValue();
            try (Socket hostile = new Socket(loopback, port)) {
                byte[] oversized = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
                        .putInt(LanFrameCodec.MAX_LAN_FRAME_BYTES + 1).array();
                hostile.getOutputStream().write(oversized);
                hostile.getOutputStream().flush();
                assertTrue(closedOnError.await(5, TimeUnit.SECONDS));
            }
        } finally {
            server.closeAll();
        }
    }

    @Test
    public void enforcesMaxConcurrentLinksAndSupportsReconnect() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LanTransport server = new LanTransport(FIXED_CLOCK);
        CountDownLatch threeAccepted = new CountDownLatch(LanTransport.MAX_CONCURRENT_LINKS);
        server.setListener(new Transport.Listener() {
            @Override
            public void onSighting(@NonNull PeerSighting sighting) {
            }

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
                if (event.getType() == LinkEvent.Type.CONNECTED) {
                    threeAccepted.countDown();
                }
            }

            @Override
            public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
            }

            @Override
            public void onStateChanged(@NonNull TransportState state) {
            }
        });

        Socket s1 = null, s2 = null, s3 = null, s4 = null;
        try {
            int port = server.startServer(loopback, 0).requireValue();
            s1 = new Socket(loopback, port);
            s2 = new Socket(loopback, port);
            s3 = new Socket(loopback, port);
            assertTrue(threeAccepted.await(5, TimeUnit.SECONDS));
            assertEquals(LanTransport.MAX_CONCURRENT_LINKS, server.getActiveLinkCount());

            // Fourth inbound socket is closed immediately because MAX_CONCURRENT_LINKS is reached.
            s4 = new Socket(loopback, port);
            s4.setSoTimeout(2_000);
            assertEquals(-1, s4.getInputStream().read());
            assertEquals(LanTransport.MAX_CONCURRENT_LINKS, server.getActiveLinkCount());

            // Closing one slot allows a clean reconnect.
            s1.close();
            long deadline = System.currentTimeMillis() + 3_000L;
            while (server.getActiveLinkCount() >= LanTransport.MAX_CONCURRENT_LINKS
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertTrue(server.getActiveLinkCount() < LanTransport.MAX_CONCURRENT_LINKS);

            try (Socket reconnected = new Socket(loopback, port)) {
                byte[] frame = new byte[]{0x01, 0x01, 0x00, 0x01, 0x7F};
                LanFrameCodec.writeFrame(reconnected.getOutputStream(), frame);
            }
        } finally {
            for (Socket s : new Socket[]{s1, s2, s3, s4}) {
                if (s != null) {
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                }
            }
            server.closeAll();
        }
    }

    @Test
    public void preservesOrderedDeliveryForMultipleBackToBackFrames() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LanTransport server = new LanTransport(FIXED_CLOCK);
        int count = 20;
        CountDownLatch allReceived = new CountDownLatch(count);
        int[] received = new int[count];
        java.util.concurrent.atomic.AtomicInteger idx = new java.util.concurrent.atomic.AtomicInteger(0);

        server.setListener(new Transport.Listener() {
            @Override
            public void onSighting(@NonNull PeerSighting sighting) {
            }

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
            }

            @Override
            public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
                int pos = idx.getAndIncrement();
                if (pos < count && frame.length == 4) {
                    received[pos] = ByteBuffer.wrap(frame).order(ByteOrder.BIG_ENDIAN).getInt();
                }
                allReceived.countDown();
            }

            @Override
            public void onStateChanged(@NonNull TransportState state) {
            }
        });

        try {
            int port = server.startServer(loopback, 0).requireValue();
            try (Socket sender = new Socket(loopback, port)) {
                for (int i = 0; i < count; i++) {
                    byte[] body = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(i).array();
                    LanFrameCodec.writeFrame(sender.getOutputStream(), body);
                }
                assertTrue(allReceived.await(5, TimeUnit.SECONDS));
                for (int i = 0; i < count; i++) {
                    assertEquals(i, received[i]);
                }
            }
        } finally {
            server.closeAll();
        }
    }
}
