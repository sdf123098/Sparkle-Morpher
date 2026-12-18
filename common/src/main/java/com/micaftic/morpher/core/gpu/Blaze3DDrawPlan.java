package com.micaftic.morpher.core.gpu;

import java.util.ArrayList;
import java.util.List;

/**
 * Static page/part/opacity partition of the baked index buffer.
 *
 * <p>Vertices keep their global {@code BoneId}; each page command binds the
 * page's texel buffer and supplies {@code pageBase} as a 4-byte push constant,
 * so the vertex shader computes the page-local record index as
 * {@code BoneId - pageBase}. Commands are ordered by page and adjacent
 * contiguous selected segments are merged to keep single-page models at one
 * draw per pass.</p>
 */
public final class Blaze3DDrawPlan {
    public record Segment(int page, int partMask, boolean translucent, int firstIndex, int indexCount) {
    }

    public record BoneSpan(int page, int partMask, boolean translucent, int boneIdx, int firstIndex, int indexCount) {
    }

    public record DrawCommand(int page, int pageBase, int firstIndex, int indexCount) {
    }

    public interface PageDrawSink {
        int bindPage(int page, int pageBase);

        void drawIndexed(int firstIndex, int indexCount);
    }

    private Blaze3DDrawPlan() {
    }

    public static List<DrawCommand> commands(List<Segment> segments, int renderPartMask, boolean translucentOnly) {
        List<DrawCommand> commands = new ArrayList<>();
        if (segments == null || segments.isEmpty()) {
            return commands;
        }
        int lastPage = -1;
        int firstIndex = 0;
        int indexCount = 0;
        int pageBase = 0;
        int previousEnd = -1;
        for (Segment segment : segments) {
            int start = segment.firstIndex();
            int count = segment.indexCount();
            // Bake/page ordering is required; only an already contiguous exact range may merge.
            if (count > 0 && start < previousEnd) {
                throw new IllegalArgumentException("Bone draw segments overlap");
            }
            if (count <= 0 || !selected(segment, renderPartMask, translucentOnly)) {
                continue;
            }
            previousEnd = Math.max(previousEnd, start + count);
            boolean contiguous = segment.page() == lastPage
                    && (indexCount == 0 || firstIndex + indexCount == start);
            if (contiguous) {
                indexCount += count;
                continue;
            }
            if (indexCount > 0) {
                commands.add(new DrawCommand(lastPage, pageBase, firstIndex, indexCount));
            }
            lastPage = segment.page();
            pageBase = Blaze3DBonePages.pageBase(segment.page());
            firstIndex = start;
            indexCount = count;
        }
        if (indexCount > 0) {
            commands.add(new DrawCommand(lastPage, pageBase, firstIndex, indexCount));
        }
        return List.copyOf(commands);
    }

    public static int indexCount(List<Segment> segments, int renderPartMask, boolean translucentOnly) {
        int count = 0;
        if (segments == null) return 0;
        int previousEnd = -1;
        for (Segment segment : segments) {
            int n = segment.indexCount();
            if (n <= 0) continue;
            if (segment.firstIndex() < previousEnd) {
                throw new IllegalArgumentException("Bone draw segments overlap");
            }
            previousEnd = segment.firstIndex() + n;
            if (selected(segment, renderPartMask, translucentOnly)) count += n;
        }
        return count;
    }

    /** Bind each new page before draw; nonpositive ranges never reach either sink method. */
    public static void submit(List<DrawCommand> commands, PageDrawSink sink) {
        int boundPage = -1;
        for (DrawCommand command : commands) {
            if (command.indexCount() <= 0) continue;
            if (command.page() != boundPage) boundPage = sink.bindPage(command.page(), command.pageBase());
            sink.drawIndexed(command.firstIndex(), command.indexCount());
        }
    }

