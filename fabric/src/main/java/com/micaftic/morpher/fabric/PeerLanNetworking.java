package com.micaftic.morpher.fabric;

import com.micaftic.morpher.network.message.PeerLanPayload;
import com.micaftic.morpher.peer.PeerLanBootstrap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;

public final class PeerLanNetworking {
    private PeerLanNetworking() {
    }

    public static void register() {
        ServerPlayNetworking.registerGlobalReceiver(PeerLanPayload.ID, (server, player, handler, buf, responseSender) -> {
            PeerLanPayload payload;
            try {
                payload = PeerLanPayload.decode(buf);
            } catch (IllegalArgumentException ignored) {
                return;
            }
            if (!payload.request()) {
                return;
            }
            server.execute(() -> {
                if (!ServerPlayNetworking.canSend(player, PeerLanPayload.ID)) {
                    return;
                }
                String invite = PeerLanBootstrap.request(server, player.getUUID());
                if (invite != null) {
                    FriendlyByteBuf out = PacketByteBufs.create();
                    new PeerLanPayload(false, invite).encode(out);
                    ServerPlayNetworking.send(player, PeerLanPayload.ID, out);
                }
            });
        });
    }
}
