package com.nearo.app.transport.fake;

import androidx.annotation.NonNull;

import com.nearo.app.transport.DiscoveryConfig;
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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FakeTransportTest {

    private static final class RecordingListener implements Transport.Listener {
        final List<PeerSighting> sightings = new ArrayList<>();
        final List<LinkEvent> linkEvents = new ArrayList<>();
        final List<byte[]> frames = new ArrayList<>();
        final List<TransportState> states = new ArrayList<>();

        @Override
        public void onSighting(@NonNull PeerSighting sighting) {
            sightings.add(sighting);
        }

        @Override
        public void onLinkEvent(@NonNull LinkEvent event) {
            linkEvents.add(event);
        }

        @Override
        public void onFrame(@NonNull LinkId link, @NonNull byte[] frame) {
            frames.add(frame);
        }

        @Override
        public void onStateChanged(@NonNull TransportState state) {
            states.add(state);
        }
    }

    private static final Clock FIXED_CLOCK = new Clock() {
        @Override
        public long currentTimeMillis() {
            return 1_000_000L;
        }

        @Override
        public long monotonicMillis() {
            return 5_000L;
        }
    };

    @Test
    public void discoveryConnectAndSend_succeedsBetweenTwoEndpoints() {
        FakeTransport.Network network = new FakeTransport.Network(FIXED_CLOCK, 1L);
        FakeTransport alice = network.createEndpoint("alice");
        FakeTransport bob = network.createEndpoint("bob");

        RecordingListener aliceListener = new RecordingListener();
        RecordingListener bobListener = new RecordingListener();
        alice.setListener(aliceListener);
        bob.setListener(bobListener);

        alice.startDiscovery(new DiscoveryConfig(true, true, new byte[]{1, 2, 3, 4, 5, 6, 7, 8}, 60_000));
        bob.startDiscovery(new DiscoveryConfig(true, true, new byte[]{8, 7, 6, 5, 4, 3, 2, 1}, 60_000));

        assertEquals(1, aliceListener.sightings.size());
        assertEquals("bob", aliceListener.sightings.get(0).getHandle().getId());

        AtomicReference<Outcome<LinkId>> linkOutcome = new AtomicReference<>();
        alice.connect(aliceListener.sightings.get(0).getHandle(), linkOutcome::set);
        LinkId aliceLink = linkOutcome.get().requireValue();

        byte[] msg = "hello".getBytes(StandardCharsets.UTF_8);
        AtomicReference<Outcome<Void>> sendOutcome = new AtomicReference<>();
        alice.send(aliceLink, msg, sendOutcome::set);
        assertTrue(sendOutcome.get().isSuccess());
        assertEquals(1, bobListener.frames.size());
        assertEquals("hello", new String(bobListener.frames.get(0), StandardCharsets.UTF_8));

        alice.disconnect(aliceLink);
        assertEquals(LinkEvent.Type.DISCONNECTED, bobListener.linkEvents.get(1).getType());
    }

    @Test
    public void faultInjection_simulatesLossDuplicationReorderAndMidDisconnect() {
        FakeTransport.Network network = new FakeTransport.Network(FIXED_CLOCK, 2L);
        FakeTransport alice = network.createEndpoint("alice");
        FakeTransport bob = network.createEndpoint("bob");

        RecordingListener bobListener = new RecordingListener();
        bob.setListener(bobListener);

        AtomicReference<Outcome<LinkId>> linkOutcome = new AtomicReference<>();
        alice.connect(new PeerHandle("bob"), linkOutcome::set);
        LinkId link = linkOutcome.get().requireValue();

        // 100% drop
        alice.setFaultConfig(new FakeTransport.FaultConfig(1.0, 0.0, 0.0, 0, null));
        alice.send(link, new byte[]{1}, ignored -> {});
        assertEquals(0, bobListener.frames.size());

        // 100% duplicate
        alice.setFaultConfig(new FakeTransport.FaultConfig(0.0, 1.0, 0.0, 0, null));
        alice.send(link, new byte[]{2}, ignored -> {});
        assertEquals(2, bobListener.frames.size());

        // Reorder with manual flush
        bobListener.frames.clear();
        network.setAutoDeliver(false);
        alice.setFaultConfig(new FakeTransport.FaultConfig(0.0, 0.0, 1.0, 0, null));
        alice.send(link, new byte[]{10}, ignored -> {});
        alice.send(link, new byte[]{20}, ignored -> {});
        network.flush();
        assertEquals(20, bobListener.frames.get(0)[0]);
        assertEquals(10, bobListener.frames.get(1)[0]);

        // Mid-transfer disconnect
        network.setAutoDeliver(true);
        alice.setFaultConfig(new FakeTransport.FaultConfig(0.0, 0.0, 0.0, 1, null));
        AtomicReference<Outcome<Void>> failOutcome = new AtomicReference<>();
        alice.send(link, new byte[]{30}, failOutcome::set);
        assertEquals(ErrorCode.LINK_CLOSED, failOutcome.get().getError());
    }
}
