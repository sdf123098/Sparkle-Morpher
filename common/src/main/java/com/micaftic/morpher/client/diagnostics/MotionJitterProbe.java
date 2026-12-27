package com.micaftic.morpher.client.diagnostics;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.capability.PlayerCapability;
import com.micaftic.morpher.client.animation.ControllerActionResolver;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.render.ModelBoneView;
import com.micaftic.morpher.client.render.ModelScenePose;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Opt-in per-render-frame motion trace for the local player model.
 *
 * <p>Enable with {@code -Dsparkle_morpher.motionTrace=true} or the {@code SPM_MOTION_TRACE=true}
 * environment variable. The trace only reads the already-evaluated pose, never mutates it, and when
 * disabled every call returns after a single boolean check.</p>
 *
 * <p>Output, once per rendered frame (de-duplicated by {@code AnimationFrameProfiler} frame id):</p>
 *
 * <pre>
 * [SM-FRAME] f=.. t=.. pt=.. dt=.. st=.. spd=.. worst=.. rjerk=.. pjerk=..
 * [SM-BONE]  f=.. leftLowerLeg=rx,ry,rz / rightLowerLeg=.. / rightArm=.. / head=..
 * [SM-MOTION-SUM] every 40 frames: jerkMean/jerkPeak/worst/reversalRatio
 * </pre>
 *
 * <p>{@code t} is the animation clock in ticks, {@code dt} its per-frame delta in ticks, so a caller
 * can tell a genuine pose snap from the sampling artefact of an irregular frame time. {@code rjerk}
 * and {@code pjerk} are raw second differences (radians and model units, 16 units = 1 block);
 * {@code SM-BONE} dumps rounded values so a per-tick plateau is directly visible.</p>
 */
public final class MotionJitterProbe {

    private static final boolean ENABLED = Boolean.getBoolean("sparkle_morpher.motionTrace")
            || "true".equalsIgnoreCase(System.getenv("SPM_MOTION_TRACE"));
    private static final int SUMMARY_EVERY = 40;
    /** Bones dumped every frame; names come from the YSM/bbmodel conventions. */
    private static final String[] DUMP_BONE_NAMES = {
            "Root", "LeftLowerLeg", "RightLowerLeg", "RightArm", "LeftArm", "Head", "MaWei_Left"
    };
    private static final float JERK_SPIKE = 0.05f;

    private static final Map<HostAnimatable<?>, Sample> SAMPLES = new IdentityHashMap<>();

    private MotionJitterProbe() {
    }

    public static boolean enabled() {
        return ENABLED;
    }

