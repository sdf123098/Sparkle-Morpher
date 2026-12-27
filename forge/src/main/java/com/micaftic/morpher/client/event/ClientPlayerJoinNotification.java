package com.micaftic.morpher.client.event;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.ClientModelManager;
import com.micaftic.morpher.client.PrivacyMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = YesSteveModel.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientPlayerJoinNotification {
    private static boolean notified = false;
    private ClientPlayerJoinNotification() {}
    @SubscribeEvent public static void onJoin(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingIn event) {
        if (notified) return;
        PrivacyMode.beginSession(); ClientModelManager.runPendingModelCallback(); notified = true;
        if (!YesSteveModel.isAvailable()) { YesSteveModel.sendUnavailableMessage(); return; }
        if (PrivacyMode.isActive()) { ClientModelManager.reloadLocalModelsAfterPrivacyMode(); return; }
        ClientModelManager.reloadLocalModels(error -> ClientModelManager.restorePersistedModelSelection());
    }
    @SubscribeEvent public static void onQuit(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        boolean reloadLocalModels = notified && YesSteveModel.isAvailable();
        notified = false;
        com.micaftic.morpher.cloud.client.CloudPlayerModelSync.disconnect();
        PrivacyMode.endSession();
        if (reloadLocalModels) {
            ClientModelManager.reloadLocalModels(null);
        }
    }
}
