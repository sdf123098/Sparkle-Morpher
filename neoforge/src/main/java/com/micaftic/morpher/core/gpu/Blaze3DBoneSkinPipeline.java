package com.micaftic.morpher.core.gpu;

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

import java.util.concurrent.atomic.AtomicBoolean;

public final class Blaze3DBoneSkinPipeline {
    /** The one vertex shader for both backends: samplerBuffer + texelFetch. */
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

    public static final RenderPipeline OIT_DEPTH_BOUNDS_PIPELINE = buildOitPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/bones_oit_depth"),
            RenderPipelines.OIT_DEPTH_BOUNDS_SNIPPET);

    public static final RenderPipeline OIT_TRANSMITTANCE_PIPELINE = buildOitPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/bones_oit_transmittance"),
            RenderPipelines.OIT_TRANSMITTANCE_SNIPPET);

    public static final RenderPipeline OIT_ACCUMULATE_PIPELINE = buildOitPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/bones_oit_accumulate"),
            RenderPipelines.OIT_ACCUMULATE_SNIPPET);

    private static final AtomicBoolean pipelinesPrecompiled = new AtomicBoolean(false);
    private static final AtomicBoolean precompileWarned = new AtomicBoolean(false);

    public static RenderPipeline oitPipeline(OitStage stage) {
        return switch (stage) {
            case DEPTH_BOUNDS -> OIT_DEPTH_BOUNDS_PIPELINE;
            case TRANSMITTANCE -> OIT_TRANSMITTANCE_PIPELINE;
            case ACCUMULATE -> OIT_ACCUMULATE_PIPELINE;
        };
    }

    public static void precompile(GpuDevice device) {
        if (device == null || pipelinesPrecompiled.get()) {
            return;
        }
        try {
            RenderSystem.getCompiledPipeline(PIPELINE, null);
            RenderSystem.getCompiledPipeline(TRANSLUCENT_PIPELINE, null);
            pipelinesPrecompiled.set(true);
        } catch (Throwable t) {
            if (precompileWarned.compareAndSet(false, true)) {
                GpuDebugLog.warn("Blaze3D pipeline precompile failed (will retry lazily): {}", t.toString());
            }
        }
    }

    private static RenderPipeline buildPipeline(Identifier location, Identifier fragmentShader,
                                                ColorTargetState colorTargetState, boolean outline) {
        return skinningBase(VERTEX_SHADER, fragmentShader)
                .withColorTargetState(colorTargetState)
                .withDepthStencilState(outline ? java.util.Optional.empty()
                        : java.util.Optional.of(DepthStencilState.DEFAULT))
                .withLocation(location)
                .build();
    }

    private static RenderPipeline buildOitPipeline(Identifier location, RenderPipeline.Snippet oitSnippet) {
        return skinningBase(VERTEX_SHADER, TRANSLUCENT_SHADER)
                .withSnippet(oitSnippet)
                .withLocation(location)
                .build();
    }

    private static RenderPipeline.Builder skinningBase(Identifier vertexShader, Identifier fragmentShader) {
        return RenderPipeline
                .builder(RenderPipelines.MATRICES_FOG_SNIPPET)
                .withBindGroupLayout(BindGroupLayouts.LIGHTING)
                .withVertexShader(vertexShader)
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
                .withPushConstantSize(Integer.BYTES);
    }

    private Blaze3DBoneSkinPipeline() {
    }
}
