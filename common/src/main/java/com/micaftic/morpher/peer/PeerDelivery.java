package com.micaftic.morpher.peer;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Pure Phase A policy: signed-in Cloud signaling only; model bytes stay on the existing peer room. */
public final class PeerDelivery {
    public static final String CAPABILITY = PeerDeliveryOffer.CAPABILITY;
    public static final String MODE_PREFER_PEER = "prefer_peer";
    public static final int OFFER_VERSION = PeerDeliveryOffer.VERSION;

    private PeerDelivery() {}

    /**
     * Accepts only a live v1 offer for a different player currently in the observer's world.
     * Returns the decoded invitation, or null when the offer must be ignored.
     */
    public static PeerInvitation accept(PeerDeliveryOffer offer, UUID publisher, UUID self, Set<UUID> worldPlayers, Instant now) {
        if (offer == null || !offer.supported() || publisher == null || self == null || now == null) return null;
        if (publisher.equals(self) || worldPlayers == null || !worldPlayers.contains(publisher)) return null;
        if (offer.expiresAtUnixMs() <= now.toEpochMilli()) return null;
        final PeerInvitation invitation;
        try {
            invitation = PeerInvitation.decode(offer.invitation());
        } catch (RuntimeException invalid) {
            return null;
        }
        return invitation.validAt(now) ? invitation : null;
    }

    /** A publisher only registers a decodable invitation that is still live at the given instant. */
    public static boolean registrable(PeerInvitation invitation, Instant now) {
        if (invitation == null || now == null || !invitation.validAt(now)) return false;
        try {
            return PeerInvitation.decode(invitation.encode()) != null;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    /** Stable, non-reversible fingerprint for retry bookkeeping; never reveals the invitation. */
    public static String fingerprint(PeerDeliveryOffer offer) {
        Objects.requireNonNull(offer, "offer");
        return Integer.toHexString(Objects.hash(offer.invitation(), offer.expiresAtUnixMs(), offer.version()));
    }
}
