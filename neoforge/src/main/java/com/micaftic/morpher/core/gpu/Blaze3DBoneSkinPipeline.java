package com.micaftic.morpher.core.gpu;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import com.mojang.blaze3d.systems.RenderSystem;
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

    @SuppressWarnings("deprecation") // NeoForge 把 String 重载标了过时；Identifier 重载会被拼进含冒号的路径
    public static final net.minecraft.client.renderer.oit.OitPipelineSet OIT_PIPELINES =
            // 26.3 的 OitPipelineSet.builder 第一个参数是**路径后缀**，会被拼进
            // "pipeline/oit_depth_bounds_<suffix>" 再走 Identifier.withDefaultNamespace——
            // 带冒号的 "ns:path" 会直接抛 IdentifierException 并把整个类初始化打死（实测踩过）。
            net.minecraft.client.renderer.oit.OitPipelineSet.builder("sparkle_morpher_bone_storage",
                    skinningBase(SHADER, TRANSLUCENT_SHADER))
                    .withDepthBoundsModifier(b -> b.withLocation(com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/bones_oit_depth")))
                    .withTransmittanceModifier(b -> b.withLocation(com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/bones_oit_transmittance")))
                    .withAccumulateModifier(b -> b.withLocation(com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/bones_oit_accumulate")))
                    .build();

    /**
     * OpenGL 后端的 OIT 变体。
     *
     * <p>OIT（depth-bounds / transmittance / accumulate）在两种后端上都会跑，而它的三条管线是
     * 同一对顶点/片元着色器换 snippet 生成的。GL 的骨数据通道是 texel buffer，若沿用
     * {@link #OIT_PIPELINES}，GL 上半透明模型会在 OIT 阶段按 SSBO 布局读骨矩阵 —— 表现为发饰/裙摆
     * 抖动或整块消失。所以 GL 侧必须有一整套由 texel 顶点着色器派生的 OIT 管线。</p>
     */
    @SuppressWarnings("deprecation")
    public static final net.minecraft.client.renderer.oit.OitPipelineSet GL_OIT_PIPELINES =
            net.minecraft.client.renderer.oit.OitPipelineSet.builder("sparkle_morpher_bone_storage_gl",
                    skinningBaseTexel(SHADER, TRANSLUCENT_SHADER))
                    .withDepthBoundsModifier(b -> b.withLocation(com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/bones_oit_depth_gl")))
                    .withTransmittanceModifier(b -> b.withLocation(com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/bones_oit_transmittance_gl")))
                    .withAccumulateModifier(b -> b.withLocation(com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "pipeline/bones_oit_accumulate_gl")))
                    .build();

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
            // 只预编译当前后端真正会用的那一对：GL 3.3 上 SSBO 版着色器（#version 430 + std430）
            // 根本编不过，无条件预编译会把失败日志刷屏并使 pipelinesPrecompiled 永远为 false。
            if (usesTexelPipeline()) {
                RenderSystem.getCompiledPipeline(GL_PIPELINE);
                RenderSystem.getCompiledPipeline(GL_TRANSLUCENT_PIPELINE);
            } else {
                RenderSystem.getCompiledPipeline(PIPELINE);
                RenderSystem.getCompiledPipeline(TRANSLUCENT_PIPELINE);
            }
            pipelinesPrecompiled.set(true);
        } catch (Throwable t) {
            if (precompileWarned.compareAndSet(false, true)) {
                GpuDebugLog.warn("Blaze3D pipeline precompile failed (will retry lazily): {}", t.toString());
            }
        }
    }

    /** 当前后端是否走 texel-buffer 变体（判断口径与 Blaze3DRenderPath 一致）。 */
    private static boolean usesTexelPipeline() {
        return com.micaftic.morpher.core.render.SmGraphicsBackendDetector.currentBackend()
                != com.micaftic.morpher.core.render.SmGraphicsBackend.VULKAN;
    }

    private static RenderPipeline buildPipeline(Identifier location, Identifier fragmentShader,
                                                ColorTargetState colorTargetState) {
        return buildPipeline(location, fragmentShader, colorTargetState, false);
    }

    private static RenderPipeline buildPipeline(Identifier location, Identifier fragmentShader,
                                                ColorTargetState colorTargetState, boolean outline) {
        return skinningBuilder(location, fragmentShader, colorTargetState, outline).build();
    }

    private static RenderPipeline buildTexelPipeline(Identifier location, Identifier fragmentShader,
                                                     ColorTargetState colorTargetState) {
        return skinningBuilderTexel(location, fragmentShader, colorTargetState).build();
    }

    private static RenderPipeline.Builder skinningBuilder(Identifier location, Identifier fragmentShader,
            ColorTargetState colorTargetState, boolean outline) {
        return skinningBase(location, fragmentShader)
                .withColorTargetState(colorTargetState)
                .withDepthStencilState(outline ? java.util.Optional.empty() : java.util.Optional.of(DepthStencilState.DEFAULT));
    }

    private static RenderPipeline.Builder skinningBuilderTexel(Identifier location, Identifier fragmentShader,
            ColorTargetState colorTargetState) {
        return skinningBaseTexel(location, fragmentShader)
                .withColorTargetState(colorTargetState)
                .withDepthStencilState(java.util.Optional.of(DepthStencilState.DEFAULT));
    }

    private static RenderPipeline.Builder skinningBase(Identifier location, Identifier fragmentShader) {
        return commonBase(location, fragmentShader, SHADER)
                .withBindGroupLayout(BindGroupLayout.builder()
                        .withUniform(VulkanBoneStorage.NAME, UniformType.UNIFORM_BUFFER)
                        .build());
    }

    private static RenderPipeline.Builder skinningBaseTexel(Identifier location, Identifier fragmentShader) {
        return commonBase(location, fragmentShader, TEXEL_SHADER)
                .withBindGroupLayout(BindGroupLayout.builder()
                        .withUniform(VulkanBoneStorage.NAME, UniformType.TEXEL_BUFFER, GpuFormat.RGBA32_FLOAT)
                        .build());
    }

    private static RenderPipeline.Builder commonBase(Identifier location, Identifier fragmentShader,
            Identifier vertexShader) {
        return RenderPipeline
                .builder(RenderPipelines.MATRICES_FOG_LIGHT_DIR_SNIPPET)
                .withLocation(location)
                .withVertexShader(vertexShader)
                .withFragmentShader(fragmentShader)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
                .withVertexBinding(0, VertexFormat.builder(0)
                        .addAttribute("Position", GpuFormat.RGB32_FLOAT)
                        .addAttribute("UV0", GpuFormat.RG32_FLOAT)
                        .addAttribute("Normal", GpuFormat.RGBA8_SNORM)
                        .addAttribute("BoneId", GpuFormat.R32_UINT)
                        .addAttribute("Cullable", GpuFormat.R32_UINT)
                        .build())
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withCull(false);
    }

    private Blaze3DBoneSkinPipeline() {
    }
}