    /** Called once per rendered frame, after the model pose has been evaluated. */
    public static void sample(HostAnimatable<?> owner, @Nullable ModelScenePose pose, @Nullable HostActionEvent<?> event) {
        if (!ENABLED || owner == null || pose == null || event == null) {
            return;
        }
        if (!(owner instanceof PlayerCapability capability) || !capability.isLocalPlayerModel()) {
            return;
        }
        List<ModelBoneView> bones = pose.getOrderedBones();
        if (bones.isEmpty()) {
            return;
        }
        int boneCount = bones.size();
        Sample state = SAMPLES.get(owner);
        if (state == null || state.boneCount != boneCount) {
            state = new Sample(boneCount, resolveDumpIndices(bones));
            SAMPLES.put(owner, state);
        }
        // setCustomAnimations runs once per render pass (world, extra layers, HUD publish, dolls...),
        // several times per rendered frame. A second difference only means something between frames,
        // so sample at most once per AnimationFrameProfiler frame id.
        int renderFrameId = com.micaftic.morpher.client.animation.debug.AnimationFrameProfiler.getRenderFrameId();
        if (state.lastFrameId == renderFrameId) {
            return;
        }
        state.lastFrameId = renderFrameId;

        float animationTime = owner.seekTime;
        float dtTicks = state.frames == 0 ? 0.0f : animationTime - state.lastTime;
        state.lastTime = animationTime;

        float worstRotJerk = -1.0f;
        float worstPosJerk = -1.0f;
        float worstCombined = -1.0f;
        int worstBone = -1;
        int reversals = 0;

        for (int i = 0; i < boneCount; i++) {
            ModelBoneView bone = bones.get(i);
            int base = i * Sample.STRIDE;
            float rx = bone.getRotationX();
            float ry = bone.getRotationY();
            float rz = bone.getRotationZ();
            float px = bone.getPositionX();
            float py = bone.getPositionY();
            float pz = bone.getPositionZ();

            if (state.frames >= 2) {
                float rotJerk = norm3(rx - 2.0f * state.prev[base] + state.prevPrev[base],
                        ry - 2.0f * state.prev[base + 1] + state.prevPrev[base + 1],
                        rz - 2.0f * state.prev[base + 2] + state.prevPrev[base + 2]);
                float posJerk = norm3(px - 2.0f * state.prev[base + 3] + state.prevPrev[base + 3],
                        py - 2.0f * state.prev[base + 4] + state.prevPrev[base + 4],
                        pz - 2.0f * state.prev[base + 5] + state.prevPrev[base + 5]);
                if (rotJerk > worstRotJerk) {
                    worstRotJerk = rotJerk;
                }
                if (posJerk > worstPosJerk) {
                    worstPosJerk = posJerk;
                }
                float combined = Math.max(rotJerk * ROTATION_TO_UNITS, posJerk);
                if (combined > worstCombined) {
                    worstCombined = combined;
                    worstBone = i;
                }
                float drx = rx - state.prev[base];
                float dry = ry - state.prev[base + 1];
                float drz = rz - state.prev[base + 2];
                float dpx = px - state.prev[base + 3];
                float dpy = py - state.prev[base + 4];
                float dpz = pz - state.prev[base + 5];
                float prx = state.prev[base] - state.prevPrev[base];
                float pry = state.prev[base + 1] - state.prevPrev[base + 1];
                float prz = state.prev[base + 2] - state.prevPrev[base + 2];
                float ppx = state.prev[base + 3] - state.prevPrev[base + 3];
                float ppy = state.prev[base + 4] - state.prevPrev[base + 4];
                float ppz = state.prev[base + 5] - state.prevPrev[base + 5];
                if (drx * prx + dry * pry + drz * prz + dpx * ppx + dpy * ppy + dpz * ppz < 0.0f) {
                    reversals++;
                }
            }

            state.prevPrev[base] = state.prev[base];
            state.prevPrev[base + 1] = state.prev[base + 1];
            state.prevPrev[base + 2] = state.prev[base + 2];
            state.prevPrev[base + 3] = state.prev[base + 3];
            state.prevPrev[base + 4] = state.prev[base + 4];
            state.prevPrev[base + 5] = state.prev[base + 5];
            state.prev[base] = rx;
            state.prev[base + 1] = ry;
            state.prev[base + 2] = rz;
            state.prev[base + 3] = px;
            state.prev[base + 4] = py;
            state.prev[base + 5] = pz;
        }
        state.frames++;

        float groundSpeed = 0.0f;
        String actionState;
        try {
            actionState = ControllerActionResolver.resolve(event);
        } catch (RuntimeException ignored) {
            actionState = "?";
        }
        try {
            groundSpeed = owner.getPositionTracker().getGroundSpeed(owner.getEntity(), event);
        } catch (RuntimeException ignored) {
            // The probe must never disturb rendering; a missing tracker only loses one column.
        }

        if (state.frames >= 3) {
            String worstName = worstBone >= 0 ? bones.get(worstBone).getName() : "";
            var entity = owner.getEntity();
            float verticalSpeed = 0.0f;
            try {
                verticalSpeed = owner.getPositionTracker().getVerticalSpeed(entity);
            } catch (RuntimeException ignored) {
            }
            int onGround = entity != null && entity.onGround() ? 1 : 0;
            int sprinting = entity != null && entity.isSprinting() ? 1 : 0;
            float netHeadYaw = event.getModelData() != null ? event.getModelData().netHeadYaw : 0.0f;
            float bodyRot = event.getModelData() != null ? event.getModelData().lerpBodyRot : 0.0f;
            YesSteveModel.LOGGER.info(
                    "[SM-FRAME] f={} t={} pt={} dt={} st={} spd={} vy={} gnd={} spr={} hy={} by={} clip={} req={} inV={} inH={} worst={} rjerk={} pjerk={}",
                    state.frames, fmt(animationTime), fmt(event.getPartialTick()), fmt(dtTicks),
                    actionState, fmt(groundSpeed), fmt(verticalSpeed), onGround, sprinting,
                    fmt(netHeadYaw), fmt(bodyRot), clipName(owner, false), clipName(owner, true),
                    fmt(localInput(owner, event, true)), fmt(localInput(owner, event, false)),
                    worstName, fmt(worstRotJerk), fmt(worstPosJerk));
            StringBuilder dump = new StringBuilder(96);
            for (int dumpIndex : state.dumpBones) {
                if (dumpIndex < 0 || dumpIndex >= boneCount) {
                    continue;
                }
                ModelBoneView bone = bones.get(dumpIndex);
                if (dump.length() > 0) {
                    dump.append(" / ");
                }
                dump.append(bone.getName()).append('=')
                        .append(fmt(bone.getRotationX())).append(',')
                        .append(fmt(bone.getRotationY())).append(',')
                        .append(fmt(bone.getRotationZ()));
            }
            YesSteveModel.LOGGER.info("[SM-BONE] f={} {}", state.frames, dump);
            if (Math.max(worstRotJerk * ROTATION_TO_UNITS, worstPosJerk) > JERK_SPIKE) {
                YesSteveModel.LOGGER.info("[SM-MOTION] f={} st={} spd={} dt={} bone={} rjerk={} pjerk={}",
                        state.frames, actionState, fmt(groundSpeed), fmt(dtTicks), worstName,
                        fmt(worstRotJerk * ROTATION_TO_UNITS), fmt(worstPosJerk));
            }
        }

        state.reversalSum += reversals;
        state.reversalPeak = Math.max(state.reversalPeak, reversals);
        state.jerkSum += Math.max(0.0f, Math.max(worstRotJerk * ROTATION_TO_UNITS, worstPosJerk));
        state.jerkPeak = Math.max(state.jerkPeak, Math.max(worstRotJerk * ROTATION_TO_UNITS, worstPosJerk));
        if (state.frames % SUMMARY_EVERY == 0) {
            YesSteveModel.LOGGER.info(
                    "[SM-MOTION-SUM] f={} spd={} st={} jerkMean={} jerkPeak={} reversalRatio={} reversalPeak={} dt={}",
                    state.frames, fmt(groundSpeed), actionState,
                    fmt(state.jerkSum / SUMMARY_EVERY), fmt(state.jerkPeak),
                    fmt(state.reversalSum / (double) (SUMMARY_EVERY * Math.max(1, boneCount))),
                    state.reversalPeak, fmt(dtTicks));
            state.reversalSum = 0L;
            state.reversalPeak = 0;
            state.jerkSum = 0.0f;
            state.jerkPeak = 0.0f;
        }
    }

