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

    /**
     * Default measured-cost ceiling for statically proven pure-physics looping timelines when the
     * host leaves the legacy instruction-count ceiling disabled ({@code AnimationTimelineBudget = 0}).
     * {@code TimelinePurity} keeps mixed, keyframed, host-query and effect timelines at full 60 Hz.
     */
    public static final long DEFAULT_ADAPTIVE_STEPS_PER_STEP =
            Math.max(0L, Long.getLong("sm.anim.adaptiveTimelineSteps", 25_000L));

    private static final Method SETTER;
    private static final Method ADAPTIVE_SETTER;
    private static final boolean AVAILABLE;
    private static boolean announced;
    private static int applied = Integer.MIN_VALUE;
    private static long appliedAdaptive = Long.MIN_VALUE;

    static {
        Method setter = null;
        Method adaptiveSetter = null;
        try {
            Class<?> type = Class.forName("dev.spm.core.scene.TimelineBudget");
            setter = type.getMethod("instructionsPerStep", int.class);
            try {
                adaptiveSetter = type.getMethod("adaptiveStepsPerStep", long.class);
            } catch (ReflectiveOperationException | LinkageError ignored) {
                adaptiveSetter = null;
            }
        } catch (ReflectiveOperationException | LinkageError absent) {
            setter = null;
            adaptiveSetter = null;
        }
        SETTER = setter;
        ADAPTIVE_SETTER = adaptiveSetter;
        AVAILABLE = setter != null;
    }

    private TimelineBudgetBridge() {
    }

    /** {@code true} when the Core on the classpath can enforce a timeline ceiling. */
    public static boolean available() {
        return AVAILABLE;
    }

    /**
     * Applies the host timeline instruction ceiling, and enables measured pure-physics adaptive
     * throttling automatically when the manual instruction ceiling is disabled ({@code <= 0}).
     */
    public static boolean apply(int instructionsPerStep) {
        long adaptive = instructionsPerStep > 0 ? 0L : DEFAULT_ADAPTIVE_STEPS_PER_STEP;
        return apply(instructionsPerStep, adaptive);
    }

    /**
     * Applies the ceiling, skipping the call when neither value changed.
     *
     * @param instructionsPerStep instructions one clip may run per 60 Hz step; {@code <= 0} disables
     * @param adaptiveStepsPerStep measured interpreter budget for pure-physics clips; {@code <= 0} disables
     * @return {@code true} when the running Core accepted the policy
     */
    public static boolean apply(int instructionsPerStep, long adaptiveStepsPerStep) {
        if (!AVAILABLE) {
            if (!announced) {
                announced = true;
                YesSteveModel.LOGGER.info("[SM-ANIM] spm-core has no timeline ceiling (older than 1.3.18); "
                        + "heavy per-step script clips run at full rate");
            }
            return false;
        }
        long clampedAdaptive = Math.max(0L, adaptiveStepsPerStep);
        if (instructionsPerStep == applied && (ADAPTIVE_SETTER == null || clampedAdaptive == appliedAdaptive)) {
            return true;
        }
        try {
            SETTER.invoke(null, instructionsPerStep);
            applied = instructionsPerStep;
            if (ADAPTIVE_SETTER != null) {
                ADAPTIVE_SETTER.invoke(null, clampedAdaptive);
                appliedAdaptive = clampedAdaptive;
            }
            if (!announced) {
                announced = true;
                YesSteveModel.LOGGER.info(
                        "[SM-ANIM] timeline ceiling = {} instructions/step (adaptivePurePhysicsSteps={})",
                        instructionsPerStep, ADAPTIVE_SETTER != null ? clampedAdaptive : 0L);
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError failure) {
            YesSteveModel.LOGGER.warn("[SM-ANIM] could not apply the timeline ceiling", failure);
            return false;
        }
    }
}
