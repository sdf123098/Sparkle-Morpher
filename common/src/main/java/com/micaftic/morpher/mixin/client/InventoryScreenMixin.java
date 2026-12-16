package com.micaftic.morpher.mixin.client;

import com.micaftic.morpher.client.renderer.ModelPreviewRenderer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.social.EntityPortraitWidget;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({EntityPortraitWidget.class})
public class InventoryScreenMixin {
    @Inject(at = {@At("HEAD")}, method = {"extractEntityInInventoryFollowsMouse(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIIIFFLnet/minecraft/world/entity/Entity;)V"})
    private static void recordGuiPreviewEntityPre(GuiGraphicsExtractor extractor, int x1, int y1, int x2, int y2, float scale, float yOffset, Entity entity, CallbackInfo ci) {
        ModelPreviewRenderer.setPreviewMode(true);
        // 26.4 moves inventory/GUI entity rendering onto EntityPortraitWidget and extracts state directly;
        // record the Entity for EntityRenderDispatcherMixin maid preview fallback (EntityPortraitWidget calls partialTick=1.0F).
        ModelPreviewRenderer.setGuiPreviewEntity(entity, 1.0f);
    }

    @Inject(at = {@At("RETURN")}, method = {"extractEntityInInventoryFollowsMouse(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIIIFFLnet/minecraft/world/entity/Entity;)V"})
    private static void recordGuiPreviewEntityPost(GuiGraphicsExtractor extractor, int x1, int y1, int x2, int y2, float scale, float yOffset, Entity entity, CallbackInfo ci) {
        ModelPreviewRenderer.setPreviewMode(false);
    }

    @Inject(at = {@At("HEAD")}, method = {"extractEntityInInventoryFollowsMouse(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIIIFFFLnet/minecraft/client/renderer/entity/state/EntityRenderState;)V"})
    private static void renderEntityInInventoryPre(GuiGraphicsExtractor extractor, int x1, int y1, int x2, int y2, float scale, float yOffset, float lookSensitivity, EntityRenderState state, CallbackInfo ci) {
        ModelPreviewRenderer.setPreviewMode(true);
    }

    @Inject(at = {@At("RETURN")}, method = {"extractEntityInInventoryFollowsMouse(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIIIFFFLnet/minecraft/client/renderer/entity/state/EntityRenderState;)V"})
    private static void renderEntityInInventoryPost(GuiGraphicsExtractor extractor, int x1, int y1, int x2, int y2, float scale, float yOffset, float lookSensitivity, EntityRenderState state, CallbackInfo ci) {
        ModelPreviewRenderer.setPreviewMode(false);
    }
}