    /** Drops retained per-model samples (model reload, world switch). */
    public static void clear() {
        SAMPLES.clear();
    }

    /** A limb of ~4 model units: one radian of error displaces the tip by about that much. */
    private static final float ROTATION_TO_UNITS = 4.0f;

    private static int[] resolveDumpIndices(List<ModelBoneView> bones) {
        List<Integer> indices = new ArrayList<>(DUMP_BONE_NAMES.length);
        for (String name : DUMP_BONE_NAMES) {
            for (int i = 0; i < bones.size(); i++) {
                if (name.equalsIgnoreCase(bones.get(i).getName())) {
                    indices.add(i);
                    break;
                }
            }
        }
        if (indices.isEmpty()) {
            // Unknown naming scheme: dump the four bones with the largest reach instead of nothing.
            for (int i = 0; i < Math.min(4, bones.size()); i++) {
                indices.add(i);
            }
        }
        int[] result = new int[indices.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = indices.get(i);
        }
        return result;
    }

    private static String fmt(float value) {
        return String.format("%.4f", value);
    }

    /** Active (false) or requested (true) clip of the {@code player.main} (or {@code main}) controller slot. */
    private static String clipName(HostAnimatable<?> owner, boolean requested) {
        try {
            var slot = owner.getControllerSlot("player.main");
            if (slot == null) {
                slot = owner.getControllerSlot("main");
            }
            if (slot == null) {
                return "-";
            }
            String name = requested ? slot.getRequestedAnimation() : slot.getActiveClipName();
            return name == null || name.isEmpty() ? "-" : name;
        } catch (RuntimeException ignored) {
            return "?";
        }
    }

    /**
     * Mirrors {@code HostMolangBindings.ysm.input_vertical} (true) / {@code ysm.input_horizontal}
     * (false): the horizontal movement direction projected on the interpolated view yaw. Every
     * state-machine model keys its directional walk clips off these two scalars.
     */
    private static float localInput(HostAnimatable<?> owner, HostActionEvent<?> event, boolean vertical) {
        try {
            var entity = owner.getEntity();
            var delta = owner.getPositionTracker().getResolvedPositionDelta(entity);
            if (Math.sqrt(delta.x * delta.x + delta.z * delta.z) < 1.0E-4) {
                return 0.0f;
            }
            float frameTime = event.getPartialTick();
            float angle = net.minecraft.util.Mth.wrapDegrees((float) Math.toDegrees(
                    net.minecraft.util.Mth.atan2(delta.z, delta.x))
                    - (90.0f - net.minecraft.util.Mth.wrapDegrees(-entity.getViewYRot(frameTime))));
            float radians = (float) Math.toRadians(angle);
            return vertical ? net.minecraft.util.Mth.cos(radians) : net.minecraft.util.Mth.sin(radians);
        } catch (RuntimeException ignored) {
            return 0.0f;
        }
    }

    private static String fmt(double value) {
        return String.format("%.4f", value);
    }

    private static float norm3(float x, float y, float z) {
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    private static final class Sample {
        private static final int STRIDE = 6;

        private final float[] prev;
        private final float[] prevPrev;
        private final int boneCount;
        private final int[] dumpBones;
        private int frames;
        private int lastFrameId = Integer.MIN_VALUE;
        private float lastTime;
        private long reversalSum;
        private int reversalPeak;
        private float jerkSum;
        private float jerkPeak;

        private Sample(int boneCount, int[] dumpBones) {
            this.boneCount = boneCount;
            this.dumpBones = dumpBones;
            int size = Math.max(STRIDE, boneCount * STRIDE);
            this.prev = new float[size];
            this.prevPrev = new float[size];
        }
    }
}
