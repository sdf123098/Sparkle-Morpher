package com.micaftic.morpher.client.renderer.hud;

import com.micaftic.morpher.client.gui.HudLayoutScreen;
import com.micaftic.morpher.client.entity.LivingAnimatable;
import com.micaftic.morpher.client.render.RenderContext;
import com.micaftic.morpher.config.ExtraPlayerRenderConfig;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.util.InputUtil;
import net.minecraft.client.Minecraft;

/**
 * HUD 动画决策：优先复用世界帧姿态；世界不可见时按配置帧率自评估，其余帧恢复上一采样姿态。
 */
public final class HudAnimationGate {

    public enum Decision {
        FULL_EVAL,
        REUSE_WORLD_POSE,
        HOLD_SAMPLED_POSE
    }

    private static final boolean REUSE_WORLD_POSE_ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("sparklemorpher.hud.reuseWorldPose", "true"));
    private static final int DEFAULT_SAMPLE_FPS = 60;

    private static final HudSampledPose SAMPLED_POSE = new HudSampledPose();
    private static int sampledFps = -1;
    private static long nextSampleNanos;
    /** Entity tick the held sample was captured in; a sample never survives into the next tick. */
    private static int sampledTickCount = -1;

    private HudAnimationGate() {
    }

    /**
     * A due HUD sample owns its evaluation even if world rendering consumed this tick.
     *
     * <p>Every pass whose only consumer is the doll itself must honour a {@link Decision#FULL_EVAL}
     * decision, not just {@code RenderPass.OLD_HUD}. {@link #decide} already returns {@code FULL_EVAL}
     * for GUI-preview passes and for every first-person frame; when such a frame then skipped the
     * evaluation it kept the previous pose verbatim — and in first person that pose is the in-world
     * body's, whose head bones carry the camera-occlusion hide flag. The doll then renders without a
     * head (reported on macOS with the experimental GPU renderer, where the doll's pass is not always
     * tagged {@code OLD_HUD}).</p>
     */
    public static boolean shouldEvaluate(Decision decision, boolean scheduled) {
        return scheduled || (decision == Decision.FULL_EVAL && isHudRenderPass());
    }

    /** Any pass whose only model consumer is the HUD doll itself (classic HUD or the GUI-preview pass). */
    private static boolean isHudRenderPass() {
        return RenderContext.isOldHud() || RenderContext.isGuiPreview();
    }

    public static Decision decide(HostAnimatable<?> animatable, HostActionEvent<?> event) {
        net.minecraft.world.entity.Entity owner = animatable.getEntity();
        if (!RenderContext.isOldHud() || owner == null || owner != Minecraft.getInstance().player) {
            return Decision.FULL_EVAL;
        }
        // 布局编辑器直接预览编辑中的布局，必须每帧求值，不能套用 HUD 采样节流。
        if (InputUtil.getCurrentScreen() instanceof HudLayoutScreen) {
            return Decision.FULL_EVAL;
        }
        ModelScenePose currentModel = animatable.getCurrentModel();
        float partialTick = event.getPartialTick();
        // First-person frames carry camera-only visibility expressions, so the world pose is unusable and
        // the HUD must evaluate itself. Sampling a first-person pose and holding it alternates hidden and
        // visible head flags every frame (the doll's head flickers), so evaluate fully instead.
        // The camera decides this, not the world publish: in plain first person the body is never
        // rendered, so the first-person marker is never set and the HUD would keep a stale sample.
        boolean firstPersonCamera = isFirstPersonCamera();
        if (firstPersonCamera || HudPoseCache.isFirstPersonFrame()) {
            return Decision.FULL_EVAL;
        }
        // In third-person the world render already drives the shared HostAnimationProcessor every frame.
        // Reusing that world pose (and re-applying HUD head tracking on top) keeps ClassicHudHeadMode
        // (e.g. STRAIGHT) working without letting the HUD pass step the shared animation processor
        // with zeroed head_yaw / oldHud=true inputs and poison the world player's pose (e.g. run.Root
        // roll snapping between 0 and 0.4*ysm.head_yaw while turning).
        if (REUSE_WORLD_POSE_ENABLED && HudPoseCache.canReuse(animatable, partialTick)) {
            return Decision.REUSE_WORLD_POSE;
        }
        int fps = sampleFps();
        long now = System.nanoTime();
        if (fps <= 0) {
            return Decision.FULL_EVAL;
        }
        if (fps != sampledFps) {
            sampledFps = fps;
            nextSampleNanos = now + sampleInterval(fps);
            return Decision.FULL_EVAL;
        }
        if (currentModel == null || !SAMPLED_POSE.matches(animatable, currentModel,
                currentModel.getMatrixData().length, currentModel.getAbsPivotData().length)) {
            nextSampleNanos = now + sampleInterval(fps);
            return Decision.FULL_EVAL;
        }
        // A held pose describes the tick it was captured in. Holding it across the tick boundary makes
        // every state change (walk, use, sneak, emote) show up one tick late, and with a low sample rate
        // it reads as a frozen doll.
        if (sampledTickCount != owner.tickCount) {
            nextSampleNanos = now + sampleInterval(fps);
            return Decision.FULL_EVAL;
        }
        if (now >= nextSampleNanos) {
            nextSampleNanos = Math.max(now + sampleInterval(fps), nextSampleNanos + sampleInterval(fps));
            return Decision.FULL_EVAL;
        }
        return Decision.HOLD_SAMPLED_POSE;
    }

    private static boolean isFirstPersonCamera() {
        try {
            return Minecraft.getInstance().options.getCameraType().isFirstPerson();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void captureSample(HostAnimatable<?> animatable) {
        if (isHudSampleOwner(animatable) && animatable instanceof LivingAnimatable<?> living) {
            captureSample(animatable, living.getHeadBaseRotationX(), living.getHeadBaseRotationY());
        }
    }

    public static void captureSample(HostAnimatable<?> animatable, float headBaseX, float headBaseY) {
        ModelScenePose model = animatable.getCurrentModel();
        if (isHudSampleOwner(animatable) && model != null) {
            SAMPLED_POSE.capture(animatable, model, model.getMatrixData(), model.getAbsPivotData(),
                    headBaseX, headBaseY);
            sampledTickCount = animatable.getEntity().tickCount;
        }
    }

    public static boolean restoreSample(HostAnimatable<?> animatable) {
        ModelScenePose model = animatable.getCurrentModel();
        return isHudSampleOwner(animatable) && model != null
                && SAMPLED_POSE.restore(animatable, model, model.getMatrixData(), model.getAbsPivotData());
    }

    public static float sampleHeadBaseX() { return SAMPLED_POSE.headBaseX(); }
    public static float sampleHeadBaseY() { return SAMPLED_POSE.headBaseY(); }

    public static void invalidate(HostAnimatable<?> animatable) {
        if (SAMPLED_POSE.owns(animatable)) {
            SAMPLED_POSE.invalidate();
            sampledTickCount = -1;
            nextSampleNanos = 0;
        }
    }

    private static boolean isHudSampleOwner(HostAnimatable<?> animatable) {
        return RenderContext.isOldHud() && animatable.getEntity() == Minecraft.getInstance().player;
    }

    private static long sampleInterval(int fps) {
        return 1_000_000_000L / fps;
    }

    private static int sampleFps() {
        try {
            return ExtraPlayerRenderConfig.CLASSIC_HUD_ANIMATION_SAMPLE_FPS != null
                    ? ExtraPlayerRenderConfig.CLASSIC_HUD_ANIMATION_SAMPLE_FPS.get()
                    : DEFAULT_SAMPLE_FPS;
        } catch (Throwable ignored) {
            return DEFAULT_SAMPLE_FPS;
        }
    }
}
