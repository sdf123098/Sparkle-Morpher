package com.micaftic.morpher.core.gpu;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-submission GPU skin telemetry. The last submission carries the four
 * required fields and the cumulative counters make regression gates cheap.
 */
public final class Blaze3DBoneTelemetry {
    public record Submission(int boneCount, int texelPages, long texelBufferBytes, long cpuSkinFallbacks) {
        public String diagnosticLine() {
            return "bone_count=" + boneCount
                    + " texel_pages=" + texelPages
                    + " texel_buffer_bytes=" + texelBufferBytes
                    + " cpu_skin_fallbacks=" + cpuSkinFallbacks;
        }
    }

    public record Snapshot(
            long submissions,
            long boneCount,
            long texelPages,
            long texelBufferBytes,
            long cpuSkinFallbacks
    ) {
    }

    private static final AtomicLong submissions = new AtomicLong();
    private static final AtomicLong boneCount = new AtomicLong();
    private static final AtomicLong texelPages = new AtomicLong();
    private static final AtomicLong texelBufferBytes = new AtomicLong();
    private static final AtomicLong cpuSkinFallbacks = new AtomicLong();
    private static volatile Submission last = new Submission(0, 0, 0, 0);

    private Blaze3DBoneTelemetry() {
    }

    public static Submission recordGpuSubmission(int bones) {
        if (bones < 0) {
            throw new IllegalArgumentException("Invalid GPU bone count " + bones);
        }
        return recordGpuSubmission(new Submission(bones, Blaze3DBonePages.pageCount(bones),
                Blaze3DBonePages.bufferBytes(bones), 0L));
    }

    /** Record the pages actually bound by a draw pass, for each pass that submitted it. */
    public static Submission recordGpuSubmission(Submission submission) {
        int expectedPages = Blaze3DBonePages.pageCount(submission.boneCount());
        if (submission.boneCount() < 0 || submission.cpuSkinFallbacks() != 0L
                || submission.texelPages() != expectedPages
                || submission.texelBufferBytes() != Blaze3DBonePages.bufferBytes(submission.boneCount())) {
            throw new IllegalArgumentException("Inconsistent GPU texel telemetry " + submission.diagnosticLine());
        }
        return record(submission, true);
    }

    public static Submission recordCpuFallback(int bones) {
        return record(new Submission(Math.max(0, bones), 0, 0L, 1L), false);
    }

    /** Successful GPU telemetry requires a completed draw pass and every trained page bound. */
    public record Completion(boolean finished, int pagesBound, long boundBytes, int drawCalls) {
        public Submission gpuSubmission(int bones) {
            if (!finished) return null;
            int pages = Blaze3DBonePages.pageCount(bones);
            if (pagesBound != pages || boundBytes != Blaze3DBonePages.bufferBytes(bones) || drawCalls <= 0) {
                return null;
            }
            return new Submission(bones, pagesBound, boundBytes, 0L);
        }
    }

    /** Per-draw upload + bind measurements; no page or byte is counted before the bind is accepted. */
    public static final class DrawLedger {
        private final int boneCount;
        private final long[] boundBytes;
        private final boolean[] bound;
        private int draws;
        private int passes;
        private int completedPasses;

        public DrawLedger(int boneCount) {
            if (boneCount <= 0) throw new IllegalArgumentException("Invalid GPU texel bones " + boneCount);
            this.boneCount = boneCount;
            this.boundBytes = new long[Blaze3DBonePages.pageCount(boneCount)];
            this.bound = new boolean[boundBytes.length];
        }

        /** Record an accepted bind of a page and its base. */
        public int bind(int page, int pageBase) {
            if (page < 0 || page >= bound.length || pageBase != Blaze3DBonePages.pageBase(page)) {
                throw new IllegalArgumentException("Invalid texel page " + page + " base=" + pageBase);
            }
            if (!bound[page]) {
                bound[page] = true;
                boundBytes[page] = Blaze3DBonePages.pageBytes(boneCount, page);
            }
            return page;
        }

        public void beginPass() {
            if (draws > completedPasses) completedPasses = draws;
            passes++;
        }

        public void draw(int firstIndex, int indexCount) {
            if (firstIndex < 0 || indexCount <= 0) {
                throw new IllegalArgumentException("Invalid indexed draw");
            }
            draws++;
        }

        public Completion finish() {
            int pages = bound.length;
            long bytes = 0L;
            for (int page = 0; page < pages; page++) {
                if (!bound[page]) return new Completion(false, 0, 0L, draws);
                bytes += boundBytes[page];
            }
            int finishedPasses = draws > completedPasses ? passes : completedPasses;
            return new Completion(finishedPasses > 0, pages, bytes, draws);
        }
    }

    private static Submission record(Submission submission, boolean gpu) {
        last = submission;
        synchronized (Blaze3DBoneTelemetry.class) {
            submissions.incrementAndGet();
            boneCount.addAndGet(submission.boneCount());
            texelPages.addAndGet(submission.texelPages());
            texelBufferBytes.addAndGet(submission.texelBufferBytes());
            cpuSkinFallbacks.addAndGet(submission.cpuSkinFallbacks());
        }
        if (gpu) {
            GpuDebugLog.verbose("[SM-TEXEL-BONE] submission {}", submission.diagnosticLine());
        } else {
            GpuDebugLog.warn("[SM-TEXEL-BONE] CPU fallback {}", submission.diagnosticLine());
        }
        return submission;
    }

    public static Submission lastSubmission() {
        return last;
    }

    public static Snapshot snapshot() {
        return new Snapshot(
                submissions.get(),
                boneCount.get(),
                texelPages.get(),
                texelBufferBytes.get(),
                cpuSkinFallbacks.get()
        );
    }

    public static String diagnostics() {
        Submission current = last;
        Snapshot total = snapshot();
        return current.diagnosticLine()
                + " total_submissions=" + total.submissions()
                + " total_bone_count=" + total.boneCount()
                + " total_texel_pages=" + total.texelPages()
                + " total_texel_buffer_bytes=" + total.texelBufferBytes()
                + " total_cpu_skin_fallbacks=" + total.cpuSkinFallbacks();
    }

    public static void resetForTests() {
        submissions.set(0);
        boneCount.set(0);
        texelPages.set(0);
        texelBufferBytes.set(0);
        cpuSkinFallbacks.set(0);
        last = new Submission(0, 0, 0, 0);
    }
}
