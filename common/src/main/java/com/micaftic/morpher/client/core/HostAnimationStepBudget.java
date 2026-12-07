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
            return new Clamp(nowNanos, 0L, 0L, false, false);
        }
        long targetSteps = stepsBetween(clockNanos, nowNanos, clockPhase);
        if (targetSteps <= maxSteps) {
            this.lastClampedNanos = nowNanos;
            return new Clamp(nowNanos, targetSteps, 0L, false, false);
        }
        long dropped = targetSteps - maxSteps;
        this.droppedSteps += dropped;
        this.dropEvents += 1;
        // ceil((maxSteps * 1s - phase) / 60): the exact clock value that makes FixedStepClock execute
        // maxSteps steps, because ceil keeps (delta * 60 + phase) >= maxSteps * 1s while staying below
        // (maxSteps + 1) * 1s.
        long numerator = maxSteps * NANOS_PER_SECOND - clockPhase;
        long clampedDelta = (numerator + STEPS_PER_SECOND - 1L) / STEPS_PER_SECOND;
        long clampedNanos = clockNanos + clampedDelta;
        this.lastClampedNanos = clampedNanos;
        return new Clamp(clampedNanos, targetSteps, dropped, true, this.dropEvents % REPORT_EVERY_DROPS == 0);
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
    }
}
