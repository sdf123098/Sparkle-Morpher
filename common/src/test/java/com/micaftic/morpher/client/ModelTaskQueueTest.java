package com.micaftic.morpher.client;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ModelTaskQueueTest {
    @Test void saturatedPreviewQueueStillAdmitsDemand() throws Exception {
        var queue = new ModelTaskQueue();
        var started = new CountDownLatch(1);
        var discarded = new CountDownLatch(1);
        synchronized (queue) {
            for (int i = 0; i < 256; i++) {
                assertTrue(queue.submit("p" + i, () -> true, () -> {}, discarded::countDown));
            }
            assertFalse(queue.submit("more", () -> true, () -> {}, () -> {}));
            assertTrue(queue.submit("click", null, started::countDown, () -> {}));
            queue.select("click");
            assertEquals(0, discarded.getCount());
        }
        assertTrue(started.await(5, TimeUnit.SECONDS));
    }

    @Test void clicksTakeOverHiddenPreviewsAndNewestRunsFirst() throws Exception {
        var queue = new ModelTaskQueue();
        var order = new CopyOnWriteArrayList<String>();
        var done = new CountDownLatch(1);
        synchronized (queue) {
            for (String id : List.of("visible", "hidden", "B", "C")) {
                assertTrue(queue.submit(id, () -> id.equals("visible"),
                        () -> order.add(id), () -> order.add("skip-" + id)));
            }
            queue.select("B");
            queue.select("C");
            queue.select("C");
            assertTrue(queue.submit(null, null, done::countDown, () -> {}));
        }
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(List.of("C", "B", "visible", "skip-hidden"), order);
    }
}
