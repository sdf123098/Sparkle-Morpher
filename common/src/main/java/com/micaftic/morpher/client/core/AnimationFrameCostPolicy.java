package com.micaftic.morpher.client.core;

/**
 * Chooses how many 60 Hz animation steps one render frame may execute, from the cost the previous
 * frames actually measured — instead of from a constant.
 *
 * <p>Why this exists (measured, 2026-12-09, {@code 火花v1.0}, 645 bones, 18–20 slots):</p>
 * <ul>
 *   <li>one 60 Hz step of that pack charges ~186 000 {@code ScriptBudget} steps and costs
 *       <b>5.7 ms</b> of core time (a 3.9 ms/8-slot harness frame is the same work divided by the
 *       slot count);</li>
 *   <li>a 12 FPS client hands the core an 83 ms clock delta, so one render frame executes up to
 *       {@code maximumCatchUp}=12 steps — 11.4× the per-step cost, i.e. 60–95 ms;</li>
 *   <li>when those 12 steps exceed {@code FRAME_BUDGET_STEPS} (4 000 000), the core throws
 *       {@code MolangException(STEPS)}, the <b>whole pose is discarded</b> ({@code keeping last valid
 *       pose}) and the clock does not advance, so the next frame asks for another 12 steps and fails
 *       again. {@code [SM-PHASE]} prints that as {@code coreMs=70…203 stepsUsed=0} — the exact number
 *       in the bug report.</li>
 * </ul>
 *
 * <p>So the per-step cost is not the lever (in-game steps are 30 ns each, <i>faster</i> than the
 * harness' 50 ns); the number of steps per render frame is. This policy answers "how many steps fit
 * in this frame's animation share" from two measurements the processor already takes — the core
 * nanoseconds and the executed step count of the last frame — and clamps to that. A cheap model
 * measures a small cost and keeps the full catch-up; an expensive one is throttled to one or two
 * steps, exactly like upstream YSM's "skip the update, never replay it" rule.</p>
 *
 * <p>The policy is pure arithmetic and holds no clock: it must stay usable from a unit test with
 * synthetic numbers, and it must never return {@code 0} (a frame always gets at least one step, or
 * the animation stops advancing entirely).</p>
 */
public final class AnimationFrameCostPolicy {

    /** Steps the host may execute in one frame regardless of cost: spm-core's {@code maximumCatchUp}. */
    public static final int MAX_STEPS_PER_FRAME = 12;

    /** Share of the render interval the animation may spend, in percent. */
    public static final int FRAME_SHARE_PERCENT = 25;

    /** Never throttle below this much animation time per frame, so a slow client keeps moving. */
    public static final double MIN_TARGET_MS = 3.0;

    /** Never allow more than this much core time per frame, even on a stalled frame. */
    public static final double MAX_TARGET_MS = 12.0;

    /**
     * Hard ceiling for the projected cost of one frame ({@code ceiling × cost per step}). A ceiling
     * already at or below this is kept even when it is above {@link #MAX_TARGET_MS}, which is what
     * stops the ceiling from flapping between 1 and 2 steps on a pack that costs 5.7–6.2 ms/step.
     */
    public static final double HARD_CAP_MS = 15.0;

    /** Weight of a new measurement in the smoothed cost per step. */
    private static final double SMOOTHING = 0.4;

    /**
     * A frame that charged this share of {@code FRAME_BUDGET_STEPS} is treated as an emergency: the
     * next frame gets a single step, so the {@code MolangException(STEPS)} death spiral cannot form.
     */
    public static final int EMERGENCY_PERCENT = 80;

    private double smoothedMsPerStep;
    private int lastCeiling = MAX_STEPS_PER_FRAME;

