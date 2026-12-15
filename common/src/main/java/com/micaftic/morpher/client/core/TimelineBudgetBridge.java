package com.micaftic.morpher.client.core;

import com.micaftic.morpher.YesSteveModel;

import java.lang.reflect.Method;

/**
 * Forwards the host's timeline-script cost ceiling to {@code spm-core}'s {@code TimelineBudget}.
 *
 * <p>Why reflection: the ceiling lives inside the runtime that actually dispatches a clip's timeline
 * (spm-core's {@code PoseClipTimeline}), and it arrived in spm-core 1.3.18. This mod compiles and
 * ships against a <b>pinned immutable</b> Core artifact, so a direct call would only compile once that
 * artifact is published and re-pinned; a reflective call keeps this repository building against the
 * pin it has <i>and</i> activates the policy the moment a Core with the class is on the runtime
 * classpath. When the pin moves, this class keeps working and can be replaced by a direct call.</p>
 *
 * <p>{@link #available()} reports which case the running build is in, and the host logs it once, so a
 * ticket about "the heavy pack is still slow" can be answered without guesswork.</p>
 */
public final class TimelineBudgetBridge {

    /**
     * Ceiling used while Core reports no ceiling of its own. Mirrors
     * {@code dev.spm.core.scene.TimelineBudget.DEFAULT_INSTRUCTIONS_PER_STEP}.
     */
    public static final int DEFAULT_INSTRUCTIONS_PER_STEP = 4_000;

    private static final Method SETTER;
    private static final boolean AVAILABLE;
    private static boolean announced;
    private static int applied = Integer.MIN_VALUE;

    static {
        Method setter = null;
        try {
            Class<?> type = Class.forName("dev.spm.core.scene.TimelineBudget");
            setter = type.getMethod("instructionsPerStep", int.class);
        } catch (ReflectiveOperationException | LinkageError absent) {
            setter = null;
        }
        SETTER = setter;
        AVAILABLE = setter != null;
    }

    private TimelineBudgetBridge() {
    }

    /** {@code true} when the Core on the classpath can enforce a timeline ceiling. */
    public static boolean available() {
        return AVAILABLE;
    }

    /**
     * Applies the ceiling, skipping the call when the value did not change.
     *
     * @param instructionsPerStep instructions one clip may run per 60 Hz step; {@code <= 0} disables
     * @return {@code true} when the running Core accepted the policy
     */
    public static boolean apply(int instructionsPerStep) {
        if (!AVAILABLE) {
            if (!announced) {
                announced = true;
                YesSteveModel.LOGGER.info("[SM-ANIM] spm-core has no timeline ceiling (older than 1.3.18); "
                        + "heavy per-step script clips run at full rate");
            }
            return false;
        }
        if (instructionsPerStep == applied) {
            return true;
        }
        try {
            SETTER.invoke(null, instructionsPerStep);
            applied = instructionsPerStep;
            if (!announced) {
                announced = true;
                YesSteveModel.LOGGER.info("[SM-ANIM] timeline ceiling = {} instructions/step", instructionsPerStep);
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError failure) {
            YesSteveModel.LOGGER.warn("[SM-ANIM] could not apply the timeline ceiling", failure);
            return false;
        }
    }
}
