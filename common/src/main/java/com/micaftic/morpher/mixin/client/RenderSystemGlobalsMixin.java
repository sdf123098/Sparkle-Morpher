package com.micaftic.morpher.mixin.client;

import com.micaftic.morpher.core.gpu.GlobalsUniformBinder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * One hook on the engine's own uniform choke point instead of one mixin per atlas call site.
 *
 * <p>{@code bindDefaultUniforms} is where Projection, Fog and Globals are bound, so every
 * pass that needs them passes through here — the atlas upload, the sprite-animation upload,
 * and whatever a future version adds. The handler only fills in Globals when it is still
 * missing, i.e. before the first frame has published it.</p>
 */
@Mixin(RenderSystem.class)
public class RenderSystemGlobalsMixin {
    @Inject(method = "bindDefaultUniforms", at = @At("HEAD"))
    private static void sparkleMorpher$ensureGlobals(RenderPass pass, CallbackInfo callback) {
        GlobalsUniformBinder.ensureBound();
    }
}
