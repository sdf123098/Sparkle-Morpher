package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.core.api.resource.ResourceApi;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.resources.Identifier;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/** Blaze3D GPU pipelines for weighted glTF skinning (OpenGL + Vulkan). */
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

    public static final OitPipelineSet OIT_CULL = buildOit(
            "sparkle_morpher_weighted_skin_cull", "pipeline/weighted_cull_oit_", true);
    public static final OitPipelineSet OIT_NOCULL = buildOit(
            "sparkle_morpher_weighted_skin_nocull", "pipeline/weighted_nocull_oit_", false);

    private static final AtomicBoolean precompiled = new AtomicBoolean(false);
    private static final AtomicBoolean precompileWarned = new AtomicBoolean(false);

    private Blaze3DWeightedSkinPipeline() {
    }

    public static void precompile(GpuDevice device) {
        if (device == null || precompiled.get()) {
            return;
        }
        try {
            RenderSystem.getCompiledPipeline(OPAQUE_CULL);
            RenderSystem.getCompiledPipeline(OPAQUE_NOCULL);
            RenderSystem.getCompiledPipeline(TRANSLUCENT_CULL);
            RenderSystem.getCompiledPipeline(TRANSLUCENT_NOCULL);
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
        return (doubleSided ? OIT_NOCULL : OIT_CULL).getPipeline(stage);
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

    @SuppressWarnings("deprecation") // NeoForge marks the String overload deprecated; Identifier overload changes the path.
    private static OitPipelineSet buildOit(String name, String prefix, boolean cull) {
        return OitPipelineSet.builder(name, skinningBase(TRANSLUCENT_SHADER, cull))
                .withDepthBoundsModifier(b -> b.withLocation(ResourceApi.nativeId("sparkle_morpher", prefix + "depth")))
                .withTransmittanceModifier(b -> b.withLocation(ResourceApi.nativeId("sparkle_morpher", prefix + "transmittance")))
                .withAccumulateModifier(b -> b.withLocation(ResourceApi.nativeId("sparkle_morpher", prefix + "accumulate")))
                .build();
    }

    private static RenderPipeline.Builder skinningBase(Identifier fragmentShader, boolean cull) {
        return RenderPipeline
                .builder(RenderPipelines.MATRICES_FOG_LIGHT_DIR_SNIPPET)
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
