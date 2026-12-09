package com.micaftic.morpher.client.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the frame-cost policy that decides how many 60 Hz steps one render frame may execute.
 *
 * <p>The numbers come from the 2026-12-09 measurement of 火花v1.0 (645 bones, 18–20 slots): one step
 * charges ~186 000 {@code ScriptBudget} steps and costs 5.7 ms of core time, a 12 FPS client asks for
 * 5–12 of them per render frame, and above 4 000 000 charged steps the core throws
 * {@code MolangException(STEPS)} — discarding the pose and leaving the clock behind, which repeats on
 * every following frame. These tests lock the two properties that stop that: a heavy model is never
 * allowed more steps than fit in its frame share, and a frame always gets at least one step.</p>
 */
class AnimationFrameCostPolicyTest {

    private static final long INTERVAL_12FPS = 83_333_333L;
    private static final long INTERVAL_60FPS = 16_666_667L;
    private static final long FRAME_BUDGET = 4_000_000L;

    @Test
    void cheapModelKeepsFullCatchUp() {
        AnimationFrameCostPolicy policy = new AnimationFrameCostPolicy();
        // 1.2 ms per step, 6 steps executed at 12 FPS: 7.2 ms for a frame that used to run 6 steps.
        int ceiling = policy.ceilingFor(INTERVAL_12FPS, 7_200_000L, 6, 81_000L, FRAME_BUDGET, 0);
        assertTrue(ceiling >= 6,
                "a cheap model must still be allowed the 6 steps it asked for, got " + ceiling);
    }

    @Test
    void heavyModelIsThrottledToWhatFitsTheFrameShare() {
        AnimationFrameCostPolicy policy = new AnimationFrameCostPolicy();
        // 5.7 ms for one executed step: the 12 ms share of a 12 FPS frame fits two steps, not twelve.
        policy.ceilingFor(INTERVAL_12FPS, 5_700_000L, 1, 186_449L, FRAME_BUDGET, 0);
        int ceiling = policy.ceilingFor(INTERVAL_12FPS, 5_700_000L, 1, 186_449L, FRAME_BUDGET, 0);
        assertEquals(2, ceiling, "火花v1.0 must be limited to 2 steps (11.4 ms) at 12 FPS");
    }

    @Test
    void ceilingNeverExceedsTheCatchUpLimit() {
        AnimationFrameCostPolicy policy = new AnimationFrameCostPolicy();
        for (int i = 0; i < 40; i++) {
            int ceiling = policy.ceilingFor(INTERVAL_12FPS, 1_000_000L, 12, 10_000L, FRAME_BUDGET, 0);
            assertTrue(ceiling >= 1 && ceiling <= AnimationFrameCostPolicy.MAX_STEPS_PER_FRAME,
                    "ceiling out of range: " + ceiling);
        }
    }

    @Test
    void noMeasurementYetKeepsTheLimit() {
        AnimationFrameCostPolicy policy = new AnimationFrameCostPolicy();
        assertEquals(AnimationFrameCostPolicy.MAX_STEPS_PER_FRAME,
                policy.ceilingFor(INTERVAL_12FPS, 0L, 0, 0L, FRAME_BUDGET, 0),
                "before the first measurement the policy must not guess a small ceiling");
    }

    @Test
    void frameThatExhaustedTheBudgetDropsToOneStep() {
        AnimationFrameCostPolicy policy = new AnimationFrameCostPolicy();
        // The exact log shape: 4 000 000 charged steps, stepsUsed=0 in [SM-PHASE], coreMs=95.
        int ceiling = policy.ceilingFor(INTERVAL_12FPS, 95_000_000L, 0, FRAME_BUDGET, FRAME_BUDGET, 0);
        assertEquals(1, ceiling, "a frame that hit the hard budget must retry at a single step");
        policy.noteBudgetExhausted();
        assertEquals(2, policy.ceilingFor(INTERVAL_12FPS, 5_000_000L, 1, 186_449L, FRAME_BUDGET, 0),
                "after the emergency step the ceiling climbs back only to what fits the frame share");
    }

    @Test
    void oneFastFrameCannotReopenTheWholeCatchUp() {
        AnimationFrameCostPolicy policy = new AnimationFrameCostPolicy();
        policy.ceilingFor(INTERVAL_12FPS, 5_700_000L, 1, 186_449L, FRAME_BUDGET, 0); // -> 2
        policy.ceilingFor(INTERVAL_12FPS, 95_000_000L, 0, FRAME_BUDGET, FRAME_BUDGET, 0); // -> 1
        // A single 0.2 ms frame now: it may raise the ceiling by one step, never straight back to 12.
        int ceiling = policy.ceilingFor(INTERVAL_12FPS, 200_000L, 1, 5_000L, FRAME_BUDGET, 0);
        assertEquals(2, ceiling, "ceiling may only climb one step per frame");
    }

    @Test
    void configuredCeilingWins() {
        AnimationFrameCostPolicy policy = new AnimationFrameCostPolicy();
        assertEquals(6, policy.ceilingFor(INTERVAL_12FPS, 95_000_000L, 0, FRAME_BUDGET, FRAME_BUDGET, 6),
                "an explicit ANIMATION_STEP_BUDGET setting must not be overridden by the measurement");
    }

    @Test
    void targetMillisIsBounded() {
        assertEquals(AnimationFrameCostPolicy.MIN_TARGET_MS,
                AnimationFrameCostPolicy.targetMillis(1_000_000L), 1e-9);
        assertEquals(AnimationFrameCostPolicy.MAX_TARGET_MS,
                AnimationFrameCostPolicy.targetMillis(1_000_000_000L), 1e-9);
    }
}
