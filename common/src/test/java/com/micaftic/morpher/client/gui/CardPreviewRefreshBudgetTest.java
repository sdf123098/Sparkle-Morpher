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
            assertTrue(updates <= CardPreviewRefreshBudget.MAX_REFRESHES, "full-model work must be bounded independently of page size");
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
    void fullPageKeepsFocusResponsiveAndStillVisitsEveryCard() {
        for (long cost : new long[]{250_000L, 2_500_000L}) {
            int[] draws = new int[20];
            long[] revisions = new long[20];
            java.util.Arrays.fill(revisions, -1);
            var budget = new CardPreviewRefreshBudget();
            int previous = 0;
            for (int frame=0; frame<600; frame++) {
                long now = frame * 1_000_000_000L / 60;
                budget.beginFrame(now, 20, previous * cost);
                previous = 0;
                int first = budget.firstSlot(17);
                for (int order=0; order<20; order++) {
                    int slot = CardPreviewRefreshBudget.slotAt(order, first);
                    long revision = CardPreviewRefreshBudget.animationRevision(now, slot,
                            CardPreviewRefreshBudget.animationInterval(slot==17));
                    if (revision == revisions[slot] || !budget.mayRefreshDirty(slot, slot==17)) continue;
                    revisions[slot] = revision;
                    draws[slot]++;
                    previous++;
                    budget.recordRefresh(slot,cost);
                }
            }
            System.out.println("20 cards, 600 frames, cost="+cost+" draws="+java.util.Arrays.toString(draws));
            assertTrue(draws[17]>=290);
            for (int n : draws) assertTrue(n>0);
        }
    }

    @Test
    void focusGetsFirstDrawWithoutDuplicatingAnyCard() {
        for (int focus = -1; focus < 27; focus++) {
            var seen = new java.util.HashSet<Integer>();
            for (int i=0; i<27; i++) {
                int slot = CardPreviewRefreshBudget.slotAt(i, focus);
                assertTrue(slot >= 0 && slot < 27 && seen.add(slot));
                if (i==0 && focus>=0) assertEquals(focus, slot);
            }
        }
    }

    @Test
    void animationIntervalDoesNotSlowDownOnFullPages() {
        assertEquals(33_333_333L, CardPreviewRefreshBudget.animationInterval(false));
        assertEquals(16_666_667L, CardPreviewRefreshBudget.animationInterval(true));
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

    @Test
    void unlimitedModeRemovesIntervalAndCap() {
        var budget = new CardPreviewRefreshBudget();
        budget.beginFrame(1L, 0L, 27, 50_000_000L, dev.spm.core.scene.PreviewLimitMode.UNLIMITED);
        assertEquals(0L, CardPreviewRefreshBudget.animationInterval(false, dev.spm.core.scene.PreviewLimitMode.UNLIMITED));
        assertEquals(0L, CardPreviewRefreshBudget.animationInterval(true, dev.spm.core.scene.PreviewLimitMode.UNLIMITED));
        for (int slot = 0; slot < 27; slot++) {
            assertTrue(budget.mayRefreshDirty(slot, false));
            budget.recordRefresh(slot, false, 10_000_000L);
        }
    }

    @Test
    void beginFrameIsIdempotentPerFrameId() {
        var budget = new CardPreviewRefreshBudget();
        budget.beginFrame(42L, 0L, 27, 0L, dev.spm.core.scene.PreviewLimitMode.DEFAULT);
        for (int slot = 0; slot < 6; slot++) {
            assertTrue(budget.mayRefreshDirty(slot, false));
            budget.recordRefresh(slot, false, 100_000L);
        }
        assertFalse(budget.mayRefreshDirty(6, false));
        budget.beginFrame(42L, 1_000L, 2, 0L, dev.spm.core.scene.PreviewLimitMode.DEFAULT);
        assertFalse(budget.mayRefreshDirty(6, false), "re-entering beginFrame with same frameId must not reset budget");
    }
}
