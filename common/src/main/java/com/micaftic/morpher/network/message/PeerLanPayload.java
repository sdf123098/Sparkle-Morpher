package com.micaftic.morpher.network.message;

import com.micaftic.morpher.core.api.resource.ResourceApi;
import com.micaftic.morpher.peer.PeerLimits;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** Small optional handshake; model bytes remain on the bounded, pinned TLS transport. */
public record PeerLanPayload(boolean request, String invitation) {
    public static final ResourceLocation ID = ResourceApi.nativeId("sparkle_morpher", "peer_lan_bootstrap_v1");

    public PeerLanPayload {
        if (invitation == null || invitation.length() > PeerLimits.INVITE_BYTES || request && !invitation.isEmpty()) {
            throw new IllegalArgumentException("Invalid LAN handshake");
        }
    }

    public static PeerLanPayload decode(FriendlyByteBuf buffer) {
        return new PeerLanPayload(buffer.readBoolean(), buffer.readUtf(PeerLimits.INVITE_BYTES));
    }

    public void encode(FriendlyByteBuf buffer) {
        buffer.writeBoolean(this.request);
        buffer.writeUtf(this.invitation, PeerLimits.INVITE_BYTES);
    }
}
