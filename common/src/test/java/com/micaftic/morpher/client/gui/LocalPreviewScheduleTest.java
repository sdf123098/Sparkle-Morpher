package com.micaftic.morpher.client.gui;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LocalPreviewScheduleTest {
    @Test void pageChangesDoNotLoseActiveParsesAndHoverHasPriority() {
        var queue = new LocalPreviewSchedule();
        queue.started("old", 0);
        queue.pageChanged(100_000_000L);
        assertFalse(queue.ready(800_000_000L, true, true));
        assertEquals("old", queue.active());
        assertFalse(queue.ready(900_000_000L, false, false));
        assertNull(queue.active());
        assertTrue(queue.ready(900_000_000L, false, true));
        assertFalse(queue.ready(1_799_999_999L, false, false));
        assertTrue(queue.ready(1_800_000_000L, false, false));
    }

    @Test void shortScrollAndSlowLoadsBoundSpeculation() {
        var queue = new LocalPreviewSchedule();
        queue.pageChanged(0);
        queue.pageChanged(500_000_000L);
        assertFalse(queue.ready(1_000_000_000L, false, false));
        assertTrue(queue.ready(1_100_000_000L, false, false));
        queue.started("slow", 1_100_000_000L);
        assertFalse(queue.ready(5_000_000_000L, false, false));
        assertTrue(queue.ready(6_500_000_000L, false, false));
    }
}
