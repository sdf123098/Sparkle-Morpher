package com.micaftic.morpher.client.renderer.preview;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;

/** Portraits use vanilla extraction now that InventoryScreen dropped that preview helper. */
public final class PreviewPortraitState {
    private PreviewPortraitState() { }
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static EntityRenderState create(LocalPlayer player) {
        EntityRenderer<LocalPlayer, EntityRenderState> renderer = (EntityRenderer) Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(player);
        EntityRenderState state = renderer.createRenderState(player, 1.0f);
        renderer.extractRenderState(player, state, 1.0f);
        return state;
    }
}