package com.micaftic.morpher.forge;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.ClientModelManager;
import com.micaftic.morpher.client.compat.touhoulittlemaid.TouhouLittleMaidClientCompat;
import com.micaftic.morpher.client.gui.ModernPlayerModelScreen;
import com.micaftic.morpher.client.renderer.AnimationDebugOverlay;
import com.micaftic.morpher.client.renderer.ExtraPlayerOverlay;
import com.micaftic.morpher.core.api.client.HudOverlay;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid = YesSteveModel.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class YesSteveModelForgeClient {
    private static HudOverlay debugOverlay;
    private static HudOverlay loadingOverlay;

    private YesSteveModelForgeClient() {
    }

    public static void bootstrap(IEventBus modBus) {
        CoreSceneForgeLifecycle.register(modBus);
        ModLoadingContext.get().registerExtensionPoint(
                ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory((mc, parentScreen) -> ModernPlayerModelScreen.settings(parentScreen)));
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        com.micaftic.morpher.api.SpmApiRegistry.installModVersion(
                ModList.get().getModContainerById(YesSteveModel.MOD_ID)
                        .map(c -> c.getModInfo().getVersion().toString())
                        .orElse(null));
        TouhouLittleMaidClientCompat.initOfficialCompat();
        debugOverlay = AnimationDebugOverlay.createOverlay();
        loadingOverlay = new ExtraPlayerOverlay();
        ClientModelManager.loadDefaultModel();
        ClientModelManager.reloadLocalModels(null);
    }

    public static void sendUnavailableMessage() {
        var player = Minecraft.getInstance().player;
        if (player != null) {
            player.sendSystemMessage(YesSteveModel.getUnavailableComponent());
        }
    }

    @Mod.EventBusSubscriber(modid = YesSteveModel.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static class GameBus {
        @SubscribeEvent
        public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
            SpmClientCommand.register(event.getDispatcher());
        }

        @SubscribeEvent
        public static void onRenderGui(RenderGuiEvent.Post event) {
            Minecraft mc = Minecraft.getInstance();
            float delta = event.getPartialTick();
            int w = mc.getWindow().getGuiScaledWidth();
            int h = mc.getWindow().getGuiScaledHeight();
            if (debugOverlay != null) debugOverlay.render(event.getGuiGraphics(), mc.font, delta, w, h);
            if (loadingOverlay != null) loadingOverlay.render(event.getGuiGraphics(), mc.font, delta, w, h);
        }
    }
}
