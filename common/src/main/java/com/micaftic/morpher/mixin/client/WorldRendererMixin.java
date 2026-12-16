package com.micaftic.morpher.mixin.client;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.entity.EntityRenderCache;
import com.micaftic.morpher.client.renderer.ModelPreviewRenderer;
import com.micaftic.morpher.client.renderer.WorldRenderState;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({LevelRenderer.class})
public class WorldRendererMixin {

    @Inject(method = {"render"}, at = @At("HEAD"))
    private void renderLevelPre(GraphicsResourceAllocator allocator, boolean renderBlockOutline, CameraRenderState cameraState, GpuBufferSlice fogBuffer, boolean renderSky, CallbackInfo ci) {
        if (YesSteveModel.isAvailable()) {
            WorldRenderState.begin(cameraState.projectionMatrix);
            ModelPreviewRenderer.setWorldRenderMode(true);
            EntityRenderCache.tick(Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
        }
    }

    @Inject(method = {"render"}, at = @At("RETURN"))
    private void renderLevelPost(GraphicsResourceAllocator allocator, boolean renderBlockOutline, CameraRenderState cameraState, GpuBufferSlice fogBuffer, boolean renderSky, CallbackInfo ci) {
        WorldRenderState.end();
        WorldRenderState.endFrame();
        if (YesSteveModel.isAvailable()) {
            ModelPreviewRenderer.setWorldRenderMode(false);
        }
    }
}
