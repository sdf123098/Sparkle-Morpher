package com.micaftic.morpher.mixin.client;

import com.micaftic.morpher.core.gpu.VulkanBoneArena;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the Vulkan bone arena open across the full client frame (world + GUI/PIP previews),
 * including title-screen/no-world frames where {@code LevelRenderer.render} does not run.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "render()V", at = @At("HEAD"))
    private void spm$beginFrame(CallbackInfo ci) {
        VulkanBoneArena.beginFrame();
    }

    @Inject(method = "render()V", at = @At("RETURN"))
    private void spm$endFrame(CallbackInfo ci) {
        VulkanBoneArena.endFrame();
    }
}
