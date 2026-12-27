package com.micaftic.morpher.client.core;

/**
 * Per-render-frame ceiling on the number of 60 Hz animation steps a single animatable may execute,
 * with the un-executed remainder <b>dropped</b> rather than deferred.
 *
 * <p>Why: the host feeds every render frame the full wall-clock delta of the animation clock
 * ({@code seekTime / 20} seconds) into {@code spm-core}'s {@code FixedStepClock}, which runs one
 * 60 Hz step per 1/60 s of that delta. At 10 FPS a single render frame therefore asks for ~6 steps
 * and pays for six full MoLang/controller evaluations: measured on 莉奈娅, 20 render frames executed
 * 126 steps (6.3 per frame) and one frame cost 33.5 ms. Capping the steps per frame bounds that
 * cost; deleting the debt keeps the cost bounded on every following frame instead of turning the
 * backlog into a permanent catch-up backlog.</p>
 *
 * <p>Semantics (must hold, and is what {@code FixedStepClock.advance} itself does when its own
 * {@code maximumCatchUp} clamps): the clock <b>base</b> is moved forward to
 * {@code target - maxSteps}, so the next frame starts from the skipped position. Consequences that
 * are required rather than accidental:</p>
 * <ul>
 *   <li>the step delta handed to the core is always {@code >= 0} — the clamped clock is derived from
 *       the previous clock plus a positive offset, never from a subtraction of two live clocks;</li>
 *   <li>the core never runs a <i>negative</i> or repeated step range, so no pose is rewound;</li>
 *   <li>skipped intervals are <b>not</b> re-consumed: instruction keyframes / sounds inside them are
 *       not emitted again on a later frame (causality is preserved downwards, matching upstream
 *       YSM's {@code BC.instruction-keyframes-preserve-causality}: a skipped interval is not
 *       replayed).</li>
 * </ul>
 *
 * <p>The step arithmetic mirrors {@code dev.spm.core.scene.FixedStepClock#advance(long)} exactly
 * (verified against spm-core 1.3.14 bytecode):</p>
 * <pre>
 *   steps = (delta / 1s) * 60 + ((delta % 1s) * 60 + phase) / 1s
 * </pre>
 * <p>so a clamped clock value of {@code clockNanos + ceil((maxSteps * 1s - phase) / 60)} produces
 * exactly {@code maxSteps} executed steps in the core, and never one more.</p>
 *
 * <p>This class is pure arithmetic and holds no clock of its own: {@code clockNanos}/{@code phase}
 * are the host's existing mirror of the core clock ({@code HostAnimationProcessor#mirrorClockLastNanos}
 * / {@code #mirrorClockPhase}).</p>
 */
public final class HostAnimationStepBudget {

    /** Animation steps per second of the core's fixed-step clock. */
    public static final int STEPS_PER_SECOND = 60;

    public static final long NANOS_PER_SECOND = 1_000_000_000L;

    /**
     * Conservative default ceiling: at most {@value #DEFAULT_MAX_STEPS_PER_FRAME} steps per render
     * frame.
     *
     * <p>Derivation: at 60 FPS one step per frame is the steady state (60 steps/s == 1 per frame), so
     * a ceiling of 2 leaves every normally paced frame byte-identical and only bites on a frame that
     * would have caught up. 2 steps per frame is a 30 Hz sampling floor (60 / 2), i.e. in the worst
     * case the animation advances at half real time on a stalled frame — the price paid for a bounded
     * per-frame cost. Raising it to 6 would make a 10 FPS client still do its full 60 Hz catch-up,
     * which is exactly the 33.5 ms frame this budget exists to remove.</p>
     */
    public static final int DEFAULT_MAX_STEPS_PER_FRAME = 2;

    /** Log cadence: one debug line per this many drop events, so a stalled client cannot flood the log. */
    public static final int REPORT_EVERY_DROPS = 120;

