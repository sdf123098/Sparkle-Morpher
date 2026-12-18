package com.micaftic.morpher.core.gpu;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Headless draw-plan checks: no GPU bindings or native frame uploads happen here. */
class Blaze3DDrawFrameTest {
    @Test
    void noncontiguousSamePagePartsNeedSeparateDrawsAndPreserveAllIndices() {
        var first = new Blaze3DDrawPlan.Segment(0, 0, false, 0, 6);
        var gap = new Blaze3DDrawPlan.Segment(0, 0, false, 24, 12);
        var third = new Blaze3DDrawPlan.Segment(0, 0, false, 36, 6);
        assertEquals(24, Blaze3DDrawPlan.indexCount(List.of(first, gap, third), 0, false));
        assertEquals(24, Blaze3DDrawPlan.commands(List.of(first, gap, third), 0, false).stream()
                .mapToInt(Blaze3DDrawPlan.DrawCommand::indexCount).sum());
        var actualOverlap = new Blaze3DDrawPlan.Segment(0, 0, false, 30, 6);
        assertThrows(IllegalArgumentException.class,
                () -> Blaze3DDrawPlan.commands(List.of(first, gap, actualOverlap), 0, false));
        assertThrows(IllegalArgumentException.class,
                () -> Blaze3DDrawPlan.indexCount(List.of(first, gap, actualOverlap), 0, false));
    }

    @Test
    void perPassPageDrawsUseTheCanonicalBaseAndActualIndexCounts() {
        int bones = 16_384;
        int pages = Blaze3DBonePages.pageCount(bones);
        List<Blaze3DDrawPlan.Segment> segments = new ArrayList<>();
        int index = 0;
        for (int p = 0; p < pages; p++) {
            int n = Blaze3DBonePages.boneCountInPage(bones, p);
            segments.add(new Blaze3DDrawPlan.Segment(p, 3, false, index, n * 6));
            index += n * 6;
        }
        List<Blaze3DDrawPlan.DrawCommand> cutout = Blaze3DDrawPlan.commands(segments, 0, false);
        assertEquals(pages, cutout.size());
        assertTrue(Blaze3DDrawPlan.commands(segments, 0, true).isEmpty());
        for (Blaze3DDrawPlan.DrawCommand cmd : cutout) {
            assertEquals(Blaze3DBonePages.pageBase(cmd.page()), cmd.pageBase());
            assertEquals(cmd.page(), Blaze3DBonePages.pageForBone(cmd.pageBase()));
        }
        assertEquals((long) bones * 6, cutout.stream().mapToLong(Blaze3DDrawPlan.DrawCommand::indexCount).sum());
        var ledger = new Blaze3DBoneTelemetry.DrawLedger(bones);
        for (int pass = 0; pass < 2; pass++) {
            ledger.beginPass();
            for (Blaze3DDrawPlan.DrawCommand cmd : cutout) {
                ledger.bind(cmd.page(), cmd.pageBase());
                ledger.draw(cmd.firstIndex(), cmd.indexCount());
            }
        }
        var completion = ledger.finish();
        assertTrue(completion.finished());
        assertEquals((long) bones * 144L, completion.boundBytes());
        assertEquals(pages, completion.pagesBound());
    }

    @Test
    void visibleCommandsSkipHiddenBonesAndCoalesceAdjacentVisibleSpans() {
        List<Blaze3DDrawPlan.Segment> segments = List.of(
                new Blaze3DDrawPlan.Segment(0, 0, false, 0, 24));
        List<Blaze3DDrawPlan.BoneSpan> spans = List.of(
                new Blaze3DDrawPlan.BoneSpan(0, 0, false, 0, 0, 6),
                new Blaze3DDrawPlan.BoneSpan(0, 0, false, 1, 6, 6),
                new Blaze3DDrawPlan.BoneSpan(0, 0, false, 2, 12, 6),
                new Blaze3DDrawPlan.BoneSpan(0, 0, false, 3, 18, 6));
        List<Blaze3DDrawPlan.DrawCommand> fallback = Blaze3DDrawPlan.commands(segments, 0, false);

        boolean[] hidden = new boolean[]{false, false, true, false};
        List<Blaze3DDrawPlan.DrawCommand> coalesced = Blaze3DDrawPlan.visibleCommands(
                spans, 0, false, hidden, fallback, 32, 10);
        assertEquals(2, coalesced.size());
        assertEquals(new Blaze3DDrawPlan.DrawCommand(0, 0, 0, 12), coalesced.get(0));
        assertEquals(new Blaze3DDrawPlan.DrawCommand(0, 0, 18, 6), coalesced.get(1));

        boolean[] allHidden = new boolean[]{true, true, true, true};
        assertTrue(Blaze3DDrawPlan.visibleCommands(
                spans, 0, false, allHidden, fallback, 32, 10).isEmpty());
    }

    @Test
    void anEmptyPassDoesNotRecordAnAcceptedGpuSubmission() {
        var ledger = new Blaze3DBoneTelemetry.DrawLedger(8_000);
        ledger.bind(0, 0);
        ledger.bind(1, 7_281);
        ledger.beginPass();
        assertTrue(ledger.finish().drawCalls() == 0);
        assertNull(ledger.finish().gpuSubmission(8_000));
    }
}
