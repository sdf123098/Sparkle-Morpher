package com.micaftic.morpher.client.renderer.hud;

import com.micaftic.morpher.util.MathClamp;
import com.micaftic.morpher.client.animation.debug.AnimationFrameProfiler;
import com.micaftic.morpher.client.entity.SpmEntity;
import com.micaftic.morpher.client.entity.LivingAnimatable;
import com.micaftic.morpher.client.render.RenderContext;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.util.CameraUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

import java.util.Objects;

/**
 * 本帧世界渲染完成后的本地玩家骨骼姿态快照，供 HUD 复用，避免第二次动画求值。
 *
 * <p>快照只在本帧、同一实体/模型/seekTime 下有效；任何一项不匹配都回退到 HUD 自评估。
 * 复制使用静态数组，容量只在模型骨骼数变化时增长。</p>
 */
public final class HudPoseCache {

    private static final float PARTIAL_TICK_EPSILON = 1.0e-3f;
    private static final float SEEK_TIME_EPSILON = 1.0e-3f;
    private static final float HEAD_ANGLE_REUSE_EPSILON_DEG = 1.5f;

    private static volatile boolean valid;
    /** Set while the local player is rendered in first person, where the world pose cannot serve the HUD. */
    private static volatile boolean firstPersonFrame;
    private static Entity owner;
    private static ModelScenePose model;
    private static String modelId;
    private static int tickCount;
    private static int renderFrameId = -1;
    private static float partialTick;
    private static float seekTime;
    private static float headBaseX;
    private static float headBaseY;
    private static float worldHeadPitch;
    private static float worldNetHeadYaw;
    private static float[] matrixData = new float[0];
    private static float[] absPivotData = new float[0];
    private static int matrixLength;
    private static int absPivotLength;

    private HudPoseCache() {
    }

    public static void publish(HostAnimatable<?> animatable, float worldPartialTick) {
        Entity entity = animatable.getEntity();
        if (entity == null
                || entity != Minecraft.getInstance().player
                || RenderContext.isGuiPreview()
                || RenderContext.isModelPreview()
                || !(animatable instanceof LivingAnimatable<?> living)
                || isHudDisabled()) {
            return;
        }
        // First-person body mods render a world pose with camera-only visibility
        // expressions (hidden/scaled head bones). The packed arrays include those
        // results; clearing allHeadBone alone cannot turn it into a full HUD pose.
        // Mark the frame so the gate evaluates the HUD pose every frame instead of
        // alternating a full evaluation with a held sample (that alternation is what
        // flickers the doll's head between hidden and visible).
        if (CameraUtil.isFirstPerson(animatable)) {
            invalidate();
            firstPersonFrame = true;
            return;
        }
        firstPersonFrame = false;
        ModelScenePose currentModel = animatable.getCurrentModel();
        if (currentModel == null
                || animatable.getLastAnimationEvaluationFrameId() != AnimationFrameProfiler.getRenderFrameId()
                || animatable.getLastAnimationEvaluationModel() != currentModel
                || Float.compare(animatable.getLastAnimationEvaluationSeekTime(), animatable.getSeekTime()) != 0) {
            return;
        }
        float[] sourceMatrix = currentModel.getMatrixData();
        float[] sourcePivot = currentModel.getAbsPivotData();
        if (sourceMatrix.length == 0) {
            return;
        }
        if (matrixData.length != sourceMatrix.length) {
            matrixData = new float[sourceMatrix.length];
        }
        if (absPivotData.length != sourcePivot.length) {
            absPivotData = new float[sourcePivot.length];
        }
        System.arraycopy(sourceMatrix, 0, matrixData, 0, sourceMatrix.length);
        System.arraycopy(sourcePivot, 0, absPivotData, 0, sourcePivot.length);
        matrixLength = sourceMatrix.length;
        absPivotLength = sourcePivot.length;
        owner = entity;
        model = currentModel;
        modelId = modelIdOf(animatable);
        tickCount = entity.tickCount;
        renderFrameId = AnimationFrameProfiler.getRenderFrameId();
        partialTick = sanitizePartialTick(worldPartialTick);
        seekTime = animatable.getSeekTime();
        headBaseX = living.getHeadBaseRotationX();
        headBaseY = living.getHeadBaseRotationY();
        float pTick = sanitizePartialTick(worldPartialTick);
        worldHeadPitch = Mth.lerp(pTick, entity.xRotO, entity.getXRot());
        if (entity instanceof net.minecraft.world.entity.LivingEntity le) {
            float bodyRot = Mth.rotLerp(pTick, le.yBodyRotO, le.yBodyRot);
            float headRot = Mth.rotLerp(pTick, le.yHeadRotO, le.yHeadRot);
            worldNetHeadYaw = Mth.wrapDegrees(headRot - bodyRot);
        } else {
            worldNetHeadYaw = 0.0f;
        }
        valid = true;
    }