    /** Frame id of the last clamp; a repeat means the same render frame asked twice (HUD + world). */
    private long lastFrameId = -1L;
    /** Clock value handed out for {@link #lastFrameId}; reused verbatim if the frame repeats. */
    private long lastClampedNanos = -1L;
    private long droppedSteps;
    private int dropEvents;

    /**
     * Steps one GUI preview evaluation may execute: spm-core's own catch-up ceiling
     * ({@code AnimationFrameCostPolicy.MAX_STEPS_PER_FRAME}, i.e. {@code maximumCatchUp}).
     */
    public static final int MAX_PREVIEW_STEPS = 12;

    /**
     * Step ceiling for one GUI preview evaluation that keeps the animation clock on real time.
     *
     * <p>Why a GUI preview needs its own rule: a preview is not evaluated once per render frame. The
     * model-list card re-renders its cached texture only when {@code CardPreviewRefreshBudget} admits
     * it, and its animation revision is {@code now / ANIMATION_INTERVAL} — 100 ms, i.e. ~10 Hz. A
     * constant one-step ceiling then advances the 60 Hz clock by {@code 1/60 s} per <em>refresh</em>
     * and {@link #clamp} discards the rest (the base moves to {@code target - maxSteps}, so the
     * dropped interval is never replayed): 10 refreshes per second only advance 0.167 s of animation,
     * which is exactly the reported 6x slow motion. Asking for {@code stepsBetween(clock, now)} makes
     * the clock advance by the elapsed time regardless of how often the card is refreshed.</p>
     *
     * @param clockNanos mirror of the clock the core is currently positioned at
     *                   ({@code HostAnimationProcessor#mirrorClockLastNanos}); pass the live clock when
     *                   the mirror has not started yet
     * @param nowNanos   live animation clock of this evaluation ({@code seekTime / 20 s} in nanos)
     * @param clockPhase mirror of the core clock's sub-step phase in nanos ({@code 0..1 s})
     * @return at least {@code 1} (a preview frame always advances) and at most
     *         {@link #MAX_PREVIEW_STEPS}; the caller caps it further with the measured step cost
     */
    public static int previewStepCeiling(long clockNanos, long nowNanos, long clockPhase) {
        long required = stepsBetween(clockNanos, nowNanos, clockPhase);
        if (required <= 1L) {
            return 1;
        }
        return (int) Math.min((long) MAX_PREVIEW_STEPS, required);
    }

    /**
     * Steps to execute for a GUI preview that was last evaluated {@code elapsedNanos} of wall time ago.
     *
     * <p>Anchored on {@link System#nanoTime()} rather than on the mirrored animation clock: the mirror
     * is moved by the core's own bookkeeping and by the cost policy, so a card that is evaluated twice
     * in one window could otherwise be handed the same catch-up twice and play at double speed. Wall
     * time only ever flows forward once, which is exactly the quantity the animation should follow.</p>
     *
     * @return at least {@code 1} (a preview frame always advances) and at most {@link #MAX_PREVIEW_STEPS}
     */
    public static int previewStepsForElapsed(long elapsedNanos) {
        if (elapsedNanos <= 0L) {
            return 1;
        }
        long required = stepsBetween(0L, elapsedNanos, 0L);
        return (int) Math.max(1L, Math.min((long) MAX_PREVIEW_STEPS, required));
    }

    /**
     * Consecutive over-budget frames before the ceiling drops to one step.
     *
     * <p>Why adapt at all: at 30 FPS a ceiling of 2 still lets every frame catch up (the clock asks for
     * 2 steps), so the animation cost stays at two full evaluations per frame and the frame time never
     * recovers — the client sits at 30 FPS with the whole budget spent on animation. Dropping to one
     * step halves that cost and lets the frame rate climb back; the streak guard keeps a single slow
     * frame (a chunk rebuild, a dimension change) from flipping the ceiling.</p>
     */
    public static final int ADAPT_DOWN_AFTER_FRAMES = 8;

    /** Consecutive in-budget frames before the ceiling returns to the configured value (about 1.5 s at 60 FPS). */
    public static final int ADAPT_UP_AFTER_FRAMES = 90;

