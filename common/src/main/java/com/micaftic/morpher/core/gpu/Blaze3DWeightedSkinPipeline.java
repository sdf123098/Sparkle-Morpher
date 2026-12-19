package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.core.api.resource.ResourceApi;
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

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/** Unified official Blaze3D weighted glTF pipelines shared by OpenGL and Vulkan on 26.2. */
public final class Blaze3DWeightedSkinPipeline {
    static final Identifier VERTEX_SHADER = ResourceApi.nativeId(
            "sparkle_morpher", "core/blaze3d_weighted_skin");
    static final Identifier OPAQUE_FRAGMENT_SHADER = ResourceApi.nativeId(
            "sparkle_morpher", "core/blaze3d_weighted_skin");
    static final Identifier TRANSLUCENT_SHADER = ResourceApi.nativeId(
            "sparkle_morpher", "core/blaze3d_weighted_skin_translucent");

    public static final RenderPipeline OPAQUE_CULL = buildPipeline(
            ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_weighted_skin_cull"),
            OPAQUE_FRAGMENT_SHADER, ColorTargetState.DEFAULT, true);
    public static final RenderPipeline OPAQUE_NOCULL = buildPipeline(
            ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_weighted_skin_nocull"),
            OPAQUE_FRAGMENT_SHADER, ColorTargetState.DEFAULT, false);

    public static final RenderPipeline TRANSLUCENT_CULL = buildPipeline(
            ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_weighted_skin_translucent_cull"),
            TRANSLUCENT_SHADER, new ColorTargetState(BlendFunction.TRANSLUCENT), true);
    public static final RenderPipeline TRANSLUCENT_NOCULL = buildPipeline(
            ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_weighted_skin_translucent_nocull"),
            TRANSLUCENT_SHADER, new ColorTargetState(BlendFunction.TRANSLUCENT), false);

    private static final AtomicBoolean precompiled = new AtomicBoolean(false);
    private static final AtomicBoolean precompileWarned = new AtomicBoolean(false);

    private Blaze3DWeightedSkinPipeline() {
    }

    public static void precompile(GpuDevice device) {
        if (device == null || precompiled.get()) {
            return;
        }
        try {
            device.precompilePipeline(OPAQUE_CULL);
            device.precompilePipeline(OPAQUE_NOCULL);
            device.precompilePipeline(TRANSLUCENT_CULL);
            device.precompilePipeline(TRANSLUCENT_NOCULL);
            precompiled.set(true);
        } catch (Throwable t) {
            if (precompileWarned.compareAndSet(false, true)) {
                GpuDebugLog.warn("Weighted glTF pipeline precompile failed (will retry lazily): {}", t.toString());
            }
        }
    }

    public static RenderPipeline pipeline(boolean translucent, boolean doubleSided) {
        if (translucent) {
            return doubleSided ? TRANSLUCENT_NOCULL : TRANSLUCENT_CULL;
        }
        return doubleSided ? OPAQUE_NOCULL : OPAQUE_CULL;
    }

    private static RenderPipeline buildPipeline(
            Identifier location,
            Identifier fragmentShader,
            ColorTargetState colorTargetState,
            boolean cull) {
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
                        .addAttribute("Color", GpuFormat.RGBA8_UNORM)
                        .addAttribute("Normal", GpuFormat.RGBA8_SNORM)
                        .addAttribute("Joints0", GpuFormat.RGBA32_FLOAT)
                        .addAttribute("Weights0", GpuFormat.RGBA32_FLOAT)
                        .build())
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withCull(cull)
                .withColorTargetState(colorTargetState)
                .withDepthStencilState(Optional.of(DepthStencilState.DEFAULT))
                .build();
    }
}
