package com.micaftic.morpher.cloud.client;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CloudTransfersTest {
    @Test void meteringUsesOnlyRecentDataAndRejectsAnUnreliableTotal() {
        var m = new CloudTransfers.Meter();
        m.start(0);
        m.progress(1024, 2048, 500_000_000L);
        assertEquals(2048, m.view(500_000_000L).speed());
        m.progress(3072, 2048, 1_000_000_000L);
        assertEquals(-1, m.view(1_000_000_000L).total());
        assertEquals(1024, m.view(2_500_000_000L).speed());
        assertEquals(0, m.view(3_000_000_000L).speed());
    }

    @Test void aSharedTransferSurvivesOneCancellationAndPrioritizesNewestWaitingJob() {
        var queue = new CloudTransfers();
        var starts = new ArrayList<String>();
        var jobs = new java.util.HashMap<String,CompletableFuture<CloudAssetClient.MemoryAsset>>();
        for (String id : java.util.List.of("a","b","c","d","e")) {
            queue.submit(id, meter -> {
                starts.add(id);
                return jobs.computeIfAbsent(id, ignored -> new CompletableFuture<>());
            });
        }
        assertEquals(java.util.List.of("a","b","c"), starts);
        var alsoA = queue.submit("a", ignored -> { throw new AssertionError(); });
        alsoA.cancel(true);
        assertFalse(jobs.get("a").isCancelled());
        jobs.get("a").complete(new CloudAssetClient.MemoryAsset(new byte[]{1}, "ysm"));
        assertEquals(java.util.List.of("a","b","c","e"), starts);
        queue.reset();
        assertTrue(jobs.get("e").isCancelled());
        assertEquals("", queue.summary());
    }
}
