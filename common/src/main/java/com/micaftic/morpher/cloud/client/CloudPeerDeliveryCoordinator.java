package com.micaftic.morpher.cloud.client;

import com.google.gson.JsonObject;
import com.micaftic.morpher.peer.PeerDelivery;
import com.micaftic.morpher.peer.PeerDeliveryOffer;
import com.micaftic.morpher.peer.PeerDeliveryReceipt;
import com.micaftic.morpher.peer.PeerInvitation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Phase A peer-delivery signaling state machine. It only exchanges short-lived invitations and
 * policy acknowledgements over the authenticated Cloud metadata channel; model bytes never pass
 * through this class. All room work is delegated to the existing peer room implementation.
 */
public final class CloudPeerDeliveryCoordinator {
    public static final long RETRY_DELAY_MS = 3_000;
    public static final long HOST_RETRY_DELAY_MS = 10_000;
    public static final long OBSERVER_RETRY_DELAY_MS = 5_000;
    private static final long HOST_RECHECK_MS = 1_000;

    /** Metadata-only Cloud calls. Implementations must never log the invitation. */
    public interface Api {
        CompletableFuture<PeerDeliveryReceipt> put(String identityId, UUID entityUuid, String invitation, JsonObject profileNameProof);
        CompletableFuture<Void> delete(String identityId, UUID entityUuid);
    }

    /** Existing peer-room lifecycle. Callbacks run on the client main thread. */
    public interface Rooms {
        boolean hostBrokered(UUID entityUuid);
        boolean brokeredHostRunning();
        void stopBrokeredHost();
        boolean joinBrokered(PeerInvitation invitation);
        boolean brokeredObserverRunning();
        void stopBrokeredObserver();
    }

    public record PublisherInput(boolean policyEnabled, Object policyToken, boolean wanted, String identityId, UUID entityUuid,
                                 JsonObject nameProof, PeerInvitation invitation, long renewIntervalMs, long nowMs) {}

    public record ObserverInput(boolean policyEnabled, boolean eligible, UUID self, Set<UUID> worldPlayers,
                                Collection<CloudPlayerDiscoveryEntry> entries, long nowMs) {}

    private record PendingPut(String identityId, UUID entityUuid, PeerInvitation invitation, long epoch) {}

    private final Api api;
    private final Rooms rooms;
    private final Executor events;
    private final Runnable requestInstanceRefresh;
    private final AtomicInteger deleteInFlight = new AtomicInteger();

    private long epoch;
    private long lastNowMs;
    // Publisher
    private boolean desired;
    private String desiredIdentity;
    private UUID desiredEntity;
    private Object desiredPolicyToken;
    private PeerInvitation desiredInvitation;
    private long desiredRenewIntervalMs = 15_000;
    private boolean hostStarted;
    private long nextHostAttemptMs;
    private long nextAttemptMs;
    private boolean putInFlight;
    private PendingPut pendingPut;
    private PeerDeliveryReceipt activeAck;
    private String activeIdentity;
    private UUID activeEntity;
    private PeerInvitation activeInvitation;
    private long nextRenewAtMs;
    private Object suspendedPolicyToken;
    private PeerInvitation suspendedInvitation;
    // Observer
    private UUID observedTarget;
    private String observedFingerprint;
    private String observerFailedFingerprint;
    private long observerRetryAtMs;
    private long observerBlockedUntilMs;

    public CloudPeerDeliveryCoordinator(Api api, Rooms rooms, Executor events, Runnable requestInstanceRefresh) {
        this.api = Objects.requireNonNull(api, "api");
        this.rooms = Objects.requireNonNull(rooms, "rooms");
        this.events = Objects.requireNonNull(events, "events");
        this.requestInstanceRefresh = requestInstanceRefresh == null ? () -> {} : requestInstanceRefresh;
    }

    public static boolean retryable(Throwable error) {
        while (error instanceof CompletionException && error.getCause() != null) error = error.getCause();
        if (error instanceof CloudHttpException http) {
            int status = http.statusCode();
            return status == 408 || status == 429 || status >= 500;
        }
        return true;
    }

