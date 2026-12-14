package com.micaftic.morpher.core.gpu;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.concurrent.atomic.AtomicBoolean;

public final class Blaze3DBoneSkinPipeline {
    static final Identifier SHADER = com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "core/blaze3d_bone_skin");
    static final Identifier TRANSLUCENT_SHADER = com.micaftic.morpher.core.api.resource.ResourceApi.nativeId(
            "sparkle_morpher", "core/blaze3d_bone_skin_translucent");
    /**
     * 顶点着色器：骨骼数据走 uniform texel buffer 的版本。
     *
     * <p>OpenGL 后端没有 storage buffer 绑定类型（Vulkan 那条路是宿主用 VK10 扩展硬开的），
     * 两端原生都支持的是 {@code UniformType.TEXEL_BUFFER} + {@code GpuFormat.RGBA32_FLOAT}。
     * 记录布局与 SSBO 版逐字节相同，只有读取方式从 {@code vec4[]} 换成 {@code texelFetch}。</p>
     */
    static final Identifier TEXEL_SHADER = com.micaftic.morpher.core.api.resource.ResourceApi.nativeId(
            "sparkle_morpher", "core/blaze3d_bone_skin_texel");
    /** 供 GPU 骨骼蒙皮渲染路径复用。 */
    public static final RenderPipeline PIPELINE = buildPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_bone_skin"),
                    SHADER, ColorTargetState.DEFAULT);

    /** Same skinning path with the entity-translucent blend state used by the world renderer. */
    public static final RenderPipeline TRANSLUCENT_PIPELINE = buildPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_bone_skin_translucent"),
            TRANSLUCENT_SHADER, new ColorTargetState(BlendFunction.TRANSLUCENT));

    /** texel-buffer 变体：OpenGL 后端用这一对（Vulkan 继续用上面那对 SSBO 管线）。 */
    public static final RenderPipeline GL_PIPELINE = buildTexelPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_bone_skin_gl"),
            SHADER, ColorTargetState.DEFAULT);

    public static final RenderPipeline GL_TRANSLUCENT_PIPELINE = buildTexelPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_bone_skin_gl_translucent"),
            TRANSLUCENT_SHADER, new ColorTargetState(BlendFunction.TRANSLUCENT));

    public static final RenderPipeline OUTLINE_PIPELINE = buildPipeline(
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/blaze3d_bone_outline"),
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "core/blaze3d_bone_outline"),
            ColorTargetState.DEFAULT, true);

    private static final AtomicBoolean pipelinesPrecompiled = new AtomicBoolean(false);
    private static final AtomicBoolean precompileWarned = new AtomicBoolean(false);

    /**
     * 预热两条骨骼皮肤管线，避免首次使用时在渲染热路径上编译。
     *
     * <p>必须在渲染线程调用（{@link GpuDevice} 已就绪）。失败不影响后续渲染——
     * {@code setPipeline} 仍会惰性编译；失败时保留重试（成功前每帧重试，日志只打一次）。</p>
     */
    public static void precompile(GpuDevice device) {
        if (device == null || pipelinesPrecompiled.get()) {
            return;
        }
        try {
            device.precompilePipeline(PIPELINE);
            device.precompilePipeline(TRANSLUCENT_PIPELINE);
            // OpenGL 后端走 texel-buffer 变体；预编译失败不影响惰性编译（成功前每帧重试）。
            device.precompilePipeline(GL_PIPELINE);
            device.precompilePipeline(GL_TRANSLUCENT_PIPELINE);
            pipelinesPrecompiled.set(true);
        } catch (Throwable t) {
            if (precompileWarned.compareAndSet(false, true)) {
                GpuDebugLog.warn("Blaze3D pipeline precompile failed (will retry lazily): {}", t.toString());
            }
        }
    }

    private static RenderPipeline buildPipeline(Identifier location, Identifier fragmentShader,
                                                ColorTargetState colorTargetState) {
        return buildPipeline(location, fragmentShader, colorTargetState, false);
    }

    private static RenderPipeline buildTexelPipeline(Identifier location, Identifier fragmentShader,
                                                     ColorTargetState colorTargetState) {
        return RenderPipeline
                .builder(RenderPipelines.MATRICES_FOG_LIGHT_DIR_SNIPPET)
                .withLocation(location)
                .withVertexShader(TEXEL_SHADER)
                .withFragmentShader(fragmentShader)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
                .withBindGroupLayout(BindGroupLayout.builder()
                        .withUniform(VulkanBoneStorage.NAME, UniformType.TEXEL_BUFFER, GpuFormat.RGBA32_FLOAT)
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
                .withDepthStencilState(java.util.Optional.of(DepthStencilState.DEFAULT))
                .build();
    }

    private static RenderPipeline buildPipeline(Identifier location, Identifier fragmentShader,
                                                ColorTargetState colorTargetState, boolean outline) {
        return RenderPipeline
                .builder(RenderPipelines.MATRICES_FOG_LIGHT_DIR_SNIPPET)
                .withLocation(location)
                .withVertexShader(SHADER)
                .withFragmentShader(fragmentShader)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
                .withBindGroupLayout(BindGroupLayout.builder()
                        .withUniform(VulkanBoneStorage.NAME, UniformType.UNIFORM_BUFFER)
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
                .withDepthStencilState(outline ? java.util.Optional.empty() : java.util.Optional.of(DepthStencilState.DEFAULT))
                .build();
    }

    private Blaze3DBoneSkinPipeline() {
    }
}
