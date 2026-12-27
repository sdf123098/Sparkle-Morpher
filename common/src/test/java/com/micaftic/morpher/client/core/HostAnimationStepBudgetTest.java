package com.micaftic.morpher.client.core;

import dev.spm.core.scene.FixedStepClock;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for {@link HostAnimationStepBudget} (per-render-frame 60 Hz step ceiling) and
 * {@link HostAnimationRatePolicy} (distance LOD ladder).
 *
 * <p>The step tests run the <b>real</b> {@link FixedStepClock} that spm-core drives
 * {@code CodedAnimationCollection} with, so "the clamp produces exactly maxSteps executed steps" is
 * asserted against the kernel's own arithmetic instead of a re-implementation of it. The frames
 * modelled here are the measured 10 FPS bench: one render frame asks for 6 steps (6.3 average over the
 * 20-frame / 126-step run).</p>
 */
class HostAnimationStepBudgetTest {

    /** One 10 FPS render frame: 100 ms of wall clock, i.e. 6 steps of the 60 Hz animation clock. */
    private static final long TEN_FPS_FRAME_NANOS = millis(100);
    private static final long FRAME_NANOS_60 = 16_666_667L;

    private static long millis(long ms) {
        return ms * 1_000_000L;
    }

    @Test
    void switchOffKeepsTheUnchangedFullCatchUp() {
        // maxSteps == 0 is what HostAnimatable.configuredAnimationStepBudget() returns while
        // ANIMATION_STEP_BUDGET is false: the live clock must reach spm-core untouched, and a 10 FPS
        // frame must still execute all 6 steps (126 steps over the 20-frame bench, i.e. unchanged).
        HostAnimationStepBudget budget = new HostAnimationStepBudget();
        FixedStepClock clock = new FixedStepClock(600);
        clock.advance(0L);

        HostAnimationStepBudget.Clamp clamp = budget.clamp(TEN_FPS_FRAME_NANOS, 0L, 0L, 0, 1L);

        assertEquals(TEN_FPS_FRAME_NANOS, clamp.nanos(), "switch off must hand the live clock to the core unchanged");
        assertFalse(clamp.overBudget());
        assertEquals(0L, budget.droppedSteps());

        FixedStepClock.Advance advance = clock.advance(clamp.nanos());
        assertEquals(6, advance.executedSteps(), "a 10 FPS frame keeps its 6-step catch-up while the switch is off");
        assertEquals(0L, advance.droppedSteps());
    }

    @Test
    void budgetCapsOneFrameAtExactlyMaxSteps() {
        HostAnimationStepBudget budget = new HostAnimationStepBudget();
        FixedStepClock clock = new FixedStepClock(600);
        clock.advance(0L);

        HostAnimationStepBudget.Clamp clamp = budget.clamp(
                TEN_FPS_FRAME_NANOS, 0L, 0L, HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, 1L);

        assertTrue(clamp.overBudget());
        assertEquals(6L, clamp.targetSteps());
        assertEquals(4L, clamp.droppedSteps(), "6 demanded - 2 allowed = 4 dropped");

        FixedStepClock.Advance advance = clock.advance(clamp.nanos());
        assertEquals(2, advance.executedSteps(), "the clamp must yield exactly 2 steps, never 3");
        assertEquals(0L, advance.droppedSteps(), "the core's own catch-up cap (12) must not fire: the host clamped first");
    }

    @Test
    void droppedStepsAreNotReplayedOnLaterFrames() {
        HostAnimationStepBudget budget = new HostAnimationStepBudget();
        FixedStepClock clock = new FixedStepClock(600);
        clock.advance(0L);

        long clockNanos = 0L;
        long executed = 0L;
        long reportedDropped = 0L;
        // Three consecutive 10 FPS frames. The live clock keeps pulling ahead of the clamped one (that
        // divergence IS the accepted slow motion), but every frame still executes only the budget:
        // 3 * 2 = 6 steps, never 3 * 6 = 18 — the skipped ranges are not replayed later.
        for (int frame = 1; frame <= 3; frame++) {
            HostAnimationStepBudget.Clamp clamp = budget.clamp(
                    frame * TEN_FPS_FRAME_NANOS, clockNanos, 0L,
                    HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, frame);
            FixedStepClock.Advance advance = clock.advance(clamp.nanos());
            executed += advance.executedSteps();
            reportedDropped += clamp.droppedSteps();
            clockNanos = clamp.nanos();
        }

        assertEquals(6L, executed, "each frame advances exactly the budget; the previous frame's debt is gone");
        assertTrue(reportedDropped > 0L, "the 10 FPS frames do exceed the budget");
        assertEquals(reportedDropped, budget.droppedSteps());
        assertEquals(3, budget.dropEvents());
    }

    @Test
    void clampIsMonotoneAndIgnoresABackwardsClock() {
        HostAnimationStepBudget budget = new HostAnimationStepBudget();

        // Entity respawn / dimension change: the live clock jumped behind the core clock. Never clamp
        // there — FixedStepClock throws "Clock cannot regress" on a smaller value.
        HostAnimationStepBudget.Clamp backwards = budget.clamp(millis(800), millis(1000), 0L, 2, 1L);
        assertEquals(millis(800), backwards.nanos());
        assertFalse(backwards.overBudget());

        // Repeating the same frame id (HUD pass after the world pass) must not hand out more clock than
        // the first pass: otherwise the second pass would re-run the steps the budget just dropped.
        HostAnimationStepBudget.Clamp first = budget.clamp(millis(600), 0L, 0L, 2, 2L);
        HostAnimationStepBudget.Clamp second = budget.clamp(millis(600), first.nanos(), 40L, 2, 2L);
        assertEquals(first.nanos(), second.nanos());
        assertFalse(second.overBudget());

        // A frame inside the budget is passed through untouched.
        HostAnimationStepBudget.Clamp inside = budget.clamp(millis(150), millis(100), 0L, 4, 3L);
        assertEquals(millis(150), inside.nanos());
        assertEquals(3L, inside.targetSteps());
        assertFalse(inside.overBudget());
    }

