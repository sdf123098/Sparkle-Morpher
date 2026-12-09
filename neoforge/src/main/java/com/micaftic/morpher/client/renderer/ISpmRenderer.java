package com.micaftic.morpher.client.renderer;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.compat.ClientRenderCompatibilityRegistry;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.entity.SpmVehicleEntity;
import com.micaftic.morpher.client.render.GlowAdditiveRenderTypes;
import com.micaftic.morpher.client.render.ModelRendererBridge;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.core.gpu.Blaze3DModelFramePass;
import com.micaftic.morpher.core.gpu.VulkanModelFeatureRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

public interface ISpmRenderer<T extends HostAnimatable<?>> {
    ModelRenderDebug MODEL_RENDER_DEBUG = new ModelRenderDebug();

    /** Glow diagnostics, opt-in via -Dsm.glow.debug=true; no behavior change. */
    boolean GLOW_DEBUG = Boolean.getBoolean("sm.glow.debug");
    int GLOW_DEBUG_EVERY = 120;
    java.util.concurrent.atomic.AtomicLong GLOW_DEBUG_TICKS = new java.util.concurrent.atomic.AtomicLong();
    /** 「柔边材质已并入共享实例」的一次性提示，避免每帧刷日志。 */
    java.util.concurrent.atomic.AtomicBoolean GLOW_SOFT_MERGED_NOTICE = new java.util.concurrent.atomic.AtomicBoolean();

    MultiBufferSource getCurrentRTB();

    default void setCurrentRTB(MultiBufferSource bufferSource) {
    }

    default void renderWithBone(ModelScenePose model, T animatable, float partialTick, PoseStack poseStack,
                                @Nullable MultiBufferSource bufferSource, @Nullable VertexConsumer vertexConsumer,
                                int packedLight, int packedOverlayIn, float red, float green, float blue, float alpha) {
        setCurrentRTB(bufferSource);
        renderEarly(animatable, poseStack, partialTick, bufferSource, vertexConsumer, packedLight, packedOverlayIn, red, green, blue, alpha);
        renderLate(animatable, poseStack, partialTick, bufferSource, vertexConsumer, packedLight, packedOverlayIn, red, green, blue, alpha);
    }

    default void renderWithBoneAndRenderType(ModelScenePose model, T animatable, float partialTick, RenderType renderType,
                                             PoseStack poseStack, @Nullable MultiBufferSource bufferSource, int textureIndex,
                                             @Nullable VertexConsumer vertexConsumer, int packedLight, int packedOverlay,
                                             float red, float green, float blue, float alpha) {
        renderWithBoneAndRenderType(model, animatable, partialTick, renderType, poseStack, bufferSource, textureIndex,
                vertexConsumer, packedLight, packedOverlay, red, green, blue, alpha, animatable.getTextureLocation());
    }

