package com.micaftic.morpher.forge;

import com.micaftic.morpher.client.peer.ClientPeerRuntime;
import com.micaftic.morpher.network.message.PeerLanPayload;
import com.micaftic.morpher.peer.PeerLanBootstrap;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

public final class PeerLanNetworking {
    private static final String PROTOCOL = "1";
    private static SimpleChannel channel;
    private static boolean registered;

    private PeerLanNetworking() {
    }

    public static synchronized void register() {
        if (registered) {
            return;
        }
        registered = true;
        channel = NetworkRegistry.newSimpleChannel(
                PeerLanPayload.ID,
                () -> PROTOCOL,
                version -> NetworkRegistry.ABSENT.equals(version) || PROTOCOL.equals(version),
                version -> NetworkRegistry.ABSENT.equals(version) || PROTOCOL.equals(version));
        channel.registerMessage(
                0,
                PeerLanPayload.class,
                PeerLanPayload::encode,
                PeerLanPayload::decode,
                PeerLanNetworking::handle);
        ClientPeerRuntime.configureBootstrap(
                () -> Minecraft.getInstance().getConnection() != null && channel != null,
                () -> {
                    if (channel != null) {
                        channel.sendToServer(new PeerLanPayload(true, ""));
                    }
                });
    }

    private static void handle(PeerLanPayload payload, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        if (context.getDirection() == NetworkDirection.PLAY_TO_CLIENT) {
            if (!payload.request()) {
                Object connection = Minecraft.getInstance().getConnection();
                context.enqueueWork(() -> ClientPeerRuntime.acceptAutomaticOffer(connection, payload.invitation()));
            }
        } else if (context.getDirection() == NetworkDirection.PLAY_TO_SERVER) {
            ServerPlayer player = context.getSender();
            if (payload.request() && player != null) {
                context.enqueueWork(() -> {
                    String invite = PeerLanBootstrap.request(player.server, player.getUUID());
                    if (invite != null && channel != null) {
                        channel.send(PacketDistributor.PLAYER.with(() -> player), new PeerLanPayload(false, invite));
                    }
                });
            }
        }
        context.setPacketHandled(true);
    }
}
