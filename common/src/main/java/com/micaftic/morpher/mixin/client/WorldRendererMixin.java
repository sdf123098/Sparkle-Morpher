package com.micaftic.morpher.mixin.client;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.entity.EntityRenderCache;
import com.micaftic.morpher.client.renderer.ModelPreviewRenderer;
import com.micaftic.morpher.client.renderer.WorldRenderState;
import com.micaftic.morpher.core.gpu.VulkanBoneArena;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({LevelRenderer.class})
public class WorldRendererMixin {

    @Inject(method = {"render"}, at = @At("HEAD"))
    private void renderLevelPre(GraphicsResourceAllocator allocator, boolean renderBlockOutline, CameraRenderState cameraState, GpuBufferSlice fogBuffer, Vector4f fogColor, boolean renderSky, boolean renderBlockOutlineAgain, CallbackInfo ci) {
        // Bone storage is frame-scoped: rotate the arena slot before anything can allocate from it.
        VulkanBoneArena.beginFrame();
        if (YesSteveModel.isAvailable()) {
            WorldRenderState.begin(cameraState.projectionMatrix);
            ModelPreviewRenderer.setWorldRenderMode(true);
            EntityRenderCache.tick(Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
        }
    }

    @Inject(method = {"render"}, at = @At("RETURN"))
    private void renderLevelPost(GraphicsResourceAllocator allocator, boolean renderBlockOutline, CameraRenderState cameraState, GpuBufferSlice fogBuffer, Vector4f fogColor, boolean renderSky, boolean renderBlockOutlineAgain, CallbackInfo ci) {
        WorldRenderState.end();
        // Publish this frame's single bone-storage fence; the slot is reusable once it completes.
        VulkanBoneArena.endFrame();
        if (YesSteveModel.isAvailable()) {
            ModelPreviewRenderer.setWorldRenderMode(false);
        }
    }
}
