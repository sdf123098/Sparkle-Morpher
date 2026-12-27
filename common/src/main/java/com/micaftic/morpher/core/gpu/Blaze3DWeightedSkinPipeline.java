package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.core.api.resource.ResourceApi;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/** Blaze3D GPU pipelines for weighted glTF skinning (MC 26.4 OpenGL + Vulkan). */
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

    public static final RenderPipeline OIT_DEPTH_CULL = buildOit(
            ResourceApi.nativeId("sparkle_morpher", "pipeline/weighted_cull_oit_depth"),
            RenderPipelines.OIT_DEPTH_BOUNDS_SNIPPET, true);
    public static final RenderPipeline OIT_TRANSMITTANCE_CULL = buildOit(
            ResourceApi.nativeId("sparkle_morpher", "pipeline/weighted_cull_oit_transmittance"),
            RenderPipelines.OIT_TRANSMITTANCE_SNIPPET, true);
    public static final RenderPipeline OIT_ACCUMULATE_CULL = buildOit(
            ResourceApi.nativeId("sparkle_morpher", "pipeline/weighted_cull_oit_accumulate"),
            RenderPipelines.OIT_ACCUMULATE_SNIPPET, true);

    public static final RenderPipeline OIT_DEPTH_NOCULL = buildOit(
            ResourceApi.nativeId("sparkle_morpher", "pipeline/weighted_nocull_oit_depth"),
            RenderPipelines.OIT_DEPTH_BOUNDS_SNIPPET, false);
    public static final RenderPipeline OIT_TRANSMITTANCE_NOCULL = buildOit(
            ResourceApi.nativeId("sparkle_morpher", "pipeline/weighted_nocull_oit_transmittance"),
            RenderPipelines.OIT_TRANSMITTANCE_SNIPPET, false);
    public static final RenderPipeline OIT_ACCUMULATE_NOCULL = buildOit(
            ResourceApi.nativeId("sparkle_morpher", "pipeline/weighted_nocull_oit_accumulate"),
            RenderPipelines.OIT_ACCUMULATE_SNIPPET, false);

    private static final AtomicBoolean precompiled = new AtomicBoolean(false);
    private static final AtomicBoolean precompileWarned = new AtomicBoolean(false);

    private Blaze3DWeightedSkinPipeline() {
    }

    public static void precompile(GpuDevice device) {
        if (device == null || precompiled.get()) {
            return;
        }
        try {
            RenderSystem.getCompiledPipeline(OPAQUE_CULL, null);
            RenderSystem.getCompiledPipeline(OPAQUE_NOCULL, null);
            RenderSystem.getCompiledPipeline(TRANSLUCENT_CULL, null);
            RenderSystem.getCompiledPipeline(TRANSLUCENT_NOCULL, null);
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

    public static RenderPipeline oitPipeline(boolean doubleSided, OitStage stage) {
        return switch (stage) {
            case DEPTH_BOUNDS -> doubleSided ? OIT_DEPTH_NOCULL : OIT_DEPTH_CULL;
            case TRANSMITTANCE -> doubleSided ? OIT_TRANSMITTANCE_NOCULL : OIT_TRANSMITTANCE_CULL;
            case ACCUMULATE -> doubleSided ? OIT_ACCUMULATE_NOCULL : OIT_ACCUMULATE_CULL;
        };
    }

    private static RenderPipeline buildPipeline(
            Identifier location,
            Identifier fragmentShader,
            ColorTargetState colorTargetState,
            boolean cull) {
        return skinningBase(fragmentShader, cull)
                .withColorTargetState(colorTargetState)
                .withDepthStencilState(Optional.of(DepthStencilState.DEFAULT))
                .withLocation(location)
                .build();
    }

    private static RenderPipeline buildOit(Identifier location, RenderPipeline.Snippet oitSnippet, boolean cull) {
        return skinningBase(TRANSLUCENT_SHADER, cull)
                .withSnippet(oitSnippet)
                .withLocation(location)
                .build();
    }

    private static RenderPipeline.Builder skinningBase(Identifier fragmentShader, boolean cull) {
        return RenderPipeline
                .builder(RenderPipelines.MATRICES_FOG_SNIPPET)
                .withBindGroupLayout(BindGroupLayouts.LIGHTING)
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
                .withCull(cull);
    }
}
