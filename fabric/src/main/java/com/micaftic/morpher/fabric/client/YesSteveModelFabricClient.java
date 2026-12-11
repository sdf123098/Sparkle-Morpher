package com.micaftic.morpher.fabric.client;

import com.micaftic.morpher.client.ClientModelManager;
import com.micaftic.morpher.client.compat.ClientRenderCompatibility;
import com.micaftic.morpher.client.compat.ClientRenderCompatibilityRegistry;
import com.micaftic.morpher.client.renderer.AnimationDebugOverlay;
import com.micaftic.morpher.client.renderer.ExtraPlayerOverlay;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import com.micaftic.morpher.core.api.client.HudOverlay;

public final class YesSteveModelFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        CoreSceneFabricLifecycle.register();
        net.fabricmc.loader.api.FabricLoader.getInstance()
                .getEntrypoints("sparkle_morpher_render_compat", ClientRenderCompatibility.class)
                .forEach(ClientRenderCompatibilityRegistry::register);
        OrihimeDirectModelCompat.init();
        com.micaftic.morpher.api.SpmApiRegistry.installModVersion(net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(com.micaftic.morpher.YesSteveModel.MOD_ID).map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse(null));
        SpmClientCommand.register();
        FabricClientResourceLifecycle.register();
        CloudWorldLifecycleEvents.register();
        PeerLanClientNetworking.register();
        HudOverlay debugOverlay = AnimationDebugOverlay.createOverlay();
        HudOverlay loadingOverlay = new ExtraPlayerOverlay();
        HudRenderCallback.EVENT.register((guiGraphics, tickDelta) -> {
            Minecraft mc = Minecraft.getInstance();
            float delta = tickDelta.getGameTimeDeltaPartialTick(false);
            int w = mc.getWindow().getGuiScaledWidth();
            int h = mc.getWindow().getGuiScaledHeight();
            debugOverlay.render(guiGraphics, mc.font, delta, w, h);
            loadingOverlay.render(guiGraphics, mc.font, delta, w, h);
        });

        ClientModelManager.loadDefaultModel();
        ClientModelManager.reloadLocalModels(null);
    }
}
