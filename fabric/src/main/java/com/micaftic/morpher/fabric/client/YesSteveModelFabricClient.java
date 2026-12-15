package com.micaftic.morpher.fabric.client;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.ClientModelManager;
import com.micaftic.morpher.client.compat.ClientRenderCompatibility;
import com.micaftic.morpher.client.compat.ClientRenderCompatibilityRegistry;
import com.micaftic.morpher.client.renderer.AnimationDebugOverlay;
import com.micaftic.morpher.client.renderer.ExtraPlayerOverlay;
import com.micaftic.morpher.core.architectury.registry.client.keymappings.KeyMappingRegistry;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.resources.Identifier;
import com.micaftic.morpher.core.api.client.HudOverlay;

public final class YesSteveModelFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        FabricLoader.getInstance()
                .getEntrypoints("sparkle_morpher_render_compat", ClientRenderCompatibility.class)
                .forEach(ClientRenderCompatibilityRegistry::register);
        OrihimeDirectModelCompat.init();
        com.micaftic.morpher.api.SpmApiRegistry.installModVersion(FabricLoader.getInstance().getModContainer(YesSteveModel.MOD_ID).map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse(null));
        SpmClientCommand.register();
        CoreSceneFabricLifecycle.register();
        CloudWorldLifecycleEvents.register();
        PeerLanClientNetworking.register();
        KeyMappingRegistry.getCustomKeyMappings().forEach(KeyMappingHelper::registerKeyMapping);

        HudOverlay debugOverlay = AnimationDebugOverlay.createOverlay();
        HudOverlay loadingOverlay = new ExtraPlayerOverlay();
        HudElementRegistry.attachElementAfter(VanillaHudElements.BOSS_BAR, com.micaftic.morpher.core.api.resource.ResourceApi.nativeId(YesSteveModel.MOD_ID, "hud_overlays"), new net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement() { public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor guiGraphics) {
            net.minecraft.client.DeltaTracker tickDelta = Minecraft.getInstance().getDeltaTracker();
            Minecraft mc = Minecraft.getInstance();
            float delta = tickDelta.getGameTimeDeltaPartialTick(false);
            int w = mc.getWindow().getGuiScaledWidth();
            int h = mc.getWindow().getGuiScaledHeight();
            Font font = mc.font;
            debugOverlay.render(guiGraphics, font, delta, w, h);
            loadingOverlay.render(guiGraphics, font, delta, w, h);
        }});
        ClientModelManager.loadDefaultModel();
        ClientModelManager.reloadLocalModels(null, false);
    }
}
