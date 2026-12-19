package com.micaftic.morpher.cloud.client;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CloudTransfersTest {
    @Test void batchProgressIsWeightedAndCancellationRemovesTheDenominator() {
        CloudTransfers queue = new CloudTransfers();
        var first = queue.submit("a", meter -> {
            meter.progress(5,10,System.nanoTime());
            return new java.util.concurrent.CompletableFuture<>();
        });
        var second = queue.submit("b", meter -> {
            meter.progress(9,30,System.nanoTime());
            return new java.util.concurrent.CompletableFuture<>();
        });
        assertTrue(queue.summary().contains("35%"));
        first.cancel(true);
        assertTrue(queue.summary().contains("30%"));
        second.cancel(true);
        assertEquals("", queue.summary());
    }

    @Test void detailsFollowSubscriptionsAndExposeRetryAfterFailure() {
        CloudTransfers queue = new CloudTransfers();
        var entry = new CloudAssetSummary(new CloudAssetRef("demo",1,"a".repeat(64)), "demo","ysm",4);
        var one = new java.util.concurrent.CompletableFuture<Void>();
        var two = new java.util.concurrent.CompletableFuture<Void>();
        queue.track(entry, false, one);
        queue.track(entry, true, two);
        queue.entries().get(0).cancel();
        assertTrue(two.isCancelled());
        assertFalse(one.isCancelled());
        one.completeExceptionally(new IllegalStateException("offline"));
        assertTrue(queue.hasFailures());
        assertEquals("offline", queue.status(entry.ref()).error());
        queue.track(entry, false, java.util.concurrent.CompletableFuture.completedFuture(null));
        assertTrue(queue.entries().isEmpty());
    }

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
