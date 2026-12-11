package com.micaftic.morpher.client.gui;

import org.junit.jupiter.api.Test;
import java.util.HashSet;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class CardPreviewRefreshBudgetTest {
    @Test
    void aDensePageNeverRebuildsAllModelsInOneFrameAndEverySlotGetsATurn() {
        var budget = new CardPreviewRefreshBudget();
        Set<Integer> seen = new HashSet<>();
        for (int frame = 0; frame < 7; frame++) {
            budget.beginFrame(frame * 16_666_667L, 27);
            int updates = 0;
            for (int slot = 0; slot < 27; slot++) {
                if (budget.mayRefresh(slot)) {
                    seen.add(slot);
                    updates++;
                    budget.recordRefresh(slot, 100_000);
                }
            }
            assertTrue(updates <= 4, "full-model work must be bounded independently of page size");
        }
        assertEquals(27, seen.size(), "cards at the end of the page must not starve");
    }

    @Test
    void anExpensiveModelStopsFurtherWorkButTheNextFrameCanContinue() {
        var budget = new CardPreviewRefreshBudget();
        budget.beginFrame(0, 27);
        assertTrue(budget.mayRefresh(0));
        budget.recordRefresh(0, 8_000_000);
        for (int slot = 1; slot < 27; slot++) {
            assertFalse(budget.mayRefresh(slot));
        }
        budget.beginFrame(16_666_667, 27);
        assertTrue(budget.mayRefresh(1), "cursor must resume at the first skipped slot without starvation");
    }

    @Test
    void debtAmortizationAdaptsConcurrencyWithoutHardLockingFrames() {
        var budget = new CardPreviewRefreshBudget();
        budget.beginFrame(0, 27, 0L);
        assertTrue(budget.mayRefresh(0));
        budget.recordRefresh(0, 500_000);

        // Previous frame took 10ms on 1 card: debt is amortized across frames (never hard-locking to 0),
        // and EMA scales concurrency down from 4.
        budget.beginFrame(16_666_667L, 27, 10_000_000L);
        assertTrue(budget.maxRefreshesThisFrame() < CardPreviewRefreshBudget.MAX_REFRESHES,
                "high per-card render cost must reduce concurrency cap");
        assertTrue(budget.mayRefresh(1), "amortized debt must still allow work rather than hard-locking");
    }

    @Test
    void cursorDoesNotAdvanceWhenNoSlotsRefresh() {
        var budget = new CardPreviewRefreshBudget();
        budget.beginFrame(0, 27);
        assertEquals(0, budget.cursor());
        budget.beginFrame(16_666_667L, 27, 12_000_000L);
        assertEquals(0, budget.cursor(), "cursor must not skip unrefreshed slots on idle/debt frames");
    }

    @Test
    void singleDirtyHoveredCardIsAdmittedImmediatelyRegardlessOfCursor() {
        var budget = new CardPreviewRefreshBudget();
        budget.beginFrame(0, 27);
        assertTrue(budget.mayRefreshDirty(22, true, 1),
                "a hovered dirty card must not wait for round-robin sweep over clean slots");
        assertTrue(budget.mayRefreshDirty(22, false, 1),
                "a single dirty card must be admitted immediately when dirty count <= cap");
    }

    @Test
    void lazyLoadedDirtySlotOutsideWindowNeverStarves() {
        var budget = new CardPreviewRefreshBudget();
        budget.beginFrame(0, 27);
        // Only slot 15 is dirty while slots 0..3 are already cached/clean.
        assertFalse(budget.mayRefreshDirty(15, false));
        // Next frame jumps cursor directly to the waiting dirty slot.
        budget.beginFrame(16_666_667L, 27);
        assertTrue(budget.mayRefreshDirty(15, false),
                "an isolated dirty slot outside the initial window must be admitted on the next frame");
    }

    @Test
    void dynamicIntervalScalesAboveSixActiveAnimatedCards() {
        assertEquals(CardPreviewRefreshBudget.ANIMATION_INTERVAL, CardPreviewRefreshBudget.dynamicAnimationInterval(1));
        assertEquals(CardPreviewRefreshBudget.ANIMATION_INTERVAL, CardPreviewRefreshBudget.dynamicAnimationInterval(6));
        assertTrue(CardPreviewRefreshBudget.dynamicAnimationInterval(20) >= 240_000_000L);
    }

    @Test
    void animationRevisionsAreStaggeredAndIndependentOfMainFrameRate() {
        long t = 1_000_000_000L;
        assertEquals(CardPreviewRefreshBudget.animationRevision(t, 0), CardPreviewRefreshBudget.animationRevision(t + 1_000_000, 0));
        assertNotEquals(CardPreviewRefreshBudget.animationRevision(t, 0), CardPreviewRefreshBudget.animationRevision(t + 100_000_000, 0));
        Set<Long> revisions = new HashSet<>();
        for (int slot = 0; slot < 27; slot++) {
            revisions.add(CardPreviewRefreshBudget.animationRevision(t, slot));
        }
        assertTrue(revisions.size() > 1, "animation refreshes must not arrive as one page-wide burst");
    }
}
