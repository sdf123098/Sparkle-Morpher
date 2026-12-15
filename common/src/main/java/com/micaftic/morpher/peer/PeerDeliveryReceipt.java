package com.micaftic.morpher.peer;

import java.util.Objects;
import java.util.Set;

/** Acknowledgement for a registered peer offer. The server never echoes the invitation. */
public record PeerDeliveryReceipt(int version, long expiresAtUnixMs, Set<String> capabilities) {
    public PeerDeliveryReceipt {
        capabilities = Set.copyOf(Objects.requireNonNull(capabilities, "capabilities"));
    }

    public boolean supported() {
        return version == PeerDeliveryOffer.VERSION && capabilities.contains(PeerDeliveryOffer.CAPABILITY);
    }
}
