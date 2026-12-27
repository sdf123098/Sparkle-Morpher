package com.micaftic.morpher.fabric.client;

import com.micaftic.morpher.client.peer.ClientPeerRuntime;
import com.micaftic.morpher.network.message.PeerLanPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;

public final class PeerLanClientNetworking {
    private PeerLanClientNetworking() {
    }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(PeerLanPayload.ID, (client, handler, buf, responseSender) -> {
            PeerLanPayload payload;
            try {
                payload = PeerLanPayload.decode(buf);
            } catch (IllegalArgumentException ignored) {
                return;
            }
            if (!payload.request()) {
                var connection = client.getConnection();
                client.execute(() -> ClientPeerRuntime.acceptAutomaticOffer(connection, payload.invitation()));
            }
        });
        ClientPeerRuntime.configureBootstrap(
                () -> Minecraft.getInstance().getConnection() != null && ClientPlayNetworking.canSend(PeerLanPayload.ID),
                () -> {
                    FriendlyByteBuf out = PacketByteBufs.create();
                    new PeerLanPayload(true, "").encode(out);
                    ClientPlayNetworking.send(PeerLanPayload.ID, out);
                });
    }
}
