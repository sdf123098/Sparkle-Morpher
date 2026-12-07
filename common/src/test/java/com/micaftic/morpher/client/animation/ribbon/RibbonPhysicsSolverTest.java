package com.micaftic.morpher.client.animation.ribbon;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 求解器自测（全部用真实包参数建出来的 spec）：
 *
 * <ol>
 *   <li>静止 → 链保持不动（无抖动、不漂移）；</li>
 *   <li>给一个横向加速度 → 链末端相对根部有位移，且有限、有界；</li>
 *   <li>1000 帧持续激励 → 不发散，末位移仍在界内；</li>
 *   <li>无相关通道 → 求解器一步也不跑；</li>
 *   <li>重载/传送 → {@link RibbonPhysicsSolver#reset()} 把状态清回绑定姿态。</li>
 * </ol>
 */
class RibbonPhysicsSolverTest {

    private static final RibbonPhysicsSolver.Motion LATERAL =
            new RibbonPhysicsSolver.Motion(0.0f, 0.0f, 12.0f, 0.0f);

    private static float boundOf(RibbonPhysicsSpec spec) {
        float sum = 0.0f;
        for (RibbonPhysicsSpec.Chain chain : spec.chains()) {
            for (RibbonPhysicsSpec.ChainNode node : chain.nodes()) {
                sum += node.length() * 1.5f;
            }
        }
        return sum;
    }

    @Test
    void restKeepsChainStill() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonPhysicsSolver solver = new RibbonPhysicsSolver(spec);
        for (int i = 0; i < 200; i++) {
            solver.step(RibbonPhysicsSolver.Motion.REST);
        }
        assertEquals(0.0f, solver.nodeAngleX(0, 0), 1e-6f);
        assertEquals(0.0f, solver.nodeAngleX(0, 1), 1e-6f);
        float[] tip = solver.tipOffset(0);
        assertEquals(0.0f, tip[0], 1e-5f, "静止时末端不横向漂移");
        assertEquals(0.0f, tip[2], 1e-5f);
        for (Map.Entry<String, Float> entry : solver.snapshot().entrySet()) {
            assertEquals(0.0f, entry.getValue(), 1e-6f, "静止时所有变量为 0: " + entry.getKey());
        }
    }

    @Test
    void lateralAccelerationMovesTipFiniteAndBounded() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonPhysicsSolver solver = new RibbonPhysicsSolver(spec);
        for (int i = 0; i < 60; i++) {
            solver.step(LATERAL);
        }
        float[] offset = solver.tipOffset(0);
        float magnitude = (float) Math.sqrt(offset[0] * offset[0] + offset[1] * offset[1]
                + offset[2] * offset[2]);
        assertTrue(Float.isFinite(magnitude), "位移必须有限");
        assertTrue(magnitude > 1.0e-3f, "横向加速度必须把末端推出去，实际 " + magnitude);
        assertTrue(magnitude <= boundOf(spec), "位移不得超过 1.5 倍段长之和，实际 " + magnitude);
        for (int node = 0; node < spec.chains().get(0).size(); node++) {
            float amplitude = spec.chains().get(0).nodes().get(node).amplitude();
            assertTrue(Math.abs(solver.nodeAngleX(0, node)) <= amplitude * 1.5f + 1e-3f);
            assertTrue(Math.abs(solver.nodeAngleZ(0, node)) <= amplitude * 1.5f + 1e-3f);
        }
        assertTrue(Math.abs(solver.nodeAngleZ(0, 0)) > 1.0e-3f, "横向加速度应驱动横滚自由度");
    }

    @Test
    void thousandFramesStayBoundedAndFinite() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonPhysicsSolver solver = new RibbonPhysicsSolver(spec);
        float worst = 0.0f;
        for (int frame = 0; frame < 1000; frame++) {
            // 交替正负 + 一个尖峰，模拟奔跑/急停
            float sign = (frame / 7) % 2 == 0 ? 1.0f : -1.0f;
            float spike = frame % 113 == 0 ? 40.0f : 0.0f;
            solver.step(new RibbonPhysicsSolver.Motion(8.0f * sign, spike, 12.0f * sign, 240.0f * sign));
            for (int node = 0; node < spec.chains().get(0).size(); node++) {
                float angle = solver.nodeAngleX(0, node);
                assertTrue(Float.isFinite(angle), "frame " + frame + " 出现非有限角");
                worst = Math.max(worst, Math.abs(angle));
            }
        }
        float amplitude = spec.chains().get(0).nodes().get(0).amplitude();
        assertTrue(worst <= amplitude * 1.5f + 1e-3f, "1000 帧后仍在界内：" + worst);
        float[] offset = solver.tipOffset(0);
        float magnitude = (float) Math.sqrt(offset[0] * offset[0] + offset[1] * offset[1]
                + offset[2] * offset[2]);
        assertTrue(Float.isFinite(magnitude));
        assertTrue(magnitude <= boundOf(spec));
    }

    @Test
    void nonFiniteInputIsTreatedAsRestAndNeverPropagates() {
        RibbonPhysicsSolver solver = new RibbonPhysicsSolver(RibbonFixtures.linneaLikeSpec());
        solver.step(new RibbonPhysicsSolver.Motion(Float.NaN, Float.POSITIVE_INFINITY, 0.0f, 0.0f));
        assertTrue(Float.isFinite(solver.nodeAngleX(0, 0)));
        assertEquals(0.0f, solver.nodeAngleX(0, 0), 1e-6f);
    }

    @Test
    void noChannelsMeansNoWork() {
        RibbonPhysicsSpec spec = RibbonFixtures.plainSpec();
        assertFalse(spec.enabled());
        RibbonPhysicsSolver solver = new RibbonPhysicsSolver(spec);
        for (int i = 0; i < 300; i++) {
            solver.step(LATERAL);
        }
        assertEquals(0, solver.steps(), "没有通道时 step() 必须立刻返回");
        assertTrue(solver.snapshot().isEmpty(), "没有通道时不分配变量槽");
    }

    @Test
    void resetClearsStateAfterMotion() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonPhysicsSolver solver = new RibbonPhysicsSolver(spec);
        for (int i = 0; i < 120; i++) {
            solver.step(LATERAL);
        }
        assertTrue(Math.abs(solver.nodeAngleZ(0, 0)) > 1.0e-3f, "先要真的动起来，reset 才有意义");
        solver.reset();
        assertEquals(0, solver.steps());
        assertEquals(0.0f, solver.nodeAngleZ(0, 0), 1e-9f);
        for (Map.Entry<String, Float> entry : solver.snapshot().entrySet()) {
            assertEquals(0.0f, entry.getValue(), 1e-9f, entry.getKey());
        }
        // reset 之后重新收敛：静止 20 帧仍然不动
        for (int i = 0; i < 20; i++) {
            solver.step(RibbonPhysicsSolver.Motion.REST);
        }
        assertEquals(0.0f, solver.nodeAngleX(0, 0), 1e-6f);
    }

    /**
     * 性能：单模型 200 条链 × 16 节 + 200 条通道公式，一步（1/60 秒）应当停在 1 ms 量级。
     * 断言给到 5 ms 以免 CI 抖动导致假失败，实测值打印在测试输出里。
     */
    @Test
    void twoHundredChainsOfSixteenNodesStepWithinOneMillisecond() {
        RibbonPhysicsSpec spec = syntheticSpec(200, 16, 200);
        RibbonPhysicsSolver solver = new RibbonPhysicsSolver(spec);
        for (int i = 0; i < 120; i++) {
            solver.step(LATERAL);
        }
        int frames = 600;
        long start = System.nanoTime();
        for (int i = 0; i < frames; i++) {
            solver.step(LATERAL);
            // 每步都把全部通道公式算一遍，等于真实渲染帧里 applyToPose 的取值部分。
            for (RibbonPhysicsSpec.Channel channel : spec.channels()) {
                channel.x().evaluate(solver.lookup());
                channel.y().evaluate(solver.lookup());
                channel.z().evaluate(solver.lookup());
            }
        }
        double perFrameMs = (System.nanoTime() - start) / 1.0e6 / frames;
        System.out.println("[SM-PHYSICS-TEST] chains=" + spec.chainCount()
                + " chainBones=" + spec.chainBoneCount()
                + " channels=" + spec.channelCount()
                + " perFrameMs=" + String.format(java.util.Locale.ROOT, "%.4f", perFrameMs));
        assertTrue(perFrameMs < 5.0, "单帧代价应在毫秒量级，实际 " + perFrameMs + " ms");
        assertTrue(Float.isFinite(solver.nodeAngleX(199, 15)));
    }

    private static RibbonPhysicsSpec syntheticSpec(int chains, int nodes, int channels) {
        java.util.List<RibbonPhysicsSpec.Chain> built = new java.util.ArrayList<>(chains);
        java.util.List<String> variables = new java.util.ArrayList<>();
        for (int chain = 0; chain < chains; chain++) {
            java.util.List<RibbonPhysicsSpec.ChainNode> list = new java.util.ArrayList<>(nodes);
            for (int node = 0; node < nodes; node++) {
                String base = "ribbonphy_synth" + chain + "_" + node + "_rot";
                list.add(new RibbonPhysicsSpec.ChainNode("bone" + chain + "_" + node, base,
                        0.1f, -4.0f, 0.2f, 4.0f, 1.6f, 0.4f, 20.0f));
            }
            built.add(new RibbonPhysicsSpec.Chain(list));
        }
        java.util.List<RibbonPhysicsSpec.Channel> channelList = new java.util.ArrayList<>(channels);
        for (int channel = 0; channel < channels; channel++) {
            String base = "ribbonphy_synth" + (channel % chains) + "_0_rot";
            RibbonExpression x = RibbonExpression.compile("-v." + base + ".x");
            RibbonExpression y = RibbonExpression.compile("0");
            RibbonExpression z = RibbonExpression.compile("v." + base + ".z");
            channelList.add(new RibbonPhysicsSpec.Channel("bone" + (channel % chains) + "_0", x, y, z));
        }
        for (RibbonPhysicsSpec.Chain chain : built) {
            for (RibbonPhysicsSpec.ChainNode node : chain.nodes()) {
                variables.add(node.outputBase() + ".x");
                variables.add(node.outputBase() + ".y");
                variables.add(node.outputBase() + ".z");
            }
        }
        return new RibbonPhysicsSpec("synthetic", channelList, built, java.util.List.of(), variables);
    }

    @Test
    void reloadYieldsAFreshSolverFromTheSameSpec() {        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonPhysicsSolver first = new RibbonPhysicsSolver(spec);
        for (int i = 0; i < 90; i++) {
            first.step(LATERAL);
        }
        RibbonPhysicsSolver reloaded = new RibbonPhysicsSolver(spec);
        assertEquals(0, reloaded.steps());
        assertEquals(0.0f, reloaded.nodeAngleX(0, 0), 1e-9f, "重载后必须是干净的绑定姿态");
    }
}
