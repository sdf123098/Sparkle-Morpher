package com.micaftic.morpher.peer;

import java.util.Objects;
import java.util.Set;

/** Cloud-signaled peer invitation. The invitation is a credential and is never rendered by toString. */
public record PeerDeliveryOffer(int version, String invitation, long expiresAtUnixMs, Set<String> capabilities) {
    public static final int VERSION = 1;
    public static final String CAPABILITY = "peer_delivery_v1";

    public PeerDeliveryOffer {
        Objects.requireNonNull(invitation, "invitation");
        capabilities = Set.copyOf(Objects.requireNonNull(capabilities, "capabilities"));
    }

    public boolean supported() {
        return version == VERSION && capabilities.contains(CAPABILITY);
    }

    @Override
    public String toString() {
        return "PeerDeliveryOffer[version=" + version + ", expiresAtUnixMs=" + expiresAtUnixMs
                + ", capabilities=" + capabilities + ", invitation=redacted]";
    }
}