    default void renderWithBoneAndRenderType(ModelScenePose model, T animatable, float partialTick, RenderType renderType,
                                             PoseStack poseStack, @Nullable MultiBufferSource bufferSource, int textureIndex,
                                             @Nullable VertexConsumer vertexConsumer, int packedLight, int packedOverlay,
                                             float red, float green, float blue, float alpha, Identifier textureLocation) {
        SubmitNodeCollector collector = SubmitRenderContext.get();
        boolean allowDirectGpuRenderer = !(animatable instanceof SpmVehicleEntity);
        boolean hasEmissiveBones = vertexConsumer == null && textureLocation != null
                && ModelRendererBridge.shouldUseEmissiveBoneMaterial(model.getGeoModel(), model.getAbsPivotData());
        // Glow bones need their own pass whenever we can render them: the additive material is what
        // turns a soft-alpha glow texture into light instead of a hard cutout silhouette, and it can
        // only be applied to a pass that contains glow bones exclusively. A renderer module can also
        // ask for the split (caustica reads material semantics at capture boundaries); either reason
        // is enough. Previously this required the module, so a plain install split nothing and the
        // glow bones were drawn with the ordinary cutout material.
        boolean additiveGlowPass = ConfigPolicies.render().glowAdditiveBlend();
        boolean splitEmissiveBones = hasEmissiveBones && !renderType.isOutline()
                && (additiveGlowPass || ClientRenderCompatibilityRegistry.requiresEmissiveBoneSplit());
        if (collector != null && vertexConsumer == null) {
            animatable.resetAnimationState();
            float[] rawMatrixData = model.getMatrixData();
            float[] rawAbsPivotData = model.getAbsPivotData();
            boolean previewMode = ModelPreviewRenderer.isPreview();
            boolean extraPlayerMode = ModelPreviewRenderer.isExtraPlayer();
            boolean worldRenderMode = ModelPreviewRenderer.isWorldRender();
            ModelRendererBridge.BoneRenderPass basePass = splitEmissiveBones
                    ? ModelRendererBridge.BoneRenderPass.NON_GLOW
                    : ModelRendererBridge.BoneRenderPass.ALL;
            if (GLOW_DEBUG && model.getGeoModel() != null && model.getGeoModel().hasGlowBones()
                    && GLOW_DEBUG_TICKS.incrementAndGet() % GLOW_DEBUG_EVERY == 0) {
                com.micaftic.morpher.YesSteveModel.LOGGER.info(
                        "[SM-GLOW] draw pass={} splitEmissive={} hasEmissive={} vertexConsumer={}"
                                + " collector={} renderType={} preview={}",
                        basePass, splitEmissiveBones, hasEmissiveBones,
                        vertexConsumer == null ? "null" : "nonnull", collector != null,
                        renderType, previewMode);
            }
            if (VulkanModelFeatureRenderer.trySubmit(
                    collector, renderType, poseStack.last(), model.getGeoModel(), rawMatrixData, rawAbsPivotData,
                    packedLight, packedOverlay, red, green, blue, alpha, textureLocation, basePass)) {
                if (splitEmissiveBones) {
                    RenderType emissiveType = glowMaterial(textureLocation);
                    if (!VulkanModelFeatureRenderer.trySubmit(
                            collector, emissiveType, poseStack.last(), model.getGeoModel(), rawMatrixData, rawAbsPivotData,
                            packedLight, packedOverlay, red, green, blue, alpha, textureLocation, ModelRendererBridge.BoneRenderPass.GLOW)) {
                        float[] matrixDataCopy = Arrays.copyOf(rawMatrixData, rawMatrixData.length);
                        float[] absPivotDataCopy = Arrays.copyOf(rawAbsPivotData, rawAbsPivotData.length);
                        collector.order(1).submitCustomGeometry(poseStack, emissiveType, (pose, buffer) ->
                                renderSubmittedGeometry(collector, buffer, pose, model, matrixDataCopy, absPivotDataCopy,
                                        textureIndex, packedLight, packedOverlay, red, green, blue, alpha,
                                        textureLocation, previewMode, extraPlayerMode, worldRenderMode,
                                        false, ModelRendererBridge.BoneRenderPass.GLOW));
                    }
                }
                if (!renderType.isOutline() && animatable.getEntity() instanceof Entity entity
                        && entity.isCurrentlyGlowing()) {
                    renderType.outline().ifPresent(outline -> {
                        int color = entity.getTeamColor();
                        VulkanModelFeatureRenderer.trySubmit(
                                collector, outline, poseStack.last(), model.getGeoModel(), rawMatrixData, rawAbsPivotData,
                                packedLight, packedOverlay,
                                ((color >> 16) & 255) / 255f,
                                ((color >> 8) & 255) / 255f,
                                (color & 255) / 255f,
                                1f, textureLocation, ModelRendererBridge.BoneRenderPass.ALL);
                    });
                }
                setCurrentModelRenderCycle(RenderCycle.REPEATED);
                return;
            }
            float[] matrixData = Arrays.copyOf(rawMatrixData, rawMatrixData.length);
            float[] absPivotData = Arrays.copyOf(rawAbsPivotData, rawAbsPivotData.length);
            if (basePass == ModelRendererBridge.BoneRenderPass.ALL
                    && Blaze3DModelFramePass.tryDefer(
                            model.getGeoModel(), poseStack.last(), matrixData, absPivotData,
                            textureIndex, 0, packedLight, packedOverlay, red, green, blue, alpha, textureLocation,
                            animatable.getEntity() instanceof Entity deferredEntity
                                    && deferredEntity.isCurrentlyGlowing())) {
                setCurrentModelRenderCycle(RenderCycle.REPEATED);
                return;
            }
            collector.submitCustomGeometry(poseStack, renderType, (pose, buffer) ->
                    renderSubmittedGeometry(collector, buffer, pose, model, matrixData, absPivotData, textureIndex,
                            packedLight, packedOverlay, red, green, blue, alpha, textureLocation, previewMode,
                            extraPlayerMode, worldRenderMode, allowDirectGpuRenderer, basePass));
            if (splitEmissiveBones) {
                RenderType emissiveType = glowMaterial(textureLocation);
                // Submit after order(0) so NON_GLOW (writeDepth=true) always draws before GLOW (writeDepth=false)
                // instead of racing in SimpleFeatureRenderPhase's HashMap iteration order.
                collector.order(1).submitCustomGeometry(poseStack, emissiveType, (pose, buffer) ->
                        renderSubmittedGeometry(collector, buffer, pose, model, matrixData, absPivotData, textureIndex,
                                packedLight, packedOverlay, red, green, blue, alpha, textureLocation, previewMode,
                                extraPlayerMode, worldRenderMode, false, ModelRendererBridge.BoneRenderPass.GLOW));
            }
            setCurrentModelRenderCycle(RenderCycle.REPEATED);
            return;
        }
        animatable.resetAnimationState();
        if (GLOW_DEBUG && model.getGeoModel() != null && model.getGeoModel().hasGlowBones()
                && GLOW_DEBUG_TICKS.incrementAndGet() % GLOW_DEBUG_EVERY == 0) {
            // Direct MultiBufferSource path (no SubmitNodeCollector in the current context).
            com.micaftic.morpher.YesSteveModel.LOGGER.info(
                    "[SM-GLOW] draw pass={} splitEmissive={} hasEmissive={} vertexConsumer={} collector=false"
                            + " renderType={} bufferSource={} texture={} preview={}",
                    splitEmissiveBones ? ModelRendererBridge.BoneRenderPass.NON_GLOW : ModelRendererBridge.BoneRenderPass.ALL,
                    splitEmissiveBones, hasEmissiveBones, vertexConsumer == null ? "null" : "nonnull",
                    renderType, bufferSource == null ? "null" : "nonnull", textureLocation,
                    ModelPreviewRenderer.isPreview());
        }
        if (splitEmissiveBones && bufferSource != null) {
            VertexConsumer baseBuffer = bufferSource.getBuffer(renderType);
            ModelRendererBridge.renderMeshPass(baseBuffer, poseStack.last(), model.getGeoModel(),
                    model.getMatrixData(), model.getAbsPivotData(), textureIndex, 0, packedLight, packedOverlay,
                    red, green, blue, alpha, textureLocation, false, ModelRendererBridge.BoneRenderPass.NON_GLOW);
            VertexConsumer emissiveBuffer = bufferSource.getBuffer(glowMaterial(textureLocation));
            ModelRendererBridge.renderMeshPass(emissiveBuffer, poseStack.last(), model.getGeoModel(),
                    model.getMatrixData(), model.getAbsPivotData(), textureIndex, 0, packedLight, packedOverlay,
                    red, green, blue, alpha, textureLocation, false, ModelRendererBridge.BoneRenderPass.GLOW);
        } else {
            if (vertexConsumer == null) {
                vertexConsumer = bufferSource.getBuffer(renderType);
            }
            ModelRendererBridge.renderMesh(vertexConsumer, poseStack.last(), model.getGeoModel(),
                    model.getMatrixData(), model.getAbsPivotData(), textureIndex, 0, packedLight, packedOverlay,
                    red, green, blue, alpha, textureLocation, allowDirectGpuRenderer);
        }
        setCurrentModelRenderCycle(RenderCycle.REPEATED);
    }

