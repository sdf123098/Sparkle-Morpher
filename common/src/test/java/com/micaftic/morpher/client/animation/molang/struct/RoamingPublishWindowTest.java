package com.micaftic.morpher.client.animation.molang.struct;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 64 只保留在「对外发布」这一层：超过报文窗口时显式截断，并且留下可断言的降级记录点
 * （不解析日志文本）。
 */
class RoamingPublishWindowTest {

    private final List<String> channels = new ArrayList<>();
    private final List<Integer> requested = new ArrayList<>();
    private final List<Integer> kept = new ArrayList<>();

    @BeforeEach
    void installRecorder() {
        RoamingPublishWindow.resetForTests();
        RoamingPublishWindow.setRecorder((channel, requestedCount, keptCount) -> {
            channels.add(channel);
            requested.add(requestedCount);
            kept.add(keptCount);
        });
    }

    @AfterEach
    void restoreRecorder() {
        RoamingPublishWindow.resetForTests();
    }

    @Test
    void truncatesToTheWireWindowAndRecordsTheDrop() {
        Map<String, Float> published = RoamingPublishWindow.trim("peer.motion.roaming", entries(100));

        assertEquals(RoamingPublishWindow.LIMIT, published.size(), "the wire window is 64 names");
        List<String> sortedNames = new ArrayList<>(entries(100).keySet());
        java.util.Collections.sort(sortedNames);
        assertEquals(new java.util.LinkedHashSet<>(sortedNames.subList(0, RoamingPublishWindow.LIMIT)),
                new java.util.LinkedHashSet<>(published.keySet()),
                "truncation keeps the alphabetically first names (stable across restarts)");
        assertEquals(List.of("peer.motion.roaming"), channels, "truncation must be observable, exactly once");
        assertEquals(100, requested.get(0), "the WARN must say how many names were offered");
        assertEquals(64, kept.get(0));
        assertEquals(36, RoamingPublishWindow.droppedFor("peer.motion.roaming"));
    }

    @Test
    void leavesMapsInsideTheWindowUntouched() {
        Map<String, Float> values = entries(RoamingPublishWindow.LIMIT);

        assertSame(values, RoamingPublishWindow.trim("peer.motion.roaming", values));
        assertTrue(channels.isEmpty(), "no degradation record when nothing is dropped");
        assertFalse(RoamingPublishWindow.wasTruncated("peer.motion.roaming"));
    }

    @Test
    void recordsEachChannelOnlyOnceButKeepsTheWorstDropVisible() {
        RoamingPublishWindow.note("peer.motion.roaming", 100, 64);
        RoamingPublishWindow.note("peer.motion.roaming", 200, 64);
        RoamingPublishWindow.note("cloud.player.motion.roaming", 80, 64);

        assertEquals(List.of("peer.motion.roaming", "cloud.player.motion.roaming"), channels,
                "a per-frame publish must not spam the log with the same channel");
        assertEquals(136, RoamingPublishWindow.droppedFor("peer.motion.roaming"));
        assertEquals(16, RoamingPublishWindow.droppedFor("cloud.player.motion.roaming"));
    }

    private static Map<String, Float> entries(int count) {
        Map<String, Float> values = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            values.put("var" + i, (float) i);
        }
        return values;
    }
}
