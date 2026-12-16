package com.micaftic.morpher.core.gpu;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.concurrent.atomic.AtomicBoolean;

/** Unified official Blaze3D TEXEL_BUFFER pipelines shared by OpenGL and Vulkan on 26.2. */
public final class Blaze3DBoneSkinPipeline {
    static final Identifier VERTEX_SHADER = com.micaftic.morpher.core.api.resource.ResourceApi.nativeId(
            "sparkle_morpher", "core/blaze3d_bone_skin_texel");
    static final Identifier OPAQUE_FRAGMENT_SHADER = com.micaftic.morpher.core.api.resource.ResourceApi.nativeId(
            "sparkle_morpher", "core/blaze3d_bone_skin");
    static final Identifier TRANSLUCENT_SHADER = com.micaftic.morpher.core.api.resource.ResourceApi.nativeId(
            "sparkle_morpher", "core/blaze3d_bone_skin_translucent");

    public static final RenderPipeline PIPELINE = buildPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_bone_skin"),
            OPAQUE_FRAGMENT_SHADER, ColorTargetState.DEFAULT, false);

    public static final RenderPipeline TRANSLUCENT_PIPELINE = buildPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_bone_skin_translucent"),
            TRANSLUCENT_SHADER, new ColorTargetState(BlendFunction.TRANSLUCENT), false);

    public static final RenderPipeline OUTLINE_PIPELINE = buildPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_bone_outline"),
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "core/blaze3d_bone_outline"),
            ColorTargetState.DEFAULT, true);

    private static final AtomicBoolean pipelinesPrecompiled = new AtomicBoolean(false);
    private static final AtomicBoolean precompileWarned = new AtomicBoolean(false);

    public static void precompile(GpuDevice device) {
        if (device == null || pipelinesPrecompiled.get()) {
            return;
        }
        try {
            device.precompilePipeline(PIPELINE);
            device.precompilePipeline(TRANSLUCENT_PIPELINE);
            pipelinesPrecompiled.set(true);
        } catch (Throwable t) {
            if (precompileWarned.compareAndSet(false, true)) {
                GpuDebugLog.warn("Blaze3D pipeline precompile failed (will retry lazily): {}", t.toString());
            }
        }
    }

    private static RenderPipeline buildPipeline(Identifier location, Identifier fragmentShader,
                                                ColorTargetState colorTargetState, boolean outline) {
        return RenderPipeline
                .builder(RenderPipelines.MATRICES_FOG_LIGHT_DIR_SNIPPET)
                .withLocation(location)
                .withVertexShader(VERTEX_SHADER)
                .withFragmentShader(fragmentShader)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
                .withBindGroupLayout(BindGroupLayout.builder()
                        .withUniform(Blaze3DBoneStorage.NAME, Blaze3DBoneStorage.DESCRIPTOR_TYPE, Blaze3DBoneStorage.FORMAT)
                        .build())
                .withVertexBinding(0, VertexFormat.builder(0)
                        .addAttribute("Position", GpuFormat.RGB32_FLOAT)
                        .addAttribute("UV0", GpuFormat.RG32_FLOAT)
                        .addAttribute("Normal", GpuFormat.RGBA8_SNORM)
                        .addAttribute("BoneId", GpuFormat.R32_UINT)
                        .addAttribute("Cullable", GpuFormat.R32_UINT)
                        .build())
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withCull(false)
                .withColorTargetState(colorTargetState)
                .withDepthStencilState(outline ? java.util.Optional.empty()
                        : java.util.Optional.of(DepthStencilState.DEFAULT))
                .build();
    }

    private Blaze3DBoneSkinPipeline() {
    }
}
