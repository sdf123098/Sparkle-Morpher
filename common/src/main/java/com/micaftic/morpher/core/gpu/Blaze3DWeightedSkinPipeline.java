package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.core.api.resource.ResourceApi;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.resources.Identifier;

import java.util.concurrent.atomic.AtomicBoolean;

/** Blaze3D 26.1.2 OpenGL GPU weighted skinning pipeline for glTF models. */
public final class Blaze3DWeightedSkinPipeline {
    private static final Identifier VERTEX_SHADER =
            ResourceApi.nativeId("sparkle_morpher", "core/blaze3d_weighted_skin");
    private static final Identifier SKIN_SHADER =
            ResourceApi.nativeId("sparkle_morpher", "core/blaze3d_weighted_skin");
    private static final Identifier TRANSLUCENT_SHADER =
            ResourceApi.nativeId("sparkle_morpher", "core/blaze3d_weighted_skin_translucent");

    private static final VertexFormatElement JOINTS0 =
            VertexFormatElement.register(10, 0, VertexFormatElement.Type.FLOAT, false, 4);
    private static final VertexFormatElement WEIGHTS0 =
            VertexFormatElement.register(11, 0, VertexFormatElement.Type.FLOAT, false, 4);

    public static final VertexFormat VERTEX_FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("UV0", VertexFormatElement.UV0)
            .add("Color", VertexFormatElement.COLOR)
            .add("Normal", Blaze3DBoneSkinPipeline.NORMAL_SNORM8)
            .add("Joints0", JOINTS0)
            .add("Weights0", WEIGHTS0)
            .build();

    public static final RenderPipeline OPAQUE_CULL = build(
            "pipeline/blaze3d_weighted_skin_gl_cull", SKIN_SHADER, ColorTargetState.DEFAULT, true);
    public static final RenderPipeline OPAQUE_NOCULL = build(
            "pipeline/blaze3d_weighted_skin_gl_nocull", SKIN_SHADER, ColorTargetState.DEFAULT, false);

    public static final RenderPipeline TRANSLUCENT_CULL = build(
            "pipeline/blaze3d_weighted_skin_gl_translucent_cull",
            TRANSLUCENT_SHADER, new ColorTargetState(BlendFunction.TRANSLUCENT), true);
    public static final RenderPipeline TRANSLUCENT_NOCULL = build(
            "pipeline/blaze3d_weighted_skin_gl_translucent_nocull",
            TRANSLUCENT_SHADER, new ColorTargetState(BlendFunction.TRANSLUCENT), false);

    private static final AtomicBoolean precompiled = new AtomicBoolean(false);
    private static final AtomicBoolean warned = new AtomicBoolean(false);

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
            if (warned.compareAndSet(false, true)) {
                GpuDebugLog.warn("Weighted glTF 26.1.2 pipeline precompile failed (will retry lazily): {}", t.toString());
            }
        }
    }

    public static RenderPipeline pipeline(boolean translucent, boolean doubleSided) {
        if (translucent) {
            return doubleSided ? TRANSLUCENT_NOCULL : TRANSLUCENT_CULL;
        }
        return doubleSided ? OPAQUE_NOCULL : OPAQUE_CULL;
    }

    private static RenderPipeline build(
            String locationPath,
            Identifier fragmentShader,
            ColorTargetState colorTargetState,
            boolean cull) {
        return RenderPipeline.builder()
                .withLocation(ResourceApi.nativeId("sparkle_morpher", locationPath))
                .withVertexShader(VERTEX_SHADER)
                .withFragmentShader(fragmentShader)
                .withSampler("Sampler0")
                .withSampler("Sampler1")
                .withSampler("Sampler2")
                .withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("Fog", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Lighting", UniformType.UNIFORM_BUFFER)
                .withUniform(Blaze3DBoneStorage.NAME, UniformType.TEXEL_BUFFER, TextureFormat.RGBA8)
                .withVertexFormat(VERTEX_FORMAT, VertexFormat.Mode.TRIANGLES)
                .withCull(cull)
                .withColorTargetState(colorTargetState)
                .withDepthStencilState(DepthStencilState.DEFAULT)
                .build();
    }
}