    /**
     * Steps the next render frame may execute.
     *
     * @param frameIntervalNanos wall-clock interval of the frame that is about to run (from the host
     *                           clock the core is fed, i.e. the {@code seekTime} delta)
     * @param coreNanos          core evaluation time of the previous frame; {@code <= 0} when unknown
     * @param executedSteps     60 Hz steps the previous frame executed; {@code <= 0} when unknown
     * @param chargedSteps      {@code ScriptBudget} steps the previous frame charged
     * @param frameBudgetSteps  the frame's hard {@code ScriptBudget} ceiling
     * @param configuredCeiling a positive host setting, which always wins (escape hatch); {@code <= 0}
     *                          means "derive it"
     * @return an inclusive ceiling in {@code [1, MAX_STEPS_PER_FRAME]}
     */
    public int ceilingFor(long frameIntervalNanos, long coreNanos, int executedSteps,
                          long chargedSteps, long frameBudgetSteps, int configuredCeiling) {
        if (configuredCeiling > 0) {
            this.lastCeiling = Math.min(configuredCeiling, MAX_STEPS_PER_FRAME);
            return this.lastCeiling;
        }
        if (frameBudgetSteps > 0 && chargedSteps >= frameBudgetSteps * EMERGENCY_PERCENT / 100) {
            // The previous frame either exhausted the budget or came close: pay one step and recover.
            this.smoothedMsPerStep = 0.0;
            this.lastCeiling = 1;
            return 1;
        }
        if (coreNanos <= 0L || executedSteps <= 0) {
            return this.lastCeiling;
        }
        double measured = coreNanos / 1_000_000.0 / executedSteps;
        this.smoothedMsPerStep = this.smoothedMsPerStep <= 0.0
                ? measured
                : this.smoothedMsPerStep * (1.0 - SMOOTHING) + measured * SMOOTHING;
        double perStep = Math.max(this.smoothedMsPerStep, 0.01);
        int byTarget = (int) Math.floor(targetMillis(frameIntervalNanos) / perStep);
        int byHardCap = (int) Math.floor(HARD_CAP_MS / perStep);
        int affordable;
        if (this.lastCeiling <= byHardCap) {
            // The ceiling in force already projects inside the hard cap: keep it (no flapping between
            // "comfortable" and "hard cap" when a pack sits right on the boundary).
            affordable = Math.max(this.lastCeiling, Math.min(Math.max(byTarget, 1), byHardCap));
        } else {
            affordable = Math.min(Math.max(byTarget, 1), Math.max(byHardCap, 1));
        }
        affordable = Math.max(1, Math.min(MAX_STEPS_PER_FRAME, affordable));
        // Climb at most one step per frame: a single fast frame must not re-open a 12-step catch-up.
        int ceiling = Math.min(affordable, this.lastCeiling + 1);
        this.lastCeiling = Math.max(1, ceiling);
        return this.lastCeiling;
    }

    /** Animation time budget for one frame: a share of the frame interval, clamped to sane bounds. */
    public static double targetMillis(long frameIntervalNanos) {
        double intervalMs = frameIntervalNanos / 1_000_000.0;
        double share = intervalMs * FRAME_SHARE_PERCENT / 100.0;
        return Math.max(MIN_TARGET_MS, Math.min(MAX_TARGET_MS, share));
    }

    /** Smoothed cost of one 60 Hz step in milliseconds; {@code 0} until the first measurement. */
    public double measuredMsPerStep() {
        return this.smoothedMsPerStep;
    }

    /**
     * Records that a frame exhausted {@code FRAME_BUDGET_STEPS}: the next frame is limited to a single
     * step, and the learned cost is dropped because the frame's cost was truncated by the budget.
     */
    public void noteBudgetExhausted() {
        this.smoothedMsPerStep = 0.0;
        this.lastCeiling = 1;
    }

    /** Ceiling handed out most recently. */
    public int lastCeiling() {
        return this.lastCeiling;
    }

    public void reset() {
        this.smoothedMsPerStep = 0.0;
        this.lastCeiling = MAX_STEPS_PER_FRAME;
    }
}