    private static String nonBlank(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public boolean publisherSuspended() {
        return desired && suspendedPolicyToken != null && suspendedPolicyToken == desiredPolicyToken;
    }

    public boolean offerActive() { return activeAck != null; }
    public UUID observedTarget() { return observedTarget; }

    // ------------------------------------------------------------------ publisher

    public void tickPublisher(PublisherInput in) {
        lastNowMs = in.nowMs();
        String identity = nonBlank(in.identityId());
        UUID entity = in.entityUuid();
        desiredPolicyToken = in.policyToken();
        desiredInvitation = in.invitation();
        desiredRenewIntervalMs = Math.max(1_000, in.renewIntervalMs());
        boolean eligible = in.policyEnabled() && in.wanted() && identity != null && entity != null;
        desired = eligible;
        desiredIdentity = eligible ? identity : null;
        desiredEntity = eligible ? entity : null;

        if (!eligible) {
            suspendedPolicyToken = null;
            suspendedInvitation = null;
            nextAttemptMs = 0;
            stopHosting();
            withdrawActive();
            return;
        }
        if (suspendedPolicyToken != null && (suspendedPolicyToken != in.policyToken() || suspendedInvitation != in.invitation())) {
            suspendedPolicyToken = null;
            suspendedInvitation = null;
        }
        if (suspendedPolicyToken != null) {
            stopHosting();
            withdrawActive();
            return;
        }
        if (!hostStarted) {
            if (rooms.brokeredHostRunning()) hostStarted = true;
            else if (in.nowMs() >= nextHostAttemptMs) {
                hostStarted = rooms.hostBrokered(entity);
                if (!hostStarted) nextHostAttemptMs = in.nowMs() + HOST_RECHECK_MS;
            }
        }
        if (hostStarted && !rooms.brokeredHostRunning()) {
            hostStarted = false;
            nextHostAttemptMs = in.nowMs() + HOST_RETRY_DELAY_MS;
            withdrawActive();
            return;
        }
        PeerInvitation invitation = in.invitation();
        if (invitation == null) return;
        if (!PeerDelivery.registrable(invitation, Instant.ofEpochMilli(in.nowMs()))) {
            withdrawActive();
            stopHosting();
            nextHostAttemptMs = in.nowMs() + HOST_RETRY_DELAY_MS;
            return;
        }
        if (putInFlight || deleteInFlight.get() > 0) return;
        if (activeAck != null) {
            if (!identity.equals(activeIdentity) || !entity.equals(activeEntity)) {
                withdrawActive();
                return;
            }
            boolean rotated = activeInvitation != invitation;
            if (rotated || in.nowMs() >= nextRenewAtMs && in.nowMs() >= nextAttemptMs) sendPut(identity, entity, invitation, in.nameProof());
        } else if (in.nowMs() >= nextAttemptMs) {
            sendPut(identity, entity, invitation, in.nameProof());
        }
    }

    private void stopHosting() {
        if (hostStarted) {
            hostStarted = false;
            rooms.stopBrokeredHost();
        }
    }

    private void withdrawActive() {
        String identity = activeIdentity;
        UUID entity = activeEntity;
        boolean hadOffer = activeAck != null;
        activeAck = null;
        activeIdentity = null;
        activeEntity = null;
        activeInvitation = null;
        nextRenewAtMs = 0;
        if (hadOffer && identity != null && entity != null) sendDelete(identity, entity);
    }

    private void sendPut(String identity, UUID entity, PeerInvitation invitation, JsonObject nameProof) {
        final String encoded;
        try {
            encoded = invitation.encode();
        } catch (RuntimeException invalid) {
            return;
        }
        PendingPut pending = new PendingPut(identity, entity, invitation, epoch);
        JsonObject proof = nameProof == null ? null : nameProof.deepCopy();
        putInFlight = true;
        pendingPut = pending;
        CompletableFuture<PeerDeliveryReceipt> call;
        try {
            call = api.put(identity, entity, encoded, proof);
        } catch (RuntimeException failure) {
            call = CompletableFuture.failedFuture(failure);
        }
        call.whenComplete((receipt, error) -> events.execute(() -> onPutResult(pending, receipt, error)));
    }

    private boolean stillDesired(PendingPut pending) {
        return desired && pending.epoch == epoch && Objects.equals(pending.identityId, desiredIdentity)
                && Objects.equals(pending.entityUuid, desiredEntity) && pending.invitation == desiredInvitation
                && suspendedPolicyToken == null;
    }

    private void onPutResult(PendingPut pending, PeerDeliveryReceipt receipt, Throwable error) {
        boolean stale = pending.epoch != epoch;
        if (!stale && pendingPut == pending) {
            putInFlight = false;
            pendingPut = null;
        }
        if (stale || !stillDesired(pending)) {
            // A registration may have landed after the publisher stopped wanting it: make the server forget it.
            sendDelete(pending.identityId, pending.entityUuid);
            return;
        }
        if (error != null || receipt == null || !receipt.supported()) {
            if (error == null || retryable(error)) {
                nextAttemptMs = lastNowMs + RETRY_DELAY_MS;
                return;
            }
            rejectRegistration(pending);
            return;
        }
        activeAck = receipt;
        activeIdentity = pending.identityId;
        activeEntity = pending.entityUuid;
        activeInvitation = pending.invitation;
        long renewAt = lastNowMs + desiredRenewIntervalMs;
        if (receipt.expiresAtUnixMs() > 0) renewAt = Math.min(renewAt, Math.max(lastNowMs + 1_000, receipt.expiresAtUnixMs() - 1_000));
        nextRenewAtMs = renewAt;
        nextAttemptMs = 0;
    }

    private void rejectRegistration(PendingPut pending) {
        activeAck = null;
        activeIdentity = null;
        activeEntity = null;
        activeInvitation = null;
        stopHosting();
        suspendedPolicyToken = desiredPolicyToken;
        suspendedInvitation = desiredInvitation;
        // A non-retryable rejection (for example a hot-disabled server mode) is followed by DELETE,
        // which stays available while peer delivery is off, and by an instance capability refresh.
        sendDelete(pending.identityId, pending.entityUuid);
        try {
            requestInstanceRefresh.run();
        } catch (RuntimeException ignored) {
        }
    }

    private void sendDelete(String identity, UUID entity) {
        if (identity == null || entity == null) return;
        deleteInFlight.incrementAndGet();
        CompletableFuture<Void> call;
        try {
            call = api.delete(identity, entity);
        } catch (RuntimeException failure) {
            call = CompletableFuture.failedFuture(failure);
        }
        call.whenComplete((ignored, error) -> events.execute(deleteInFlight::decrementAndGet));
    }

    // ------------------------------------------------------------------ observer

    private record Candidate(UUID publisher, PeerInvitation invitation, String fingerprint) {}

    public void observe(ObserverInput in) {
        lastNowMs = in.nowMs();
        if (!in.policyEnabled() || !in.eligible() || in.self() == null) {
            stopObserving();
            return;
        }
        Set<UUID> world = in.worldPlayers() == null ? Set.of() : in.worldPlayers();
        Instant now = Instant.ofEpochMilli(in.nowMs());
        List<Candidate> candidates = new ArrayList<>();
        if (in.entries() != null) {
            for (CloudPlayerDiscoveryEntry entry : in.entries()) {
                if (entry == null || entry.status() != CloudPlayerDiscoveryEntry.Status.ACTIVE) continue;
                String publisherId = entry.publisherId();
                if (publisherId == null || !publisherId.startsWith("verified:")) continue;
                PeerDeliveryOffer offer = entry.peerOffer();
                PeerInvitation invitation = PeerDelivery.accept(offer, entry.entityUuid(), in.self(), world, now);
                if (invitation == null) continue;
                candidates.add(new Candidate(entry.entityUuid(), invitation, PeerDelivery.fingerprint(offer)));
            }
        }
        candidates.sort(Comparator.comparing(candidate -> candidate.publisher.toString()));
        if (observedTarget != null) {
            Candidate current = null;
            for (Candidate candidate : candidates) {
                if (candidate.publisher.equals(observedTarget) && candidate.fingerprint.equals(observedFingerprint)) {
                    current = candidate;
                    break;
                }
            }
            if (current == null) {
                stopObserving();
            } else if (!rooms.brokeredObserverRunning()) {
                observerFailedFingerprint = observedFingerprint;
                observerRetryAtMs = in.nowMs() + OBSERVER_RETRY_DELAY_MS;
                observedTarget = null;
                observedFingerprint = null;
            } else {
                return;
            }
        }
        if (in.nowMs() < observerBlockedUntilMs) return;
        for (Candidate candidate : candidates) {
            if (candidate.fingerprint.equals(observerFailedFingerprint) && in.nowMs() < observerRetryAtMs) continue;
            if (!rooms.joinBrokered(candidate.invitation)) {
                observerBlockedUntilMs = in.nowMs() + HOST_RECHECK_MS;
                return;
            }
            observedTarget = candidate.publisher;
            observedFingerprint = candidate.fingerprint;
            observerFailedFingerprint = null;
            return;
        }
    }

    private void stopObserving() {
        observedTarget = null;
        observedFingerprint = null;
        observerFailedFingerprint = null;
        observerRetryAtMs = 0;
        observerBlockedUntilMs = 0;
        if (rooms.brokeredObserverRunning()) rooms.stopBrokeredObserver();
    }

    // ------------------------------------------------------------------ lifecycle

    /** Session switch, Cloud disconnect, or explicit logout: withdraw with the old credential and release rooms. */
    public void dispose() {
        epoch++;
        desired = false;
        String identity = activeIdentity;
        UUID entity = activeEntity;
        boolean hadOffer = activeAck != null;
        PendingPut pending = pendingPut;
        activeAck = null;
        activeIdentity = null;
        activeEntity = null;
        activeInvitation = null;
        putInFlight = false;
        pendingPut = null;
        desiredIdentity = null;
        desiredEntity = null;
        desiredInvitation = null;
        desiredPolicyToken = null;
        suspendedPolicyToken = null;
        suspendedInvitation = null;
        nextAttemptMs = 0;
        nextRenewAtMs = 0;
        nextHostAttemptMs = 0;
        hostStarted = false;
        if (hadOffer && identity != null && entity != null) sendDelete(identity, entity);
        if (pending != null && !hadOffer) sendDelete(pending.identityId, pending.entityUuid);
        rooms.stopBrokeredHost();
        stopObserving();
        rooms.stopBrokeredObserver();
    }
}
