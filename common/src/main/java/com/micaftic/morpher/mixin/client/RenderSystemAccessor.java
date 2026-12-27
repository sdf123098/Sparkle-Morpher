package com.micaftic.morpher.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RenderSystem.class)
public interface RenderSystemAccessor {
    @Accessor(value = "shaderLightDirections", remap = false)
    static Vector3f[] ysm$getShaderLightDirections() {
        return null;
    }
}