    /**
     * Material for the glow-only pass (NeoForge side, must match the Fabric implementation).
     *
     * <p><b>只用一个共享实例。</b>{@code RenderType} 的身份决定半透明批次：曾经为了「柔边光环」另建
     * {@code sparkle_morpher_glow_soft}（管线其实与 {@code entityTranslucentEmissive} 完全相同），
     * 结果发光骨被拆进独立批次、排到眼皮/脸之后；半透明不写深度，0.15 单位厚的瞳孔薄片就被盖掉，
     * 观感是「两只眼同色」（2026-12-09 实机 A/B 定案）。柔边来自 alpha 混合本身，共享实例照样保留。</p>
     */
    private static RenderType glowMaterial(Identifier textureLocation) {
        if (textureLocation == null) {
            throw new IllegalStateException("glow pass requires a texture location");
        }
        if (ConfigPolicies.render().glowAdditiveBlend() && GLOW_SOFT_MERGED_NOTICE.compareAndSet(false, true)) {
            org.slf4j.LoggerFactory.getLogger("sparkle_morpher")
                    .info("[SM-GLOW] GlowAdditiveBlend 已并入共享发光材质：柔边保留，发光骨不再单独成批"
                            + "（旧行为会把瞳孔薄片盖掉；该配置现已无视觉效果）");
        }
        return RenderTypes.entityTranslucentEmissive(textureLocation);
    }