    private boolean adaptedDown;
    private int configuredCeiling;
    private int overStreak;
    private int insideStreak;
    private long lastDroppedPerFrame;
    private int lastTargetSteps;
    private int lastExecutedSteps;

    /**
     * Outcome of one clamp.
     *
     * @param nanos       clock value to hand to the core (equal to the input when inside budget)
     * @param targetSteps steps the live clock asked for (informational, used by tests/diagnostics)
     * @param droppedSteps steps removed from this frame ({@code targetSteps - maxSteps}, else 0)
     * @param overBudget  {@code true} when {@code droppedSteps > 0}
     * @param report      {@code true} on every {@link #REPORT_EVERY_DROPS}-th drop event
     */
    public record Clamp(long nanos, long targetSteps, long droppedSteps, boolean overBudget, boolean report) {
    }

    /**
     * Clamp one render frame's animation clock.
     *
     * @param nowNanos   live animation clock for this frame ({@code seekTime / 20} s in nanos)
     * @param clockNanos mirror of the clock the core is currently positioned at
     * @param clockPhase mirror of the core clock's sub-step phase in nanos ({@code 0..1s})
     * @param maxSteps   per-frame step ceiling; {@code <= 0} disables the budget entirely
     * @param frameId    monotonic host frame id
     */
    public Clamp clamp(long nowNanos, long clockNanos, long clockPhase, int maxSteps, long frameId) {
        return clamp(nowNanos, clockNanos, clockPhase, maxSteps, frameId, true);
    }

    /**
     * Clamp with an explicit choice about the adaptive floor.
     *
     * <p>The floor exists to protect a render thread that cannot afford its catch-up: after a few
     * over-budget frames it collapses the ceiling to one step. A GUI preview must not use it — its
     * ceiling is already exactly what real time requires, so engaging the floor would silently turn
     * the animation into slow motion. A preview that costs too much should be refreshed less often
     * (which its own budget decides), not played slowly.</p>
     */
    public Clamp clamp(long nowNanos, long clockNanos, long clockPhase, int maxSteps, long frameId,
                       boolean allowAdaptiveFloor) {
        if (frameId == this.lastFrameId && this.lastClampedNanos >= 0L) {
            // Same render frame evaluated twice (HUD pass after the world pass): never hand the core
            // more clock than the first pass was allowed, otherwise the dropped steps come right back.
            return new Clamp(Math.min(nowNanos, this.lastClampedNanos), 0L, 0L, false, false);
        }
        this.lastFrameId = frameId;
        if (maxSteps <= 0 || nowNanos <= clockNanos) {
            // Switch off, or a clock that went backwards (entity respawn / dimension change): pass the
            // live clock through untouched. Never clamp here — the core rejects a regressing clock.
            this.lastClampedNanos = nowNanos;
            this.adaptedDown = false;
            this.configuredCeiling = 0;
            this.overStreak = 0;
            this.insideStreak = 0;
            return new Clamp(nowNanos, 0L, 0L, false, false);
        }
        this.configuredCeiling = maxSteps;
        int allowed = allowedSteps(maxSteps, allowAdaptiveFloor);
        long targetSteps = stepsBetween(clockNanos, nowNanos, clockPhase);
        this.lastTargetSteps = (int) Math.min(Integer.MAX_VALUE, targetSteps);
        if (targetSteps <= allowed) {
            this.lastClampedNanos = nowNanos;
            this.lastDroppedPerFrame = 0L;
            this.lastExecutedSteps = (int) targetSteps;
            this.overStreak = 0;
            if (this.insideStreak < Integer.MAX_VALUE) {
                this.insideStreak++;
            }
            if (this.insideStreak >= ADAPT_UP_AFTER_FRAMES) {
                this.adaptedDown = false;
            }
            return new Clamp(nowNanos, targetSteps, 0L, false, false);
        }
        long dropped = targetSteps - allowed;
        this.droppedSteps += dropped;
        this.dropEvents += 1;
        this.lastDroppedPerFrame = dropped;
        this.lastExecutedSteps = allowed;
        this.insideStreak = 0;
        if (this.overStreak < Integer.MAX_VALUE) {
            this.overStreak++;
        }
        if (this.overStreak >= ADAPT_DOWN_AFTER_FRAMES) {
            // Sustained overload: stop paying two evaluations per frame and let the frame rate recover.
            this.adaptedDown = true;
        }
        // ceil((maxSteps * 1s - phase) / 60): the exact clock value that makes FixedStepClock execute
        // maxSteps steps, because ceil keeps (delta * 60 + phase) >= maxSteps * 1s while staying below
        // (maxSteps + 1) * 1s.
        long numerator = (long) allowed * NANOS_PER_SECOND - clockPhase;
        long clampedDelta = (numerator + STEPS_PER_SECOND - 1L) / STEPS_PER_SECOND;
        long clampedNanos = clockNanos + clampedDelta;
        this.lastClampedNanos = clampedNanos;
        return new Clamp(clampedNanos, targetSteps, dropped, true, this.dropEvents % REPORT_EVERY_DROPS == 0);
    }

