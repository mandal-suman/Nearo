package com.nearo.app.transport.lan;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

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
import com.nearo.app.util.SystemClock;
import com.southernstorm.noise.protocol.DHState;
import com.southernstorm.noise.protocol.Noise;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * On-device instrumented test verifying {@link LanTransport}, {@link LanDiscoveryHelper}, and a
 * real {@code Noise_XX} handshake + encrypted message/ACK exchange over loopback TCP on Android.
 */
@RunWith(AndroidJUnit4.class)
public class LanTransportInstrumentedTest {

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
    public void lanNoiseXxLoopbackAndNsdAvailabilityWorkOnDevice() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Clock clock = new SystemClock();
        LanTransport bobLan = new LanTransport(clock);
        LanTransport aliceLan = new LanTransport(clock);
        LanDiscoveryHelper discovery = new LanDiscoveryHelper(
                ctx, bobLan, Executors.newSingleThreadExecutor());
        assertTrue("Expected NsdManager to be available on Android", discovery.isAvailable());

        NoiseSession aliceNoise = NoiseSession.create(true, randomKeyProvider()).requireValue();
        NoiseSession bobNoise = NoiseSession.create(false, randomKeyProvider()).requireValue();

        CountDownLatch bobConnected = new CountDownLatch(1);
        CountDownLatch msgReceived = new CountDownLatch(1);
        CountDownLatch ackReceived = new CountDownLatch(1);
        AtomicReference<LinkId> aliceLink = new AtomicReference<>();
        AtomicReference<String> receivedBody = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        byte[] msgBytes = "Android LAN E2EE check".getBytes(StandardCharsets.UTF_8);

        bobLan.setListener(new Transport.Listener() {
            @Override public void onSighting(@NonNull PeerSighting sighting) {}
            @Override public void onStateChanged(@NonNull TransportState state) {}

            @Override
            public void onLinkEvent(@NonNull LinkEvent event) {
                if (event.getType() == LinkEvent.Type.CONNECTED) {
                    bobConnected.countDown();
                }
            }

            @Override
            public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
                try {
                    if (!bobNoise.isEstablished()) {
                        byte[] out = bobNoise.onInboundHandshake(frame)
                                .requireValue().getOutboundHandshakePayload();
                        if (out != null) {
                            bobLan.send(link, out, r -> {});
                        }
                        return;
                    }
                    Frame f = bobNoise.openFrame(frame).requireValue();
                    assertEquals(FrameType.MESSAGE, f.getType());
                    receivedBody.set(new String(f.getPayload(), StandardCharsets.UTF_8));
                    msgReceived.countDown();
                    byte[] ack = bobNoise.sealFrame(FrameType.ACK, new byte[]{0x00}).requireValue();
                    bobLan.send(link, ack, r -> {});
                } catch (Throwable t) {
                    error.set(t);
                }
            }
        });

        aliceLan.setListener(new Transport.Listener() {
            @Override public void onSighting(@NonNull PeerSighting sighting) {}
            @Override public void onLinkEvent(@NonNull LinkEvent event) {}
            @Override public void onStateChanged(@NonNull TransportState state) {}

            @Override
            public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
                try {
                    if (!aliceNoise.isEstablished()) {
                        byte[] out = aliceNoise.onInboundHandshake(frame)
                                .requireValue().getOutboundHandshakePayload();
                        if (out != null) {
                            aliceLan.send(link, out, r -> {
                                if (r.isSuccess() && aliceNoise.isEstablished()) {
                                    byte[] sealed = aliceNoise
                                            .sealFrame(FrameType.MESSAGE, msgBytes).requireValue();
                                    aliceLan.send(link, sealed, sr -> {});
                                }
                            });
                        }
                        return;
                    }
                    Frame f = aliceNoise.openFrame(frame).requireValue();
                    assertEquals(FrameType.ACK, f.getType());
                    assertArrayEquals(new byte[]{0x00}, f.getPayload());
                    ackReceived.countDown();
                } catch (Throwable t) {
                    error.set(t);
                }
            }
        });

        try {
            InetAddress loopback = InetAddress.getLoopbackAddress();
            int port = bobLan.startServer(loopback, 0).requireValue();
            PeerHandle bobHandle = new PeerHandle("lan-device-bob");
            byte[] eph = new byte[8];
            Arrays.fill(eph, (byte) 0x33);
            aliceLan.registerDiscoveredPeer(bobHandle, loopback, port, eph);

            CountDownLatch connected = new CountDownLatch(1);
            aliceLan.connect(bobHandle, out -> {
                if (out.isSuccess()) {
                    aliceLink.set(out.requireValue());
                    connected.countDown();
                } else {
                    error.set(new AssertionError("connect failed: " + out.getMessage()));
                }
            });

            assertTrue(connected.await(5, TimeUnit.SECONDS));
            assertTrue(bobConnected.await(5, TimeUnit.SECONDS));

            byte[] msg1 = aliceNoise.writeInitialMessage().requireValue();
            aliceLan.send(aliceLink.get(), msg1, r -> {});

            assertTrue("Timed out waiting for encrypted LAN MESSAGE",
                    msgReceived.await(5, TimeUnit.SECONDS));
            assertTrue("Timed out waiting for encrypted LAN ACK",
                    ackReceived.await(5, TimeUnit.SECONDS));
            if (error.get() != null) {
                throw new AssertionError("LAN device integration error", error.get());
            }
            assertEquals("Android LAN E2EE check", receivedBody.get());
        } finally {
            aliceNoise.destroy();
            bobNoise.destroy();
            aliceLan.closeAll();
            bobLan.closeAll();
        }
    }
}
