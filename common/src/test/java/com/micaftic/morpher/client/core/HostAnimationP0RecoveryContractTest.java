package com.micaftic.morpher.client.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase-0 host contract for the two measured P0 failures:
 * cold-switch 4M STEPS lock-up and Alice's eight ysm.abs_particle re-evaluations.
 */
class HostAnimationP0RecoveryContractTest {
    private static final long NOW = 71_000_000_000L;
    private static final long FRAME_60 = 16_666_667L;

    @Test
    void coldAnchorNeverCatchUpTheOldSeventyOneSecondMirror() {
        HostAnimationStepBudget budget = new HostAnimationStepBudget();
        HostAnimationStepBudget.Clamp anchor = budget.reanchor(NOW, 1L);
        assertEquals(NOW, anchor.nanos());
        assertEquals(0L, anchor.targetSteps());
        assertEquals(0L, anchor.droppedSteps());
        assertFalse(anchor.overBudget());

        budget.reanchor(NOW, 2L);
        HostAnimationStepBudget.Clamp next = budget.clamp(NOW + FRAME_60, NOW, 0L, 12, 3L);
        assertEquals(1L, next.targetSteps(), "the first live frame asks for one step, not 12 catch-up steps");
        assertEquals(0L, next.droppedSteps());
        assertEquals(NOW + FRAME_60, next.nanos());
    }

    @Test
    void stepsFailureRequestsOneFreshCollectionAndSuccessClearsIt() {
        HostAnimationRecoveryPolicy policy = new HostAnimationRecoveryPolicy();
        policy.onFrameAborted(HostAnimationRecoveryPolicy.FailureKind.STEPS, false);
        assertEquals(1, policy.consecutiveFailures());
        assertTrue(policy.needsCollectionRebuild());
        assertTrue(policy.consumeCollectionRebuild(), "the next frame rebuilds and reanchors");
        assertFalse(policy.consumeCollectionRebuild(), "a failed rebuild is not repeated in a tight loop");
        assertEquals(1, policy.rebuildCount());
        policy.onFrameSuccess();
        assertEquals(0, policy.consecutiveFailures());
    }

    @Test
    void worldStillAllowsDiscoveryRetriesButNeverMoreThanEight() {
        assertEquals(8, HostAnimationRecoveryPolicy.maxAttempts(false));
        HostAnimationRecoveryPolicy policy = new HostAnimationRecoveryPolicy();
        policy.onFrameAborted(HostAnimationRecoveryPolicy.FailureKind.UNRESOLVED_HOST_CALL, false);
        assertFalse(policy.needsCollectionRebuild(), "an ordinary missing binding does not reset animation state");
        assertTrue(policy.canEvaluate(false));
    }

    @Test
    void previewLearnsMissingCallsAcrossRefreshesWithABoundedRetryCount() {
        assertTrue(HostMolangBindings.isDynamicHostCall("ysm.equipped_enchantment_level"));
        var policy = new HostAnimationRecoveryPolicy();
        for (int i = 0; i < HostAnimationRecoveryPolicy.WORLD_MAX_ATTEMPTS; i++) {
            assertTrue(policy.canEvaluate(true));
            policy.onFrameAborted(HostAnimationRecoveryPolicy.FailureKind.UNRESOLVED_HOST_CALL, true);
        }
        assertFalse(policy.canEvaluate(true));
    }

    @Test
    void previewIsSingleAttemptThenStaticCoverUntilReset() {
        assertEquals(1, HostAnimationRecoveryPolicy.maxAttempts(true));
        HostAnimationRecoveryPolicy policy = new HostAnimationRecoveryPolicy();
        assertTrue(policy.canEvaluate(true));
        policy.onFrameAborted(HostAnimationRecoveryPolicy.FailureKind.STEPS, true);
        assertFalse(policy.canEvaluate(true), "a failed card evaluation stays static, never retries every frame");
        assertTrue(policy.canEvaluate(false), "preview failure is isolated from world animatables");
        policy.reset();
        assertTrue(policy.canEvaluate(true));
    }

    @Test
    void allEffectCallsUseNameProvidersIndependentOfOccurrenceAndScope() {
        for (String effect : new String[]{
                "ysm.play_sound", "ysm.stop_sound", "ysm.stop_all_sounds",
                "ysm.particle", "ysm.abs_particle"}) {
            assertTrue(HostMolangBindings.isDynamicHostCall(effect),
                    effect + " must bypass the occurrence-bearing exact Call table");
        }
    }

    @Test
    void worldBlockAndEquipmentQueriesUseDynamicProviders() {
        for (String query : new String[]{
                "ysm.relative_block_name", "ysm.relative_block_name_any",
                "query.relative_block_has_all_tags", "query.relative_block_has_any_tag",
                "query.biome_has_any_tag", "query.equipped_item_any_tag",
                "query.get_equipped_item_name", "ysm.get_equipped_item_name"}) {
            assertTrue(HostMolangBindings.isDynamicHostCall(query),
                    query + " must use FrameCallCache-backed Provider to prevent 8-attempt drops");
        }
    }
}
