package com.micaftic.morpher.client.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression for the model-card "slow motion" bug.
 *
 * <p>Evidence chain this pins down:</p>
 * <ul>
 *   <li>{@code CardPreviewRefreshBudget.ANIMATION_INTERVAL} = 100 ms, so a card texture (and therefore
 *       the only animation evaluation of that card entity) is refreshed at ~10 Hz;</li>
 *   <li>{@code HostAnimationProcessor} clamped preview animatables to {@code maxStepsPerFrame = 1}
 *       (commit 1c094804, "lighten card previews"), and {@link HostAnimationStepBudget#clamp} advances
 *       the mirrored clock to {@code target - maxSteps}, i.e. the remaining animation interval is
 *       <b>dropped</b>, not deferred;</li>
 *   <li>so one card refresh advanced the 60 Hz clock by 1/60 s instead of 1/10 s — a 6x slow motion that
 *       the refresh-frequency budget cannot fix by construction.</li>
 * </ul>
 *
 * <p>The fix asks for the steps the elapsed clock requires
 * ({@link HostAnimationStepBudget#previewStepCeiling}) instead of a constant one.</p>
 */
class CardPreviewAnimationClockTest {

    /** {@code CardPreviewRefreshBudget.ANIMATION_INTERVAL}. */
    private static final long CARD_REFRESH_NANOS = 100_000_000L;

    /** One 60 Hz animation step. */
    private static final long STEP_NANOS = 1_000_000_000L / HostAnimationStepBudget.STEPS_PER_SECOND;

    @Test
    void aCardRefreshCoversSixAnimationSteps() {
        // 100 ms of animation time == six 1/60 s steps; this is the number the old constant ceiling hid.
        assertEquals(6L, HostAnimationStepBudget.stepsBetween(0L, CARD_REFRESH_NANOS, 0L));
        assertEquals(6, HostAnimationStepBudget.previewStepCeiling(0L, CARD_REFRESH_NANOS, 0L));
    }

    @Test
    void aSteadySixtyHertzPreviewStillAsksForOneStep() {
        // The detail pane evaluates every render frame; at 60 Hz the new rule is identical to the old one.
        assertEquals(1, HostAnimationStepBudget.previewStepCeiling(0L, STEP_NANOS, 0L));
        assertEquals(1, HostAnimationStepBudget.previewStepCeiling(0L, STEP_NANOS / 2L, 0L));
        assertEquals(1, HostAnimationStepBudget.previewStepCeiling(0L, 0L, 0L));
    }

    @Test
    void aConstantOneStepCeilingLosesFiveSixthsOfTheAnimationTime() {
        HostAnimationStepBudget budget = new HostAnimationStepBudget();
        long clock = 0L;
        for (int refresh = 1; refresh <= 10; refresh++) {
            long now = refresh * CARD_REFRESH_NANOS;
            HostAnimationStepBudget.Clamp clamp = budget.clamp(now, clock, 0L, 1, refresh);
            assertTrue(clamp.droppedSteps() >= 5L,
                    "at least five of the six elapsed steps are dropped, got " + clamp.droppedSteps());
            assertTrue(clamp.overBudget(), "the old ceiling was permanently over budget at 10 Hz");
            clock = clamp.nanos();
        }
        // Ten 100 ms refreshes == 1.0 s of real time, but only 10 * 1/60 s reached the core.
        assertEquals(10L * STEP_NANOS, clock, 1_000L);
        assertEquals(1.0 / 6.0,
                clock / (double) (10 * CARD_REFRESH_NANOS),
                0.01,
                "the card clock advanced ~6x slower than real time");
    }

    @Test
    void thePreviewCeilingKeepsTheCardClockOnRealTime() {
        HostAnimationStepBudget budget = new HostAnimationStepBudget();
        long clock = 0L;
        for (int refresh = 1; refresh <= 10; refresh++) {
            long now = refresh * CARD_REFRESH_NANOS;
            int ceiling = HostAnimationStepBudget.previewStepCeiling(clock, now, 0L);
            HostAnimationStepBudget.Clamp clamp = budget.clamp(now, clock, 0L, ceiling, refresh);
            assertFalse(clamp.overBudget(), "real-time step demand must fit the ceiling");
            assertEquals(0L, clamp.droppedSteps());
            assertEquals(now, clamp.nanos(), "the clock must land exactly on the live time");
            clock = clamp.nanos();
        }
        // One second of refreshing advances one second of animation, independent of the refresh count.
        assertEquals(10 * CARD_REFRESH_NANOS, clock);
    }

    @Test
    void aSlowOrStalledCardCadenceIsCappedInsteadOfExploding() {
        // A 20 card page stretches the interval (dynamicAnimationInterval) and a stalled frame can be
        // arbitrarily long: the ceiling must stay at spm-core's own catch-up limit.
        assertEquals(HostAnimationStepBudget.MAX_PREVIEW_STEPS,
                HostAnimationStepBudget.previewStepCeiling(0L, CARD_REFRESH_NANOS * 4L, 0L));
        assertEquals(HostAnimationStepBudget.MAX_PREVIEW_STEPS,
                HostAnimationStepBudget.previewStepCeiling(0L, 5_000_000_000L, 0L));
        assertTrue(HostAnimationStepBudget.MAX_PREVIEW_STEPS
                <= AnimationFrameCostPolicy.MAX_STEPS_PER_FRAME, "never above spm-core's maximumCatchUp");
    }

    @Test
    void aClockThatWentBackwardsStillAdvancesOneStep() {
        // Card switches / model reloads re-anchor the clock; the ceiling must never go to zero, or the
        // preview would stop animating entirely.
        assertEquals(1, HostAnimationStepBudget.previewStepCeiling(CARD_REFRESH_NANOS, 0L, 0L));
    }

    /**
     * The shipped rule: the anchor is wall time, not the mirrored animation clock.
     *
     * <p>Anchoring on the mirror let one refresh window be charged twice — the card texture render and
     * a hovered-card evaluation both saw the same "elapsed" interval — which played the animation at
     * double speed. Wall time only flows once.</p>
     */
    @Test
    void wallTimeGivesOneRefreshItsStepsAndTheSecondEvaluationAlmostNone() {
        assertEquals(6, HostAnimationStepBudget.previewStepsForElapsed(CARD_REFRESH_NANOS));
        assertEquals(1, HostAnimationStepBudget.previewStepsForElapsed(0L),
                "a second evaluation inside the same window must not repeat the catch-up");
        assertEquals(1, HostAnimationStepBudget.previewStepsForElapsed(STEP_NANOS / 3L));
        assertEquals(1, HostAnimationStepBudget.previewStepsForElapsed(STEP_NANOS));
        assertEquals(HostAnimationStepBudget.MAX_PREVIEW_STEPS,
                HostAnimationStepBudget.previewStepsForElapsed(2_000_000_000L),
                "a stalled frame is capped, never unbounded");
    }

    @Test
    void tenWallAnchoredRefreshesAdvanceExactlyOneSecond() {
        HostAnimationStepBudget budget = new HostAnimationStepBudget();
        long clock = 0L;
        for (int refresh = 1; refresh <= 10; refresh++) {
            long now = refresh * CARD_REFRESH_NANOS;
            int ceiling = HostAnimationStepBudget.previewStepsForElapsed(CARD_REFRESH_NANOS);
            HostAnimationStepBudget.Clamp clamp = budget.clamp(now, clock, 0L, ceiling, refresh);
            assertFalse(clamp.overBudget(), "one refresh of real time must fit its own ceiling");
            clock = clamp.nanos();
        }
        assertEquals(10 * CARD_REFRESH_NANOS, clock, "one second of refreshing == one second of animation");
    }

    /**
     * The adaptive floor must never engage for a preview.
     *
     * <p>That floor collapses the ceiling to one step after a few over-budget frames, which is right
     * for a render thread that cannot afford catch-up but wrong for a preview whose ceiling is already
     * exactly real time — it is the "plays fine for a moment, then slows down" report.</p>
     */
    @Test
    void theAdaptiveFloorDoesNotSlowAPreviewDown() {
        HostAnimationStepBudget budget = new HostAnimationStepBudget();
        long clock = 0L;
        for (int refresh = 1; refresh <= 40; refresh++) {
            long now = refresh * CARD_REFRESH_NANOS;
            // Pretend every frame was over budget for a while: the non-preview path would have
            // engaged the floor by now.
            budget.clamp(now, now - CARD_REFRESH_NANOS, 0L, 1, 10_000L + refresh, true);
            int ceiling = HostAnimationStepBudget.previewStepsForElapsed(CARD_REFRESH_NANOS);
            HostAnimationStepBudget.Clamp clamp = budget.clamp(now, clock, 0L, ceiling, refresh, false);
            assertEquals(0L, clamp.droppedSteps(), "a preview must keep its whole catch-up");
            assertFalse(clamp.overBudget());
            clock = clamp.nanos();
        }
        assertEquals(40 * CARD_REFRESH_NANOS, clock,
                "four seconds of refreshing must be four seconds of animation, floor or not");
    }
}
