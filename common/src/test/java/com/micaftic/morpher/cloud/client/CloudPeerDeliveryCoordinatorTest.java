package com.micaftic.morpher.cloud.client;

import com.google.gson.JsonObject;
import com.micaftic.morpher.core.api.network.state.CloudErrorCode;
import com.micaftic.morpher.peer.PeerContentRoot;
import com.micaftic.morpher.peer.PeerDeliveryOffer;
import com.micaftic.morpher.peer.PeerDeliveryReceipt;
import com.micaftic.morpher.peer.PeerEndpoint;
import com.micaftic.morpher.peer.PeerInvitation;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class CloudPeerDeliveryCoordinatorTest {
    private static final String IDENTITY = "identity_current";
    private static final UUID SELF = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID PEER = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID STRANGER = UUID.fromString("33333333-3333-4333-8333-333333333333");

    private record Put(String identity, UUID entity, String invitation, JsonObject proof) {}
    private record Del(String identity, UUID entity) {}

    private static final class FakeApi implements CloudPeerDeliveryCoordinator.Api {
        final List<Put> puts = new ArrayList<>();
        final List<Del> deletes = new ArrayList<>();
        Function<Put, CompletableFuture<PeerDeliveryReceipt>> putHandler = put -> CompletableFuture.completedFuture(
                new PeerDeliveryReceipt(1, 9_000_000_000_000L, Set.of(PeerDeliveryOffer.CAPABILITY)));
        Function<Del, CompletableFuture<Void>> deleteHandler = del -> CompletableFuture.completedFuture(null);

        public CompletableFuture<PeerDeliveryReceipt> put(String identity, UUID entity, String invitation, JsonObject proof) {
            Put recorded = new Put(identity, entity, invitation, proof == null ? null : proof.deepCopy());
            puts.add(recorded);
            return putHandler.apply(recorded);
        }

        public CompletableFuture<Void> delete(String identity, UUID entity) {
            Del recorded = new Del(identity, entity);
            deletes.add(recorded);
            return deleteHandler.apply(recorded);
        }
    }

    private static final class FakeRooms implements CloudPeerDeliveryCoordinator.Rooms {
        boolean hostRunning, observerRunning, hostBlocked, joinBlocked;
        int hostCalls, stopHostCalls, joinCalls, stopObserverCalls;
        final List<PeerInvitation> joined = new ArrayList<>();

        public boolean hostBrokered(UUID entityUuid) {
            hostCalls++;
            if (hostBlocked) return false;
            hostRunning = true;
            return true;
        }

        public boolean brokeredHostRunning() { return hostRunning; }

        public void stopBrokeredHost() {
            if (hostRunning) stopHostCalls++;
            hostRunning = false;
        }

        public boolean joinBrokered(PeerInvitation invitation) {
            if (joinBlocked || hostBlocked) return false;
            joinCalls++;
            joined.add(invitation);
            observerRunning = true;
            return true;
        }

        public boolean brokeredObserverRunning() { return observerRunning; }

        public void stopBrokeredObserver() {
            if (observerRunning) stopObserverCalls++;
            observerRunning = false;
        }
    }

    private FakeApi api;
    private FakeRooms rooms;
    private int refreshRequests;
    private CloudPeerDeliveryCoordinator coordinator;

    private void setUp() {
        api = new FakeApi();
        rooms = new FakeRooms();
        refreshRequests = 0;
        coordinator = new CloudPeerDeliveryCoordinator(api, rooms, Runnable::run, () -> refreshRequests++);
    }

    private static PeerInvitation invitation(long ttlSeconds) {
        return new PeerInvitation(UUID.randomUUID(), List.of(PeerEndpoint.parse("127.0.0.1:26437")),
                PeerContentRoot.digest(new byte[]{4, 5, 6}), Instant.now().plusSeconds(ttlSeconds), new byte[32]);
    }

    private static CloudPeerDeliveryCoordinator.PublisherInput publish(Object token, boolean enabled, boolean wanted, PeerInvitation invitation, long now) {
        return new CloudPeerDeliveryCoordinator.PublisherInput(enabled, token, wanted, IDENTITY, SELF, null, invitation, 15_000, now);
    }

    private static CloudPeerDiscovery offerFor(UUID entity, PeerInvitation invitation, long expiresAtUnixMs) {
        return new CloudPeerDiscovery(entity, new PeerDeliveryOffer(1, invitation.encode(), expiresAtUnixMs, Set.of(PeerDeliveryOffer.CAPABILITY)));
    }

    private record CloudPeerDiscovery(UUID entity, PeerDeliveryOffer offer) {
        CloudPlayerDiscoveryEntry entry(String publisherId, CloudPlayerDiscoveryEntry.Status status) {
            return new CloudPlayerDiscoveryEntry(entity, 1, null, publisherId, "VERIFIED", status, offer);
        }
    }

    private static CloudPeerDeliveryCoordinator.ObserverInput observe(boolean enabled, boolean eligible, long now, Set<UUID> world, CloudPlayerDiscoveryEntry... entries) {
        return new CloudPeerDeliveryCoordinator.ObserverInput(enabled, eligible, SELF, world, List.of(entries), now);
    }

    @Test void offOrMissingCapabilityDoesNothing() {
        setUp();
        long now = System.currentTimeMillis();
        var invite = invitation(300);
        coordinator.tickPublisher(publish(new Object(), false, true, invite, now));
        coordinator.tickPublisher(publish(new Object(), false, true, null, now + 100));
        assertEquals(0, rooms.hostCalls);
        assertTrue(api.puts.isEmpty());
        assertTrue(api.deletes.isEmpty());
        assertFalse(coordinator.offerActive());

        var entry = offerFor(PEER, invite, now + 60_000).entry("verified:identity_pub", CloudPlayerDiscoveryEntry.Status.ACTIVE);
        coordinator.observe(observe(false, true, now, Set.of(SELF, PEER), entry));
        assertEquals(0, rooms.joinCalls);
        assertTrue(rooms.joined.isEmpty());
        assertEquals(0, rooms.stopObserverCalls);
        assertEquals(0, refreshRequests);
    }

    @Test void publisherRegistersOnAppearanceHeartbeatRenewsWithSameTargetAndWithdrawsOnStop() {
        setUp();
        long t0 = System.currentTimeMillis();
        var token = new Object();
        var invite = invitation(3_000);
        coordinator.tickPublisher(publish(token, true, true, null, t0));
        assertEquals(1, rooms.hostCalls);
        assertTrue(rooms.hostRunning);
        assertTrue(api.puts.isEmpty(), "no registration before the room produces an invitation");

        coordinator.tickPublisher(publish(token, true, true, invite, t0 + 100));
        assertEquals(1, api.puts.size());
        assertEquals(IDENTITY, api.puts.get(0).identity());
        assertEquals(SELF, api.puts.get(0).entity());
        assertEquals(invite.encode(), api.puts.get(0).invitation());
        assertNull(api.puts.get(0).proof());
        assertTrue(coordinator.offerActive());

        coordinator.tickPublisher(publish(token, true, true, invite, t0 + 100 + 14_999));
        assertEquals(1, api.puts.size());
        coordinator.tickPublisher(publish(token, true, true, invite, t0 + 100 + 15_000));
        assertEquals(2, api.puts.size());
        assertEquals(api.puts.get(0).invitation(), api.puts.get(1).invitation());
        coordinator.tickPublisher(publish(token, true, true, invite, t0 + 100 + 30_005));
        assertEquals(3, api.puts.size());
        assertTrue(api.deletes.isEmpty());
        assertEquals(1, rooms.hostCalls, "the running room is not restarted for renewals");

        coordinator.tickPublisher(publish(token, true, false, invite, t0 + 31_000));
        assertEquals(1, api.deletes.size());
        assertEquals(IDENTITY, api.deletes.get(0).identity());
        assertEquals(SELF, api.deletes.get(0).entity());
        assertFalse(coordinator.offerActive());
        assertFalse(rooms.hostRunning);
        assertEquals(1, rooms.stopHostCalls);
        coordinator.tickPublisher(publish(token, true, false, invite, t0 + 50_000));
        assertEquals(3, api.puts.size());
        assertEquals(1, api.deletes.size());
    }

    @Test void publicationProofIsForwardedWhenPresent() {
        setUp();
        long now = System.currentTimeMillis();
        var proof = new JsonObject();
        proof.addProperty("value", "public-signed-property");
        coordinator.tickPublisher(new CloudPeerDeliveryCoordinator.PublisherInput(true, new Object(), true, IDENTITY, SELF, proof, invitation(300), 15_000, now));
        assertEquals(1, api.puts.size());
        assertEquals("public-signed-property", api.puts.get(0).proof().get("value").getAsString());
        assertNotSame(proof, api.puts.get(0).proof());
    }

    @Test void expiredInvitationIsNeverHostedPastValidationOrRegistered() {
        setUp();
        long now = System.currentTimeMillis();
        var expired = new PeerInvitation(UUID.randomUUID(), List.of(PeerEndpoint.parse("127.0.0.1:26437")),
                PeerContentRoot.digest(new byte[]{1}), Instant.ofEpochMilli(now - 5_000), new byte[32]);
        coordinator.tickPublisher(publish(new Object(), true, true, expired, now));
        assertTrue(api.puts.isEmpty());
        assertFalse(rooms.hostRunning);
        assertEquals(1, rooms.stopHostCalls);
        coordinator.tickPublisher(publish(new Object(), true, true, expired, now + 1_000));
        assertEquals(1, rooms.hostCalls, "host retry is backed off");
        assertTrue(api.puts.isEmpty());
    }

    @Test void hotDisableOnRenewalWithdrawsStopsHostingRefreshesInstanceAndStaysQuiet() {
        setUp();
        long t0 = System.currentTimeMillis();
        var token = new Object();
        var invite = invitation(3_000);
        coordinator.tickPublisher(publish(token, true, true, invite, t0));
        assertEquals(1, api.puts.size());
        assertTrue(coordinator.offerActive());

        api.putHandler = put -> CompletableFuture.failedFuture(new CloudHttpException(400, CloudErrorCode.PROTOCOL_UNSUPPORTED, "protocol unsupported"));
        long renewAt = t0 + 15_000;
        coordinator.tickPublisher(publish(token, true, true, invite, renewAt));
        assertEquals(2, api.puts.size());
        assertEquals(1, api.deletes.size());
        assertEquals(IDENTITY, api.deletes.get(0).identity());
        assertEquals(SELF, api.deletes.get(0).entity());
        assertFalse(coordinator.offerActive());
        assertFalse(rooms.hostRunning);
        assertEquals(1, rooms.stopHostCalls);
        assertEquals(1, refreshRequests);
        assertTrue(coordinator.publisherSuspended());

        coordinator.tickPublisher(publish(token, true, true, invite, renewAt + 5_000));
        coordinator.tickPublisher(publish(token, true, true, invite, renewAt + 20_000));
        assertEquals(1, rooms.hostCalls, "suspended policy must not reopen the room or retry PUT");
        assertEquals(2, api.puts.size());
        assertEquals(1, api.deletes.size());

        var refreshedOff = new Object();
        coordinator.tickPublisher(publish(refreshedOff, false, true, invite, renewAt + 21_000));
        assertFalse(coordinator.publisherSuspended());
        assertEquals(1, rooms.hostCalls);
        assertEquals(2, api.puts.size());

        api.putHandler = put -> CompletableFuture.completedFuture(new PeerDeliveryReceipt(1, 9_000_000_000_000L, Set.of(PeerDeliveryOffer.CAPABILITY)));
        var reEnabled = new Object();
        long reenabledAt = System.currentTimeMillis();
        coordinator.tickPublisher(publish(reEnabled, true, true, invite, reenabledAt));
        assertEquals(2, rooms.hostCalls, "a fresh enabled instance snapshot allows brokered hosting again");
        assertEquals(3, api.puts.size());
        assertTrue(coordinator.offerActive());
    }

    @Test void instanceReportingOffDirectlyWithdrawsAndStopsWithoutRefresh() {
        setUp();
        long t0 = System.currentTimeMillis();
        var token = new Object();
        var invite = invitation(3_000);
        coordinator.tickPublisher(publish(token, true, true, invite, t0));
        assertTrue(coordinator.offerActive());
        coordinator.tickPublisher(publish(new Object(), false, true, invite, t0 + 1_000));
        assertEquals(1, api.deletes.size());
        assertFalse(coordinator.offerActive());
        assertFalse(rooms.hostRunning);
        assertEquals(0, refreshRequests);
    }

    @Test void transientRenewalFailureKeepsOfferAndRetriesAfterDelay() {
        setUp();
        long t0 = System.currentTimeMillis();
        var token = new Object();
        var invite = invitation(3_000);
        coordinator.tickPublisher(publish(token, true, true, invite, t0));
        assertTrue(coordinator.offerActive());
        api.putHandler = put -> CompletableFuture.failedFuture(new CloudHttpException(503, CloudErrorCode.NONE, "overloaded"));
        coordinator.tickPublisher(publish(token, true, true, invite, t0 + 15_000));
        assertEquals(2, api.puts.size());
        assertTrue(api.deletes.isEmpty());
        assertTrue(rooms.hostRunning);
        assertTrue(coordinator.offerActive());
        coordinator.tickPublisher(publish(token, true, true, invite, t0 + 16_000));
        assertEquals(2, api.puts.size());
        api.putHandler = put -> CompletableFuture.completedFuture(new PeerDeliveryReceipt(1, 9_000_000_000_000L, Set.of(PeerDeliveryOffer.CAPABILITY)));
        coordinator.tickPublisher(publish(token, true, true, invite, t0 + 18_000));
        assertEquals(3, api.puts.size());
        assertTrue(api.deletes.isEmpty());
    }

    @Test void registrationIsNotDuplicatedWhileRequestIsInFlight() {
        setUp();
        long t0 = System.currentTimeMillis();
        var pending = new CompletableFuture<PeerDeliveryReceipt>();
        api.putHandler = put -> pending;
        var invite = invitation(3_000);
        coordinator.tickPublisher(publish(new Object(), true, true, invite, t0));
        coordinator.tickPublisher(publish(new Object(), true, true, invite, t0 + 100));
        coordinator.tickPublisher(publish(new Object(), true, true, invite, t0 + 20_000));
        assertEquals(1, api.puts.size());
        pending.complete(new PeerDeliveryReceipt(1, 9_000_000_000_000L, Set.of(PeerDeliveryOffer.CAPABILITY)));
        assertTrue(coordinator.offerActive());
        coordinator.tickPublisher(publish(new Object(), true, true, invite, t0 + 20_000 + 15_001));
        assertEquals(2, api.puts.size());
    }

    @Test void observerJoinsOnlyLiveVerifiedActiveOffersForOtherPlayersInTheSameWorld() {
        setUp();
        long now = System.currentTimeMillis();
        PeerInvitation live = invitation(300);
        PeerInvitation strangerInvite = invitation(300);
        UUID room = live.roomId();
        String encoded = live.encode();
        List<CloudPlayerDiscoveryEntry> entries = List.of(
                new CloudPlayerDiscoveryEntry(STRANGER, 1, null, "verified:stranger", "VERIFIED", CloudPlayerDiscoveryEntry.Status.ACTIVE,
                        new PeerDeliveryOffer(1, strangerInvite.encode(), now + 60_000, Set.of(PeerDeliveryOffer.CAPABILITY))),
                new CloudPlayerDiscoveryEntry(SELF, 1, null, "verified:self", "VERIFIED", CloudPlayerDiscoveryEntry.Status.ACTIVE,
                        new PeerDeliveryOffer(1, encoded, now + 60_000, Set.of(PeerDeliveryOffer.CAPABILITY))),
                new CloudPlayerDiscoveryEntry(PEER, 1, null, "verified:peer", "VERIFIED", CloudPlayerDiscoveryEntry.Status.NONE,
                        new PeerDeliveryOffer(1, encoded, now + 60_000, Set.of(PeerDeliveryOffer.CAPABILITY))),
                new CloudPlayerDiscoveryEntry(PEER, 1, null, "legacy:peer", "VERIFIED", CloudPlayerDiscoveryEntry.Status.ACTIVE,
                        new PeerDeliveryOffer(1, encoded, now + 60_000, Set.of(PeerDeliveryOffer.CAPABILITY))),
                new CloudPlayerDiscoveryEntry(PEER, 1, null, null, null, CloudPlayerDiscoveryEntry.Status.ACTIVE,
                        new PeerDeliveryOffer(1, encoded, now + 60_000, Set.of(PeerDeliveryOffer.CAPABILITY))),
                new CloudPlayerDiscoveryEntry(PEER, 1, null, "verified:peer", "VERIFIED", CloudPlayerDiscoveryEntry.Status.ACTIVE,
                        new PeerDeliveryOffer(2, encoded, now + 60_000, Set.of(PeerDeliveryOffer.CAPABILITY))),
                new CloudPlayerDiscoveryEntry(PEER, 1, null, "verified:peer", "VERIFIED", CloudPlayerDiscoveryEntry.Status.ACTIVE,
                        new PeerDeliveryOffer(1, encoded, now + 60_000, Set.of("other_capability"))),
                new CloudPlayerDiscoveryEntry(PEER, 1, null, "verified:peer", "VERIFIED", CloudPlayerDiscoveryEntry.Status.ACTIVE,
                        new PeerDeliveryOffer(1, encoded, now - 1, Set.of(PeerDeliveryOffer.CAPABILITY))),
                new CloudPlayerDiscoveryEntry(PEER, 1, null, "verified:peer", "VERIFIED", CloudPlayerDiscoveryEntry.Status.ACTIVE,
                        new PeerDeliveryOffer(1, "spm-peer:AAAA", now + 60_000, Set.of(PeerDeliveryOffer.CAPABILITY))),
                new CloudPlayerDiscoveryEntry(PEER, 1, null, "verified:peer", "VERIFIED", CloudPlayerDiscoveryEntry.Status.ACTIVE, null)
        );
        coordinator.observe(new CloudPeerDeliveryCoordinator.ObserverInput(true, true, SELF, Set.of(SELF, PEER), entries, now));
        assertEquals(0, rooms.joinCalls, "nothing invalid, expired, unverified, self or out-of-world may trigger a join");

        PeerInvitation expiredInvitation = new PeerInvitation(UUID.randomUUID(), List.of(PeerEndpoint.parse("127.0.0.1:26437")),
                PeerContentRoot.digest(new byte[]{9}), Instant.ofEpochMilli(now - 1_000), new byte[32]);
        var notLive = new CloudPlayerDiscoveryEntry(PEER, 1, null, "verified:peer", "VERIFIED", CloudPlayerDiscoveryEntry.Status.ACTIVE,
                new PeerDeliveryOffer(1, expiredInvitation.encode(), now + 60_000, Set.of(PeerDeliveryOffer.CAPABILITY)));
        coordinator.observe(observe(true, true, now, Set.of(SELF, PEER), notLive));
        assertEquals(0, rooms.joinCalls, "the invitation's own expiry is enforced, not only the offer envelope");

        var good = offerFor(PEER, live, now + 60_000).entry("verified:peer", CloudPlayerDiscoveryEntry.Status.ACTIVE);
        var extraCapability = new CloudPlayerDiscoveryEntry(PEER, 1, null, "verified:peer", "VERIFIED", CloudPlayerDiscoveryEntry.Status.ACTIVE,
                new PeerDeliveryOffer(1, encoded, now + 60_000, Set.of(PeerDeliveryOffer.CAPABILITY, "future_offer_capability")));
        coordinator.observe(observe(true, true, now, Set.of(SELF, PEER), good, extraCapability));
        assertEquals(1, rooms.joinCalls);
        assertEquals(room, rooms.joined.get(0).roomId());
        assertEquals(live.endpoints(), rooms.joined.get(0).endpoints());
        assertEquals(live.pin(), rooms.joined.get(0).pin());
        assertEquals(PEER, coordinator.observedTarget());

        coordinator.observe(observe(true, true, now + 250, Set.of(SELF, PEER), good, extraCapability));
        assertEquals(1, rooms.joinCalls, "an already joined peer is not joined twice");

        coordinator.observe(observe(true, true, now + 500, Set.of(SELF, PEER)));
        assertEquals(1, rooms.stopObserverCalls);
        assertFalse(rooms.observerRunning);
        assertNull(coordinator.observedTarget());
        assertTrue(rooms.joined.get(0).toString().contains("secret=redacted"));
        assertFalse(rooms.joined.get(0).toString().contains(encoded.substring(9)));
    }

    @Test void observerNeverJoinsWhenWorldDoesNotContainTheOfferedPublisher() {
        setUp();
        long now = System.currentTimeMillis();
        PeerInvitation live = invitation(300);
        var good = offerFor(PEER, live, now + 60_000).entry("verified:peer", CloudPlayerDiscoveryEntry.Status.ACTIVE);
        coordinator.observe(observe(true, true, now, Set.of(SELF), good));
        assertEquals(0, rooms.joinCalls);
        coordinator.observe(observe(true, true, now, Set.of(SELF, STRANGER), good));
        assertEquals(0, rooms.joinCalls);
        coordinator.observe(observe(true, true, now, Set.of(), good));
        assertEquals(0, rooms.joinCalls);
        coordinator.observe(observe(true, true, now, Set.of(SELF, PEER), good));
        assertEquals(1, rooms.joinCalls);
    }

    @Test void observerRespectsExistingRoomsAndBacksOffAfterClosedBrokeredRoom() {
        setUp();
        long now = System.currentTimeMillis();
        PeerInvitation live = invitation(300);
        var good = offerFor(PEER, live, now + 60_000).entry("verified:peer", CloudPlayerDiscoveryEntry.Status.ACTIVE);
        rooms.hostBlocked = true;
        coordinator.observe(observe(true, true, now, Set.of(SELF, PEER), good));
        assertEquals(0, rooms.joinCalls, "an existing room blocks brokered joining");
        assertNull(coordinator.observedTarget());
        rooms.hostBlocked = false;
        coordinator.observe(observe(true, true, now + 1_000, Set.of(SELF, PEER), good));
        assertEquals(1, rooms.joinCalls);

        rooms.observerRunning = false;
        coordinator.observe(observe(true, true, now + 2_000, Set.of(SELF, PEER), good));
        assertEquals(1, rooms.joinCalls, "a closed brokered room is not immediately rejoined");
        assertNull(coordinator.observedTarget());
        coordinator.observe(observe(true, true, now + 2_000 + CloudPeerDeliveryCoordinator.OBSERVER_RETRY_DELAY_MS - 1, Set.of(SELF, PEER), good));
        assertEquals(1, rooms.joinCalls);
        coordinator.observe(observe(true, true, now + 2_000 + CloudPeerDeliveryCoordinator.OBSERVER_RETRY_DELAY_MS, Set.of(SELF, PEER), good));
        assertEquals(2, rooms.joinCalls);
        assertEquals(PEER, coordinator.observedTarget());
    }

    @Test void disablingPeerDeliveryOrEligibilityStopsAnObservedRoom() {
        setUp();
        long now = System.currentTimeMillis();
        PeerInvitation live = invitation(300);
        var good = offerFor(PEER, live, now + 60_000).entry("verified:peer", CloudPlayerDiscoveryEntry.Status.ACTIVE);
        coordinator.observe(observe(true, true, now, Set.of(SELF, PEER), good));
        assertTrue(rooms.observerRunning);
        coordinator.observe(observe(true, false, now + 100, Set.of(SELF, PEER), good));
        assertFalse(rooms.observerRunning);
        assertEquals(1, rooms.stopObserverCalls);
        coordinator.observe(observe(true, true, now + 200, Set.of(SELF, PEER), good));
        assertTrue(rooms.observerRunning);
        coordinator.observe(observe(false, true, now + 300, Set.of(SELF, PEER), good));
        assertFalse(rooms.observerRunning);
        assertEquals(2, rooms.stopObserverCalls);
        coordinator.observe(observe(false, true, now + 400, Set.of(SELF, PEER), good));
        assertEquals(2, rooms.stopObserverCalls);
    }

    @Test void disposeWithdrawsAcceptedAndInFlightRegistrationsAndStopsBothRoomRoles() {
        setUp();
        long now = System.currentTimeMillis();
        var invite = invitation(3_000);
        coordinator.tickPublisher(publish(new Object(), true, true, invite, now));
        assertTrue(coordinator.offerActive());
        var good = offerFor(PEER, invitation(300), now + 60_000).entry("verified:peer", CloudPlayerDiscoveryEntry.Status.ACTIVE);
        coordinator.observe(observe(true, true, now, Set.of(SELF, PEER), good));
        assertTrue(rooms.hostRunning && rooms.observerRunning);

        coordinator.dispose();
        assertEquals(1, api.deletes.size());
        assertEquals(IDENTITY, api.deletes.get(0).identity());
        assertEquals(SELF, api.deletes.get(0).entity());
        assertFalse(rooms.hostRunning);
        assertFalse(rooms.observerRunning);
        assertEquals(1, rooms.stopHostCalls);
        assertEquals(1, rooms.stopObserverCalls);
        assertFalse(coordinator.offerActive());
        assertNull(coordinator.observedTarget());
    }

    @Test void stalePutCompletionAfterDisposeIsCompensatedWithDelete() {
        setUp();
        long now = System.currentTimeMillis();
        var pending = new CompletableFuture<PeerDeliveryReceipt>();
        api.putHandler = put -> pending;
        var invite = invitation(300);
        coordinator.tickPublisher(publish(new Object(), true, true, invite, now));
        assertEquals(1, api.puts.size());
        coordinator.dispose();
        assertEquals(1, api.deletes.size(), "dispose withdraws even while the PUT outcome is unknown");
        pending.complete(new PeerDeliveryReceipt(1, 9_000_000_000_000L, Set.of(PeerDeliveryOffer.CAPABILITY)));
        assertEquals(2, api.deletes.size(), "a late registration is immediately compensated");
        assertEquals(IDENTITY, api.deletes.get(1).identity());
        assertEquals(SELF, api.deletes.get(1).entity());
        assertFalse(coordinator.offerActive());
    }

    @Test void failedDeleteDoesNotBreakWithdrawalOrHostingState() {
        setUp();
        long now = System.currentTimeMillis();
        var invite = invitation(300);
        coordinator.tickPublisher(publish(new Object(), true, true, invite, now));
        api.deleteHandler = del -> CompletableFuture.failedFuture(new java.io.IOException("offline"));
        coordinator.tickPublisher(publish(new Object(), true, false, invite, now + 100));
        assertEquals(1, api.deletes.size());
        assertFalse(coordinator.offerActive());
        assertFalse(rooms.hostRunning);
    }
}
