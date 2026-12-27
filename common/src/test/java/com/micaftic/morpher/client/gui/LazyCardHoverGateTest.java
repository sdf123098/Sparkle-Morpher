package com.micaftic.morpher.client.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LazyCardHoverGateTest {
    private static final long MS = 1_000_000L;

    @Test
    void passiveSweepAndShortHoverNeverRequestLoading() {
        LazyCardHoverGate gate = new LazyCardHoverGate();
        assertFalse(gate.update("spark", false, 0L));
        assertFalse(gate.update("spark", true, 0L));
        assertFalse(gate.update("spark", true, 249 * MS));
    }

    @Test
    void sustainedHoverRequestsExactlyOnceUntilPointerMovesOrClears() {
        LazyCardHoverGate gate = new LazyCardHoverGate();
        assertFalse(gate.update("alice", true, 1_000 * MS));
        assertTrue(gate.update("alice", true, 1_250 * MS));
        assertFalse(gate.update("alice", true, 2_000 * MS), "same hover is single-flight");
        assertFalse(gate.update("alice", false, 2_001 * MS));
        assertFalse(gate.update("alice", true, 2_002 * MS), "re-entering starts the 250 ms delay again");
        assertFalse(gate.update("alice", true, 2_251 * MS));
        assertTrue(gate.update("alice", true, 2_252 * MS));
    }

    @Test
    void movingAcrossCardsDoesNotAccumulateHoverTime() {
        LazyCardHoverGate gate = new LazyCardHoverGate();
        assertFalse(gate.update("a", true, 0L));
        assertFalse(gate.update("b", true, 200 * MS));
        assertFalse(gate.update("b", true, 300 * MS));
        assertTrue(gate.update("b", true, 450 * MS));
    }
}