    /** Bind each new page before draw; nonpositive ranges never reach either sink method. */
    public static void submit(DrawCommand command, int boundPage, PageDrawSink sink) {
        if (command.indexCount() <= 0) return;
        if (command.page() != boundPage) sink.bindPage(command.page(), command.pageBase());
        sink.drawIndexed(command.firstIndex(), command.indexCount());
    }

    /**
     * Builds coalesced visible draw commands from per-bone spans when skipping hidden bones removes a
     * meaningful fraction of indices within {@code maxRuns}. Falls back to {@code fallbackCommands}
     * if spans are empty, few indices are hidden, or visible ranges fragment into too many draws.
     */
    public static List<DrawCommand> visibleCommands(
            List<BoneSpan> spans,
            int renderPartMask,
            boolean translucentOnly,
            boolean[] hiddenBones,
            List<DrawCommand> fallbackCommands,
            int maxRuns,
            int minSkippedPercent
    ) {
        if (spans == null || spans.isEmpty() || hiddenBones == null || fallbackCommands == null || fallbackCommands.isEmpty()) {
            return fallbackCommands;
        }
        long totalIndices = 0L;
        long visibleIndices = 0L;
        for (BoneSpan span : spans) {
            if (!selectedPart(span.partMask(), span.translucent(), renderPartMask, translucentOnly) || span.indexCount() <= 0) {
                continue;
            }
            totalIndices += span.indexCount();
            if (span.boneIdx() < 0 || span.boneIdx() >= hiddenBones.length || !hiddenBones[span.boneIdx()]) {
                visibleIndices += span.indexCount();
            }
        }
        if (totalIndices <= 0L) {
            return fallbackCommands;
        }
        if (visibleIndices == totalIndices) {
            return fallbackCommands;
        }
        long skippedIndices = totalIndices - visibleIndices;
        if (visibleIndices > 0L && (skippedIndices * 100L) < (totalIndices * Math.max(1, minSkippedPercent))) {
            return fallbackCommands;
        }
        if (visibleIndices == 0L) {
            return List.of();
        }
        List<DrawCommand> commands = new ArrayList<>();
        int lastPage = -1;
        int pageBase = 0;
        int firstIndex = 0;
        int indexCount = 0;
        for (BoneSpan span : spans) {
            if (span.indexCount() <= 0 || !selectedPart(span.partMask(), span.translucent(), renderPartMask, translucentOnly)) {
                continue;
            }
            if (span.boneIdx() >= 0 && span.boneIdx() < hiddenBones.length && hiddenBones[span.boneIdx()]) {
                continue;
            }
            int start = span.firstIndex();
            int count = span.indexCount();
            boolean contiguous = span.page() == lastPage
                    && (indexCount == 0 || firstIndex + indexCount == start);
            if (contiguous) {
                indexCount += count;
                continue;
            }
            if (indexCount > 0) {
                commands.add(new DrawCommand(lastPage, pageBase, firstIndex, indexCount));
                if (commands.size() >= maxRuns) {
                    return fallbackCommands;
                }
            }
            lastPage = span.page();
            pageBase = Blaze3DBonePages.pageBase(span.page());
            firstIndex = start;
            indexCount = count;
        }
        if (indexCount > 0) {
            commands.add(new DrawCommand(lastPage, pageBase, firstIndex, indexCount));
        }
        return commands.size() <= maxRuns ? List.copyOf(commands) : fallbackCommands;
    }

    private static boolean selected(Segment segment, int renderPartMask, boolean translucentOnly) {
        return selectedPart(segment.partMask(), segment.translucent(), renderPartMask, translucentOnly);
    }

    private static boolean selectedPart(int partMask, boolean translucent, int renderPartMask, boolean translucentOnly) {
        if (translucentOnly && !translucent) {
            return false;
        }
        return switch (renderPartMask) {
            case 0 -> true;
            case 1 -> partMask == 1 || partMask == 3;
            case 2 -> partMask == 2 || partMask == 3;
            case 3 -> partMask == 3;
            default -> false;
        };
    }
}
