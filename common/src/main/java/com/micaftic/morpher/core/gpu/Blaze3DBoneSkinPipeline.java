package com.micaftic.morpher.core.gpu;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.resources.Identifier;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 26.1.2 的 Blaze3D 骨骼蒙皮管线（OpenGL 后端）。
 *
 * <p>与 26.2/26.3 的差别全部来自这一代 API：</p>
 * <ul>
 *   <li>没有 {@code BindGroupLayout} / {@code GpuFormat}：uniform 直接声明在管线上，
 *       纹理缓冲格式用 {@link TextureFormat}（这里只能用 {@code RGBA8}，见 {@link Blaze3DBoneStorage}）；</li>
 *   <li>没有 {@code withVertexBinding}/{@code addAttribute}：顶点格式是列好的
 *       {@link VertexFormatElement} 序列，属性名由 {@code VertexFormat.Builder#add} 给定，
 *       GL 侧按名字串行 {@code glBindAttribLocation}，所以着色器里不写 {@code layout(location)}；</li>
 *   <li>管线片元阶段不区分 OIT（26.1.2 没有 OIT 阶段），半透明就是一遍 TRANSLUCENT 管线。</li>
 * </ul>
 */
public final class Blaze3DBoneSkinPipeline {
    private static final Identifier VERTEX_SHADER =
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "core/blaze3d_bone_skin_texel");
    private static final Identifier SKIN_SHADER =
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "core/blaze3d_bone_skin");
    private static final Identifier TRANSLUCENT_SHADER =
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "core/blaze3d_bone_skin_translucent");
    private static final Identifier OUTLINE_SHADER =
            com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", "core/blaze3d_bone_outline");

    /**
     * 自定义顶点元素（26.1.2 只内置 POSITION/COLOR/UV0/UV1/UV2/NORMAL/LINE_WIDTH 七个 id）。
     *
     * <p>BoneId/Cullable 必须是未归一化的整型元素——GL 侧对「非 FLOAT 且非归一化」的元素走
     * {@code glVertexAttribIFormat}，与着色器里的 {@code in uint} 对应；
     * Normal 用归一化的 BYTE×4，与 26.2/26.3 的 {@code RGBA8_SNORM} 逐字节一致。</p>
     */
    private static final VertexFormatElement BONE_ID =
            VertexFormatElement.register(7, 0, VertexFormatElement.Type.UINT, false, 1);
    private static final VertexFormatElement CULLABLE =
            VertexFormatElement.register(8, 0, VertexFormatElement.Type.UINT, false, 1);
    private static final VertexFormatElement NORMAL_SNORM8 =
            VertexFormatElement.register(9, 0, VertexFormatElement.Type.BYTE, true, 4);

    /**
     * 顶点布局：Position(12) + UV0(8) + Normal(4) + BoneId(4) + Cullable(4) = 32 字节，
     * 与 26.2/26.3 的 Blaze3D 网格逐字节相同（网格装配代码因此可以共用同一套字节布局）。
     */
    public static final VertexFormat VERTEX_FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("UV0", VertexFormatElement.UV0)
            .add("Normal", NORMAL_SNORM8)
            .add("BoneId", BONE_ID)
            .add("Cullable", CULLABLE)
            .build();

    public static final RenderPipeline PIPELINE = build(
            "pipeline/blaze3d_bone_skin_gl", SKIN_SHADER, ColorTargetState.DEFAULT, true);

    public static final RenderPipeline TRANSLUCENT_PIPELINE = build(
            "pipeline/blaze3d_bone_skin_gl_translucent", TRANSLUCENT_SHADER,
            new ColorTargetState(BlendFunction.TRANSLUCENT), true);

    /** 选中描边：不写深度、不测深度，与 26.2/26.3 的 outline 管线同义。 */
    public static final RenderPipeline OUTLINE_PIPELINE = build(
            "pipeline/blaze3d_bone_outline_gl", OUTLINE_SHADER, ColorTargetState.DEFAULT, false);

    private static final AtomicBoolean precompiled = new AtomicBoolean(false);
    private static final AtomicBoolean warned = new AtomicBoolean(false);

    private Blaze3DBoneSkinPipeline() {
    }

    public static void precompile(GpuDevice device) {
        if (device == null || precompiled.get()) {
            return;
        }
        try {
            device.precompilePipeline(PIPELINE);
            device.precompilePipeline(TRANSLUCENT_PIPELINE);
            precompiled.set(true);
        } catch (Throwable t) {
            if (warned.compareAndSet(false, true)) {
                GpuDebugLog.warn("Blaze3D 26.1.2 pipeline precompile failed (will retry lazily): {}", t.toString());
            }
        }
    }

    private static RenderPipeline build(String locationPath, Identifier fragmentShader,
            ColorTargetState colorTargetState, boolean depthTest) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
                .withLocation(com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("sparkle_morpher", locationPath))
                .withVertexShader(VERTEX_SHADER)
                .withFragmentShader(fragmentShader)
                .withSampler("Sampler0")
                .withSampler("Sampler1")
                .withSampler("Sampler2")
                // RenderSystem.bindDefaultUniforms 按名字填这四个 UBO；着色器里的 include 声明的就是它们。
                .withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("Fog", UniformType.UNIFORM_BUFFER)
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Lighting", UniformType.UNIFORM_BUFFER)
                .withUniform(Blaze3DBoneStorage.NAME, UniformType.TEXEL_BUFFER, TextureFormat.RGBA8)
                .withVertexFormat(VERTEX_FORMAT, VertexFormat.Mode.TRIANGLES)
                .withCull(false)
                .withColorTargetState(colorTargetState);
        if (depthTest) {
            builder = builder.withDepthStencilState(DepthStencilState.DEFAULT);
        }
        return builder.build();
    }
}