    /** Steps this frame is allowed to execute: the configured ceiling, or one while the floor is engaged. */
    private int allowedSteps(int configured, boolean allowAdaptiveFloor) {
        return allowAdaptiveFloor && this.adaptedDown ? 1 : configured;
    }

    /** Steps the configured ceiling currently allows ({@code 1} while the adaptive floor is engaged). */
    public int effectiveCeiling() {
        return this.adaptedDown ? 1 : this.configuredCeiling;
    }

    /** Steps dropped by the most recent frame. */
    public long lastDroppedSteps() {
        return this.lastDroppedPerFrame;
    }

    /** Steps the live clock asked for on the most recent frame. */
    public int lastTargetSteps() {
        return this.lastTargetSteps;
    }

    /** Steps the most recent frame actually executed. */
    public int lastExecutedSteps() {
        return this.lastExecutedSteps;
    }

    /** Steps the live clock would execute between two clock positions, exactly as FixedStepClock counts them. */
    static long stepsBetween(long fromNanos, long toNanos, long phase) {
        long delta = toNanos - fromNanos;
        if (delta <= 0L) {
            return 0L;
        }
        return (delta / NANOS_PER_SECOND) * STEPS_PER_SECOND
                + ((delta % NANOS_PER_SECOND) * STEPS_PER_SECOND + phase) / NANOS_PER_SECOND;
    }

    /** Steps discarded since the last {@link #reset()}. */
    public long droppedSteps() {
        return this.droppedSteps;
    }

    /** Number of frames that had to drop steps since the last {@link #reset()}. */
    public int dropEvents() {
        return this.dropEvents;
    }

    public void reset() {
        this.lastFrameId = -1L;
        this.lastClampedNanos = -1L;
        this.droppedSteps = 0L;
        this.dropEvents = 0;
        this.adaptedDown = false;
        this.configuredCeiling = 0;
        this.overStreak = 0;
        this.insideStreak = 0;
        this.lastDroppedPerFrame = 0L;
        this.lastTargetSteps = 0;
        this.lastExecutedSteps = 0;
    }

    /**
     * Model switch / state rebuild: make {@code nowNanos} the first clock position this evaluator can
     * advance from. No debt from an older mirror or a failed transaction survives, and the adaptive
     * floor is cleared for the new cost profile. The returned clamp asks for zero catch-up steps.
     */
    public Clamp reanchor(long nowNanos, long frameId) {
        this.lastFrameId = frameId;
        this.lastClampedNanos = nowNanos;
        this.configuredCeiling = 0;
        this.overStreak = 0;
        this.insideStreak = 0;
        this.adaptedDown = false;
        this.lastDroppedPerFrame = 0L;
        this.lastTargetSteps = 0;
        this.lastExecutedSteps = 0;
        return new Clamp(nowNanos, 0L, 0L, false, false);
    }
}