    public static boolean canReuse(HostAnimatable<?> animatable, float hudPartialTick) {
        if (!valid) {
            return false;
        }
        int frameDiff = AnimationFrameProfiler.getRenderFrameId() - renderFrameId;
        if (frameDiff < 0 || frameDiff > 1) {
            return false;
        }
        Entity entity = animatable.getEntity();
        ModelScenePose currentModel = animatable.getCurrentModel();
        return entity != null
                && entity == owner
                && currentModel != null
                && currentModel == model
                && Objects.equals(modelIdOf(animatable), modelId)
                && Math.abs(entity.tickCount - tickCount) <= 1
                && currentModel.getMatrixData().length == matrixLength
                && currentModel.getAbsPivotData().length == absPivotLength;
    }

    public static boolean applyTo(HostAnimatable<?> animatable) {
        ModelScenePose currentModel = animatable.getCurrentModel();
        int frameDiff = AnimationFrameProfiler.getRenderFrameId() - renderFrameId;
        if (!valid || currentModel == null || frameDiff < 0 || frameDiff > 1
                || animatable.getEntity() != owner || currentModel != model
                || !Objects.equals(modelIdOf(animatable), modelId)
                || currentModel.getMatrixData().length != matrixLength
                || currentModel.getAbsPivotData().length != absPivotLength) {
            return false;
        }
        System.arraycopy(matrixData, 0, currentModel.getMatrixData(), 0, matrixLength);
        System.arraycopy(absPivotData, 0, currentModel.getAbsPivotData(), 0, absPivotLength);
        return true;
    }

    public static boolean headAnglesMatch(float hudHeadPitch, float hudNetHeadYaw) {
        return Math.abs(hudHeadPitch - worldHeadPitch) <= HEAD_ANGLE_REUSE_EPSILON_DEG
                && Math.abs(Mth.wrapDegrees(hudNetHeadYaw - worldNetHeadYaw)) <= HEAD_ANGLE_REUSE_EPSILON_DEG;
    }

    public static float headBaseX() {
        return headBaseX;
    }

    public static float headBaseY() {
        return headBaseY;
    }

    /** Whether the world render of the local player in this frame was a first-person pass. */
    public static boolean isFirstPersonFrame() {
        return firstPersonFrame;
    }

    public static void invalidate() {
        valid = false;
        renderFrameId = -1;
        owner = null;
        model = null;
        modelId = null;
        firstPersonFrame = false;
    }

    private static float sanitizePartialTick(float value) {
        if (!Float.isFinite(value)) {
            return 0.0f;
        }
        return MathClamp.clamp(value, 0.0f, 1.0f);
    }

    private static String modelIdOf(HostAnimatable<?> animatable) {
        return animatable instanceof SpmEntity<?> geo ? geo.getModelId() : null;
    }

    private static boolean isHudDisabled() {
        try {
            return com.micaftic.morpher.config.ExtraPlayerRenderConfig.DISABLE_PLAYER_RENDER != null
                    && com.micaftic.morpher.config.ExtraPlayerRenderConfig.DISABLE_PLAYER_RENDER.get();
        } catch (Throwable ignored) {
            return false;
        }
    }
}
