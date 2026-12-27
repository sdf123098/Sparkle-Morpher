package com.micaftic.morpher.forge.client;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.cloud.client.CloudClientRuntime;
import net.minecraft.client.player.LocalPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Bridges Forge connection events to the loader-neutral Cloud world lifecycle. */
@Mod.EventBusSubscriber(modid = YesSteveModel.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class CloudWorldLifecycleEvents {
    private CloudWorldLifecycleEvents() {
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        LocalPlayer player = event.getPlayer();
        if (player != null) CloudClientRuntime.onWorldJoined(player.connection);
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        LocalPlayer player = event.getPlayer();
        if (player == null) CloudClientRuntime.onWorldDisconnected();
        else CloudClientRuntime.onWorldLeft(player.connection);
    }
}
