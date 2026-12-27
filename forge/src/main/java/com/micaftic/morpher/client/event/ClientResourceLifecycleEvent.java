package com.micaftic.morpher.client.event;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.audio.AudioStreamCache;
import com.micaftic.morpher.client.ClientModelManager;
import com.micaftic.morpher.client.entity.EntityRenderCache;
import com.micaftic.morpher.client.upload.CloudUploadRuntime;
import com.micaftic.morpher.core.gpu.BlurStack;
import com.micaftic.morpher.core.gpu.GpuRenderPath;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.event.GameShuttingDownEvent;

@Mod.EventBusSubscriber(modid = YesSteveModel.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientResourceLifecycleEvent {
    private ClientResourceLifecycleEvent() {
    }

    public static void register() {
    }

    @SubscribeEvent
    public static void onDisconnect(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        cleanup("client disconnect");
    }

    @SubscribeEvent
    public static void onGameShuttingDown(GameShuttingDownEvent event) {
        EntityRenderCache.clear();
        ClientModelManager.onClientStopping();
        cleanup("client stopping");
        CloudUploadRuntime.clear();
    }

    private static void cleanup(String reason) {
        com.micaftic.morpher.client.renderer.preview.GuiModelRenderer.clearCardPreviews();
        com.micaftic.morpher.client.peer.ClientPeerRuntime.disconnect();
        com.micaftic.morpher.capability.client.PlayerCapabilityClientStore.clear();
        com.micaftic.morpher.capability.VehicleCapability.clear();
        com.micaftic.morpher.capability.ProjectileCapability.clear();
        com.micaftic.morpher.core.compat.touhoulittlemaid.MaidCapability.clear();
        com.micaftic.morpher.core.compat.parcool.ParcoolCompatImpl.clear();
        ClientModelManager.releaseServerSyncedModels(reason);
        GpuRenderPath.disposeAllMeshes(reason);
        AudioStreamCache.clearAll(reason);
        BlurStack.disposeAll(reason);
    }
}
