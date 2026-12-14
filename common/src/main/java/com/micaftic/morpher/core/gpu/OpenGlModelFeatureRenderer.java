package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelRendererBridge.BoneRenderPass;
import com.micaftic.morpher.client.render.RenderContext;
import com.micaftic.morpher.client.renderer.WorldRenderState;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.core.render.SmGraphicsBackendDetector;
import com.micaftic.morpher.core.render.SmRenderBackendMode;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.submit.BatchableSubmit;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.Arrays;
import java.util.List;

/**
 * OpenGL GUI/PIP preview GPU-skinning feature renderer.
 *
 * <p>In MC 26.3 {@code PictureInPictureRenderer.prepare} invokes {@code submitCustomGeometry}
 * callbacks during {@code prepareFrame} before opening the PIP {@code RenderPass}, whereas
 * {@link FeatureRenderer#executeGroup} runs inside the active PIP {@code RenderPass} with the
 * PIP FBO and viewport already bound. Routing OpenGL GUI previews through this feature gives
 * model list cards and preview panes full GPU bone skinning with zero CPU vertex skinning.</p>
 */
public final class OpenGlModelFeatureRenderer implements FeatureRenderer<OpenGlModelFeatureRenderer.Draw> {
    public static final FeatureRendererType<Draw> TYPE = FeatureRendererType.create("SparkleMorpherOpenGlSkinning");

    /**
     * 止血开关：MC 26.x OpenGL 后端的 GUI/PIP 预览直绘默认停用。
     *
     * <p>该通道在 PIP 里自建 FBO、自己 {@code glUseProgram}、自己改全局 GL 状态
     * （{@link GpuRenderPath#tryRenderInPreviewPass}），收尾全靠手工快照回放。2026-12-13 的
     * 「HUD 四边形全黑」修过一次回放，同一天卡片又复现：整只模型被画成全黑剪影，
     * 连带 HUD 一起黑（状态回放没覆盖到的绑定点被后续 HUD 四边形沿用）。</p>
     *
     * <p>继续给 raw 直绘打补丁只是在挪下一次出口。26.2 的 Blaze3D 后端已经原生具备骨骼数据通道
     * （{@code UniformType.TEXEL_BUFFER} + {@code GpuFormat.RGBA32_FLOAT}），
     * 预览应当并入 Blaze3D 管线，而不是在管线外面自己管 FBO。</p>
     *
     * <p>停用后预览自动落到 {@code RenderBackendDecision} 的 {@code isPreview} 分支
     * （NATIVE_SIMD / JAVA，CPU 蒙皮，输出与参考实现一致），世界内渲染完全不受影响，仍走 raw GL。</p>
     *
     * <p>需要复现黑屏时加 {@code -Dsm.preview.gpu=true}。</p>
     */
    private static final boolean PREVIEW_GPU_DIRECT_ENABLED = Boolean.getBoolean("sm.preview.gpu");
    private static final java.util.concurrent.atomic.AtomicBoolean PREVIEW_DISABLED_NOTICE =
            new java.util.concurrent.atomic.AtomicBoolean();

    public record Draw(
            RenderType renderType,
            BuiltModel model,
            Matrix4f poseMatrix,
            Matrix3f normalMatrix,
            float[] boneParams,
            float[] stateBuffer,
            int renderPartMask,
            int packedLight,
            int packedOverlay,
            float r, float g, float b, float a,
            Identifier texture,
            boolean translucent
    ) implements BatchableSubmit {
        @Override public Object batchKey() { return renderType; }
        @Override public FeatureRendererType<Draw> featureType() { return TYPE; }
    }

    public static boolean trySubmit(
            SubmitNodeCollector collector,
            RenderType renderType,
            PoseStack.Pose pose,
            BuiltModel model,
            float[] bones,
            float[] state,
            int packedLight,
            int packedOverlay,
            float r, float g, float b, float a,
            Identifier texture,
            BoneRenderPass bonePass
    ) {
        return trySubmit(collector, renderType, pose, model, bones, state, packedLight, packedOverlay,
                r, g, b, a, texture, bonePass, 0);
    }

    public static boolean trySubmit(
            SubmitNodeCollector collector,
            RenderType renderType,
            PoseStack.Pose pose,
            BuiltModel model,
            float[] bones,
            float[] state,
            int packedLight,
            int packedOverlay,
            float r, float g, float b, float a,
            Identifier texture,
            BoneRenderPass bonePass,
            int renderPartMask
    ) {
        if (!RenderContext.isAnyPreview() || !WorldRenderState.isPreviewProjectionActive()) {
            return false;
        }
        if (!PREVIEW_GPU_DIRECT_ENABLED) {
            if (PREVIEW_DISABLED_NOTICE.compareAndSet(false, true)) {
                com.micaftic.morpher.YesSteveModel.LOGGER.info(
                        "[SM-GPU] OpenGL preview direct draw disabled (black cards/HUD); "
                                + "preview falls back to CPU skinning, world rendering unchanged");
            }
            return false;
        }
        if (bonePass != BoneRenderPass.ALL || renderType == null || renderType.isOutline()
                || model == null || model.bakedBones == null || model.bakedBones.isEmpty()
                || texture == null || bones == null) {
            return false;
        }
        var renderCfg = ConfigPolicies.render();
        if (!renderCfg.useGpuRenderer() || renderCfg.useCompatibilityRenderer()) {
            return false;
        }
        SmRenderBackendMode backendMode = ConfigPolicies.graphics().backendMode();
        if (backendMode == SmRenderBackendMode.VANILLA_PIPELINE_ONLY
                || backendMode == SmRenderBackendMode.DISABLED_GPU_ACCELERATION) {
            return false;
        }
        if (!SmGraphicsBackendDetector.isRawOpenGlAllowed()
                || !SmGraphicsBackendDetector.isOpenGlLegacyGpuRendererEnabled()
                || !GpuCapability.isAvailable()
                || !BoneSkinShader.ensureCompiled()) {
            return false;
        }
        if (!(collector.order(0) instanceof SubmitNodeCollection collection)) {
            return false;
        }
        float[] boneCopy = Arrays.copyOf(bones, bones.length);
        float[] stateCopy = state == null ? null : Arrays.copyOf(state, state.length);
        Draw draw = new Draw(
                renderType,
                model,
                new Matrix4f(pose.pose()),
                new Matrix3f(pose.normal()),
                boneCopy,
                stateCopy,
                renderPartMask,
                packedLight,
                packedOverlay,
                r, g, b, a,
                texture,
                renderType.hasBlending()
        );
        if (renderType.hasBlending()) {
            collection.translucentCustomGeometry.submit(draw);
        } else {
            collection.solid.submit(draw);
        }
        return true;
    }

    @Override
    public void prepareGroup(FeatureFrameContext context, List<Draw> submits, boolean ordered) {
    }

    @Override
    public void executeGroup(FeatureFrameContext context, OitStage stage, RenderPass pass,
                             int group, List<Draw> submits, boolean ordered) {
        if (stage != null || submits.isEmpty()) {
            return;
        }
        for (Draw draw : submits) {
            GpuRenderPath.tryRenderInPreviewPass(
                    draw.model,
                    draw.poseMatrix,
                    draw.normalMatrix,
                    draw.boneParams,
                    draw.stateBuffer,
                    draw.renderPartMask,
                    draw.packedLight,
                    draw.packedOverlay,
                    draw.r, draw.g, draw.b, draw.a,
                    draw.texture,
                    draw.translucent
            );
        }
    }

    @Override
    public void finishExecute(FeatureFrameContext context) {
    }
}
