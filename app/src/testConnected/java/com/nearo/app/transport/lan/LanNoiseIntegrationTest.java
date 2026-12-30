package com.nearo.app.transport.lan;

import androidx.annotation.NonNull;

import com.nearo.app.messaging.frame.Frame;
import com.nearo.app.messaging.frame.FrameType;
import com.nearo.app.messaging.session.NoiseSession;
import com.nearo.app.transport.LinkEvent;
import com.nearo.app.transport.LinkId;
import com.nearo.app.transport.PeerHandle;
import com.nearo.app.transport.PeerSighting;
import com.nearo.app.transport.Transport;
import com.nearo.app.transport.TransportState;
import com.nearo.app.util.Clock;
import com.nearo.app.util.Outcome;
import com.southernstorm.noise.protocol.DHState;
import com.southernstorm.noise.protocol.Noise;

import org.junit.Test;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * End-to-end integration test proving two {@link NoiseSession} peers complete a real
 * {@code Noise_XX_25519_ChaChaPoly_BLAKE2s} handshake and exchange authenticated encrypted
 * application frames over two real loopback {@link LanTransport} TCP links (ADR-0011).
 */
public class LanNoiseIntegrationTest {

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

    private static NoiseSession.LocalKeyProvider randomKeyProvider() throws Exception {
        DHState dh = Noise.createDH("25519");
        dh.generateKeyPair();
        byte[] priv = new byte[dh.getPrivateKeyLength()];
        dh.getPrivateKey(priv, 0);
        dh.destroy();
        return state -> {
            state.getLocalKeyPair().setPrivateKey(priv, 0);
            return Outcome.success(null);
        };
    }

    @Test
    public void noiseXxHandshakeAndEncryptedMessageExchangeOverLoopbackLan() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LanTransport bobLan = new LanTransport(FIXED_CLOCK);
        LanTransport aliceLan = new LanTransport(FIXED_CLOCK);

        NoiseSession aliceNoise = NoiseSession.create(true, randomKeyProvider()).requireValue();
        NoiseSession bobNoise = NoiseSession.create(false, randomKeyProvider()).requireValue();

        CountDownLatch bobLinkReady = new CountDownLatch(1);
        CountDownLatch encryptedMessageReceived = new CountDownLatch(1);
        CountDownLatch ackReceived = new CountDownLatch(1);

        AtomicReference<LinkId> bobLinkRef = new AtomicReference<>();
        AtomicReference<LinkId> aliceLinkRef = new AtomicReference<>();
        AtomicReference<String> receivedText = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();

        byte[] expectedMsg = "Hello over encrypted Nearo LAN!".getBytes(StandardCharsets.UTF_8);

        bobLan.setListener(new Transport.Listener() {
            @Override
            public void onSighting(@NonNull PeerSighting sighting) {
            }

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
                if (event.getType() == LinkEvent.Type.CONNECTED) {
                    bobLinkRef.set(event.getLinkId());
                    bobLinkReady.countDown();
                }
            }

            @Override
            public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
                try {
                    if (!bobNoise.isEstablished()) {
                        Outcome<NoiseSession.HandshakeStepResult> step =
                                bobNoise.onInboundHandshake(frame);
                        if (step.isFailure()) {
                            failure.set(new AssertionError("Bob handshake failed: " + step.getMessage()));
                            return;
                        }
                        byte[] out = step.requireValue().getOutboundHandshakePayload();
                        if (out != null) {
                            bobLan.send(link, out, r -> {});
                        }
                        return;
                    }
                    Outcome<Frame> opened = bobNoise.openFrame(frame);
                    if (opened.isFailure()) {
                        failure.set(new AssertionError("Bob openFrame failed: " + opened.getMessage()));
                        return;
                    }
                    Frame f = opened.requireValue();
                    assertEquals(FrameType.MESSAGE, f.getType());
                    receivedText.set(new String(f.getPayload(), StandardCharsets.UTF_8));
                    encryptedMessageReceived.countDown();

                    byte[] ack = bobNoise.sealFrame(FrameType.ACK, new byte[]{0x00}).requireValue();
                    bobLan.send(link, ack, r -> {});
                } catch (Throwable t) {
                    failure.set(t);
                }
            }

            @Override
            public void onStateChanged(@NonNull TransportState state) {
            }
        });

        aliceLan.setListener(new Transport.Listener() {
            @Override
            public void onSighting(@NonNull PeerSighting sighting) {
            }

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
            }

            @Override
            public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
                try {
                    if (!aliceNoise.isEstablished()) {
                        Outcome<NoiseSession.HandshakeStepResult> step =
                                aliceNoise.onInboundHandshake(frame);
                        if (step.isFailure()) {
                            failure.set(new AssertionError("Alice handshake failed: " + step.getMessage()));
                            return;
                        }
                        byte[] out = step.requireValue().getOutboundHandshakePayload();
                        if (out != null) {
                            aliceLan.send(link, out, r -> {
                                if (r.isSuccess() && aliceNoise.isEstablished()) {
                                    byte[] sealed = aliceNoise
                                            .sealFrame(FrameType.MESSAGE, expectedMsg)
                                            .requireValue();
                                    aliceLan.send(link, sealed, sr -> {});
                                }
                            });
                        }
                        return;
                    }
                    Outcome<Frame> opened = aliceNoise.openFrame(frame);
                    if (opened.isFailure()) {
                        failure.set(new AssertionError("Alice openFrame failed: " + opened.getMessage()));
                        return;
                    }
                    Frame f = opened.requireValue();
                    assertEquals(FrameType.ACK, f.getType());
                    assertArrayEquals(new byte[]{0x00}, f.getPayload());
                    ackReceived.countDown();
                } catch (Throwable t) {
                    failure.set(t);
                }
            }

            @Override
            public void onStateChanged(@NonNull TransportState state) {
            }
        });

        try {
            int port = bobLan.startServer(loopback, 0).requireValue();
            PeerHandle bobHandle = new PeerHandle("lan-bob");
            byte[] bobEph = new byte[8];
            Arrays.fill(bobEph, (byte) 0x42);
            aliceLan.registerDiscoveredPeer(bobHandle, loopback, port, bobEph);

            CountDownLatch aliceConnected = new CountDownLatch(1);
            aliceLan.connect(bobHandle, out -> {
                if (out.isSuccess()) {
                    aliceLinkRef.set(out.requireValue());
                    aliceConnected.countDown();
                } else {
                    failure.set(new AssertionError("Alice connect failed: " + out.getMessage()));
                }
            });

            assertTrue(aliceConnected.await(5, TimeUnit.SECONDS));
            assertTrue(bobLinkReady.await(5, TimeUnit.SECONDS));

            // Kick off Noise_XX msg1 over TCP
            byte[] msg1 = aliceNoise.writeInitialMessage().requireValue();
            aliceLan.send(aliceLinkRef.get(), msg1, r -> {});

            assertTrue("Timed out waiting for encrypted MESSAGE",
                    encryptedMessageReceived.await(5, TimeUnit.SECONDS));
            assertTrue("Timed out waiting for encrypted ACK",
                    ackReceived.await(5, TimeUnit.SECONDS));

            if (failure.get() != null) {
                throw new AssertionError("Integration error", failure.get());
            }
            assertEquals("Hello over encrypted Nearo LAN!", receivedText.get());
            assertTrue(aliceNoise.isEstablished());
            assertTrue(bobNoise.isEstablished());
        } finally {
            aliceNoise.destroy();
            bobNoise.destroy();
            aliceLan.closeAll();
            bobLan.closeAll();
        }
    }
}