    @Test
    void reportIsThrottledToEveryHundredAndTwentyDrops() {
        HostAnimationStepBudget budget = new HostAnimationStepBudget();
        int reports = 0;
        long clockNanos = 0L;
        for (int frame = 1; frame <= HostAnimationStepBudget.REPORT_EVERY_DROPS * 2; frame++) {
            HostAnimationStepBudget.Clamp clamp = budget.clamp(
                    clockNanos + TEN_FPS_FRAME_NANOS, clockNanos, 0L,
                    HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, frame);
            if (clamp.report()) {
                reports++;
            }
            clockNanos = clamp.nanos();
        }
        assertEquals(2, reports, "120 drop events -> one line, 240 -> two lines");
    }

    @Test
    void sustainedOverloadDropsTheCeilingToOneStepAndRecoversUnderload() {
        HostAnimationStepBudget budget = new HostAnimationStepBudget();
        long clockNanos = 0L;
        int frame = 1;
        // A 30 FPS client asks for 2 steps every frame, i.e. exactly the ceiling: no drop yet.
        HostAnimationStepBudget.Clamp first = budget.clamp(clockNanos + TEN_FPS_FRAME_NANOS, clockNanos, 0L,
                HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, frame);
        assertTrue(first.overBudget());
        assertEquals(HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, budget.effectiveCeiling());
        clockNanos = first.nanos();
        // Keep the client stalled: after ADAPT_DOWN_AFTER_FRAMES consecutive drops the ceiling is 1 step,
        // which is what stops an overloaded client from paying two full evaluations per frame.
        for (int i = 0; i < HostAnimationStepBudget.ADAPT_DOWN_AFTER_FRAMES; i++) {
            frame++;
            HostAnimationStepBudget.Clamp clamp = budget.clamp(clockNanos + TEN_FPS_FRAME_NANOS, clockNanos, 0L,
                    HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, frame);
            clockNanos = clamp.nanos();
        }
        assertEquals(1, budget.effectiveCeiling(), "sustained overload drops to one step per frame");
        assertEquals(1, budget.lastExecutedSteps());
        // A single good frame does not restore it: the streak must be long enough to mean "we recovered".
        for (int i = 0; i < HostAnimationStepBudget.ADAPT_UP_AFTER_FRAMES - 1; i++) {
            frame++;
            HostAnimationStepBudget.Clamp clamp = budget.clamp(clockNanos + FRAME_NANOS_60, clockNanos, 0L,
                    HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, frame);
            clockNanos = clamp.nanos();
        }
        assertEquals(1, budget.effectiveCeiling(), "still adapted down before the streak is complete");
        frame++;
        budget.clamp(clockNanos + FRAME_NANOS_60, clockNanos, 0L,
                HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, frame);
        assertEquals(HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, budget.effectiveCeiling(),
                "a long in-budget streak restores the configured ceiling");
        // The switch off path resets the adaptive state instead of leaving a stale one-step ceiling.
        budget.clamp(0L, 0L, 0L, 0, ++frame);
        assertEquals(0, budget.effectiveCeiling());
    }

    @Test
    void configuredBudgetIsZeroWhileTheSwitchIsOff() {
        // The host only calls clamp() when this returns > 0, so 0 is the whole "release behaviour is
        // unchanged" guarantee: GENERAL > ExperimentalTesting > AnimationStepBudget defaults to false and
        // the config spec is not loaded in this JVM, so ConfigPolicies falls back to false.
        assertEquals(0, HostAnimatable.configuredAnimationStepBudget());
        assertEquals(2, HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, "the enabled budget is 2 steps = 30 Hz floor");
    }

    @Test
    void ratePolicyFollowsTheUpstreamLadder() {
        int refresh = 144;
        // Previous frame not rendered -> 10 Hz (never rendered yet -> no tiering).
        assertEquals(10, HostAnimationRatePolicy.frameRateLimit(refresh, true, false, false, 0.0));
        assertEquals(refresh, HostAnimationRatePolicy.frameRateLimit(refresh, false, false, false, 0.0));
        // Distance tiers are strict: > 64 blocks -> 30 Hz, > 40 -> 60 Hz, else refresh.
        assertEquals(30, HostAnimationRatePolicy.frameRateLimit(refresh, true, true, false, 64.0 * 64.0 + 1.0));
        assertEquals(60, HostAnimationRatePolicy.frameRateLimit(refresh, true, true, false, 64.0 * 64.0));
        assertEquals(60, HostAnimationRatePolicy.frameRateLimit(refresh, true, true, false, 40.0 * 40.0 + 1.0));
        assertEquals(refresh, HostAnimationRatePolicy.frameRateLimit(refresh, true, true, false, 40.0 * 40.0));
        // The local player is exempt from the "not rendered" tier.
        assertEquals(refresh, HostAnimationRatePolicy.frameRateLimit(refresh, true, false, true, 0.0));
        // A 30 Hz panel never gets inflated by a tier.
        assertEquals(10, HostAnimationRatePolicy.frameRateLimit(30, true, false, false, 0.0));
        assertEquals(30, HostAnimationRatePolicy.frameRateLimit(30, true, true, false, 1.0e9));
    }
}
