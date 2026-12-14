package com.micaftic.morpher.client.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 「一帧卡一下就永久丢了动画时间吗」——把 {@link HostAnimationStepBudget} 放进一个
 * 与 {@code HostAnimationProcessor} 相同的循环里（零步帧跳过 clamp、其余帧 clamp 后推进镜像时钟），
 * 用稳定帧与带尖刺的帧两种输入跑，量出：
 *
 * <ul>
 *   <li>掉步次数与被丢掉的总步数；</li>
 *   <li>动画时钟相对真实时间落后了多少（这是"看起来抽一下"的物理量）；</li>
 *   <li>自适应地板（ceiling 2 ↔ 1）是否会来回翻转，翻转周期多长。</li>
 * </ul>
 *
 * <p>纯逻辑，不碰渲染、不碰游戏。诊断用，不作为门禁断言。</p>
 */
class StepBudgetJitterTest {

    private static final long MS = 1_000_000L;
    private static final long SECOND = 1_000_000_000L;
    private static final int STEPS = 60;

    /** 复刻 HostAnimationProcessor 的镜像时钟状态。 */
    private static final class Mirror {
        long last;
        long phase;
        boolean started;
        long executedSteps;
        final HostAnimationStepBudget budget = new HostAnimationStepBudget();

        /** @return 本帧执行的 60Hz 步数 */
        int frame(long nowNanos, long frameId, int ceiling) {
            if (started && nowNanos >= last) {
                long delta = nowNanos - last;
                if (delta < SECOND && delta * STEPS + phase < SECOND) {
                    return 0; // zero-step fast path: no clamp, no clock advance
                }
            }
            long clock = started ? last : nowNanos;
            long ph = started ? phase : 0L;
            HostAnimationStepBudget.Clamp clamp = budget.clamp(nowNanos, clock, ph, ceiling, frameId);
            int steps = stepsBetween(clock, clamp.nanos(), ph);
            advance(clamp.nanos());
            executedSteps += steps;
            return steps;
        }

        void advance(long nowNanos) {
            if (!started) {
                started = true;
                last = nowNanos;
                phase = 0L;
                return;
            }
            if (nowNanos < last) {
                return;
            }
            long delta = nowNanos - last;
            phase = ((delta % SECOND) * STEPS + phase) % SECOND;
            last = nowNanos;
        }

        static int stepsBetween(long from, long to, long phase) {
            if (to <= from) {
                return 0;
            }
            long delta = to - from;
            long sum = delta * STEPS + phase;
            return (int) (sum / SECOND);
        }
    }

    private static final class Result {
        int frames;
        int zeroStepFrames;
        long executedSteps;
        long droppedSteps;
        long wallNanos;
        long coreNanos;
        int ceilingFlips;
        List<Integer> ceilingAt = new ArrayList<>();
    }

    private static Result simulate(long[] frameNanos, int ceiling, String label) {
        Mirror m = new Mirror();
        Result r = new Result();
        long wall = 0;
        long frameId = 0;
        int prevCeiling = -1;
        for (int i = 0; i < frameNanos.length; i++) {
            wall += frameNanos[i];
            frameId++;
            int steps = m.frame(wall, frameId, ceiling);
            if (steps == 0) {
                r.zeroStepFrames++;
            }
            r.frames++;
            int eff = m.budget.effectiveCeiling();
            if (prevCeiling >= 0 && eff != prevCeiling) {
                r.ceilingFlips++;
            }
            prevCeiling = eff;
            if ((i & 255) == 0) {
                r.ceilingAt.add(eff == 0 ? ceiling : eff);
            }
        }
        r.executedSteps = m.executedSteps;
        r.droppedSteps = m.budget.droppedSteps();
        r.wallNanos = wall;
        r.coreNanos = m.started ? m.last : 0L;

        double wallSec = wall / (double) SECOND;
        double coreSec = r.coreNanos / (double) SECOND;
        double idealSteps = wallSec * STEPS;
        System.out.println(String.format(Locale.ROOT,
                "[BUDGET] %-22s frames=%d (%.0f fps) zeroStep=%d executed=%d ideal=%.0f dropped=%d "
                        + "coreTime=%.3fs wallTime=%.3fs lag=%.1fms (%.1f%%) ceilingFlips=%d",
                label, r.frames, r.frames / wallSec, r.zeroStepFrames, r.executedSteps, idealSteps,
                r.droppedSteps, coreSec, wallSec, (wallSec - coreSec) * 1000.0,
                (wallSec - coreSec) / wallSec * 100.0, r.ceilingFlips));
        System.out.println("[BUDGET]   ceiling samples: " + sample(r.ceilingAt, 24));
        return r;
    }

    private static String sample(List<Integer> values, int limit) {
        if (values.isEmpty()) {
            return "-";
        }
        int stride = Math.max(1, values.size() / limit);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i += stride) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(values.get(i));
        }
        return sb.toString();
    }

    private static long[] steady(int frames, long nanosPerFrame) {
        long[] out = new long[frames];
        java.util.Arrays.fill(out, nanosPerFrame);
        return out;
    }

    /** 稳定帧 + 偶发长帧：模拟日志 flush / GC / 区块重建。 */
    private static long[] jittery(int frames, long base, double spikeChance, long spikeMin, long spikeMax, long seed) {
        long[] out = steady(frames, base);
        Random rnd = new Random(seed);
        int spikes = 0;
        for (int i = 0; i < frames; i++) {
            if (rnd.nextDouble() < spikeChance) {
                out[i] = spikeMin + (long) (rnd.nextDouble() * (spikeMax - spikeMin));
                spikes++;
            }
        }
        System.out.println("[BUDGET]   injected " + spikes + " spikes into " + frames + " frames");
        return out;
    }

    @Test
    void jitterLosesAnimationTimeAndFlipsTheCeiling() {
        System.out.println("[BUDGET] ===== 稳定帧 =====");
        simulate(steady(6000, 3 * MS), 2, "steady 3ms (333fps)");
        simulate(steady(6000, 16 * MS), 2, "steady 16ms (62fps)");

        System.out.println("[BUDGET] ===== 带尖刺（每 100 帧一次 40-120ms 卡顿）=====");
        simulate(jittery(6000, 3 * MS, 0.01, 40 * MS, 120 * MS, 7L), 2, "3ms + 1% spikes");
        simulate(jittery(6000, 16 * MS, 0.01, 40 * MS, 120 * MS, 11L), 2, "16ms + 1% spikes");
        simulate(jittery(6000, 16 * MS, 0.02, 80 * MS, 250 * MS, 13L), 2, "16ms + 2% heavy spikes");

        System.out.println("[BUDGET] ===== 关掉预算（ceiling<=0）作为对照 =====");
        simulate(jittery(6000, 16 * MS, 0.02, 80 * MS, 250 * MS, 13L), 0, "same input, budget off");
    }
}