    private static void renderSubmittedGeometry(SubmitNodeCollector collector, VertexConsumer buffer, PoseStack.Pose pose,
                                                ModelScenePose model, float[] matrixData, float[] absPivotData,
                                                int textureIndex, int packedLight, int packedOverlay,
                                                float red, float green, float blue, float alpha,
                                                Identifier textureLocation, boolean previewMode, boolean extraPlayerMode,
                                                boolean worldRenderMode, boolean allowDirectGpuRenderer,
                                                ModelRendererBridge.BoneRenderPass boneRenderPass) {
        SubmitNodeCollector previousSubmitContext = SubmitRenderContext.get();
        SubmitRenderContext.set(collector);
        boolean previousPreviewMode = ModelPreviewRenderer.isPreview();
        boolean previousExtraPlayerMode = ModelPreviewRenderer.isExtraPlayer();
        boolean previousWorldRenderMode = ModelPreviewRenderer.isWorldRender();
        ModelPreviewRenderer.setPreviewMode(previewMode);
        ModelPreviewRenderer.setExtraPlayerMode(extraPlayerMode);
        ModelPreviewRenderer.setWorldRenderMode(worldRenderMode);
        try {
            ModelRendererBridge.renderMeshPass(buffer, pose, model.getGeoModel(), matrixData,
                    absPivotData, textureIndex, 0, packedLight, packedOverlay, red, green, blue,
                    alpha, textureLocation, allowDirectGpuRenderer, boneRenderPass);
        } finally {
            ModelPreviewRenderer.setWorldRenderMode(previousWorldRenderMode);
            ModelPreviewRenderer.setExtraPlayerMode(previousExtraPlayerMode);
            ModelPreviewRenderer.setPreviewMode(previousPreviewMode);
            SubmitRenderContext.set(previousSubmitContext);
        }
    }

    default void renderEarly(T animatable, PoseStack poseStack, float partialTick,
                             @Nullable MultiBufferSource bufferSource, @Nullable VertexConsumer buffer, int packedLight,
                             int packedOverlayIn, float red, float green, float blue, float alpha) {
        if (getCurrentModelRenderCycle() == RenderCycle.INITIAL) {
            float width = animatable.getHeightScale();
            float height = animatable.getWidthScale();
            poseStack.scale(width, height, width);
        }
    }

    default void renderLate(T animatable, PoseStack poseStack, float partialTick, MultiBufferSource bufferSource,
                            @Nullable VertexConsumer buffer, int packedLight, int packedOverlayIn,
                            float red, float green, float blue, float alpha) {
    }

    @Nullable
    default RenderType getRenderType(Identifier texture, boolean visible, boolean glowing, boolean translucent) {
        if (visible) {
            if (translucent) {
                return RenderTypes.entityTranslucent(texture);
            }
            return RenderTypes.entityCutout(texture);
        }
        if (glowing) {
            return RenderTypes.outline(texture);
        }
        return null;
    }

    default int getRenderColor(T animatable, float partialTick, PoseStack poseStack,
                               @Nullable MultiBufferSource bufferSource, @Nullable VertexConsumer buffer, int packedLight) {
        return 0xFFFFFFFF;
    }

    @NotNull
    default RenderCycle getCurrentModelRenderCycle() {
        return RenderCycle.INITIAL;
    }

    default void setCurrentModelRenderCycle(RenderCycle cycle) {
    }

    final class ModelRenderDebug {
        private int debugLogCount;
        private long lastDebugLogMillis;

        void logSubmit(String path, HostAnimatable<?> animatable, ModelScenePose model, RenderType renderType,
                       Identifier textureLocation, int textureIndex, int packedLight, boolean previewMode,
                       boolean extraPlayerMode, boolean worldRenderMode, SubmitNodeCollector collector) {
            if (!ConfigPolicies.diagnostics().animationDebugLog()) {
                return;
            }
            long now = System.currentTimeMillis();
            if (now - lastDebugLogMillis >= 5000L) {
                debugLogCount = 0;
                lastDebugLogMillis = now;
            }
            if (debugLogCount >= 40) {
                return;
            }
            debugLogCount++;
            YesSteveModel.LOGGER.info(
                    "[SM-MODEL] geometry-submit path={} texture={} textureIndex={} renderType={} light={} bones={} preview={} extraPlayer={} world={} collector={}",
                    path,
                    textureLocation,
                    textureIndex,
                    renderType,
                    packedLight,
                    model == null || model.getGeoModel() == null || model.getGeoModel().bakedBones == null ? -1 : model.getGeoModel().bakedBones.size(),
                    previewMode,
                    extraPlayerMode,
                    worldRenderMode,
                    collector == null ? "null" : collector.getClass().getName()
            );
        }
    }
}
