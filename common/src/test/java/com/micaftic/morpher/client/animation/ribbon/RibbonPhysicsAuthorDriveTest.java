package com.micaftic.morpher.client.animation.ribbon;

import dev.spm.core.scene.MolangValue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「作者自己在算 → 宿主让位」状态机自测。
 *
 * <p>覆盖交付要求的五条：</p>
 * <ol>
 *   <li>作者变量恒零 → 宿主照旧输出（状态 host、零事件）；</li>
 *   <li>作者变量非零 3 步 → 宿主停写、状态 authored；</li>
 *   <li>作者变量回零 30 步 → 宿主接回并重新 settle（先输出 0 再收敛，不突变）；</li>
 *   <li>状态切换只报一次（注入 recorder 计数，不解析日志文本）；</li>
 *   <li>200 通道检测开销 &lt; 0.1 ms/步（打印实测值）。</li>
 * </ol>
 *
 * <p>用的是 {@code RibbonFixtures} 里那份逐字裁剪自莉奈娅包的 spec，通道公式与变量名都是真实的。</p>
 */
class RibbonPhysicsAuthorDriveTest {

    private static final RibbonPhysicsSolver.Motion LATERAL =
            new RibbonPhysicsSolver.Motion(0.0f, 0.0f, 12.0f, 0.0f);

    // ── 1. 作者没在算：宿主照旧输出 ─────────────────────────────────────

    @Test
    void hostKeepsDrivingWhileAuthorVariablesStayZero() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonAuthorDrive drive = new RibbonAuthorDrive(spec);
        List<String> events = new ArrayList<>();
        drive.listener((channel, bone, authored) -> events.add(bone + "=" + authored));

        // 作者脚本写的是精确 0（时间线在跑但静止），内核表里有 key 但没有运动。
        Map<String, MolangValue> live = new HashMap<>();
        live.put("ribbonphy_leftmahua_rot.x", MolangValue.number(0.0));
        live.put("ribbonphy_leftmahua_rot.y", MolangValue.number(0.0));
        live.put("ribbonphy_leftmahua_rot.z", MolangValue.number(0.0));
        live.put("l1_p0", MolangValue.number(0.0));
        for (int step = 0; step < 120; step++) {
            drive.observe(live);
        }
        assertEquals(0, drive.authoredCount(), "作者输出恒零时宿主不得让位");
        assertTrue(events.isEmpty(), "没有切换就不该有事件：" + events);
        for (int channel = 0; channel < drive.channelCount(); channel++) {
            assertFalse(drive.authoredByModel(channel), "通道 " + drive.bone(channel) + " 仍应由宿主驱动");
        }

        // 宿主这条路还是活的：同样的 spec 求解器在横向加速度下确实输出非零增量。
        RibbonPhysicsSolver solver = new RibbonPhysicsSolver(spec);
        for (int step = 0; step < 60; step++) {
            solver.step(LATERAL);
        }
        assertNotEquals(0.0f, valueOf(solver, "ribbonphy_leftmahua_rot.z"), 1e-6f,
                "宿主照旧要输出非零角位移（横向加速度驱动横滚自由度）");
    }

    @Test
    void missingVariableTableAlsoKeepsHostDriving() {
        RibbonAuthorDrive drive = new RibbonAuthorDrive(RibbonFixtures.linneaLikeSpec());
        for (int step = 0; step < 200; step++) {
            drive.observe(null);
        }
        assertEquals(0, drive.authoredCount(), "拿不到变量表时按「作者没在算」处理");
    }

    // ── 2. 作者非零 3 步：宿主停写 ─────────────────────────────────────

    @Test
    void authorValuesTakeOverAfterThreeSteps() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonAuthorDrive drive = new RibbonAuthorDrive(spec);
        int mahua = channelOf(spec, "LeftMahua");
        List<String> events = new ArrayList<>();
        drive.listener((channel, bone, authored) -> events.add(bone + "=" + authored));

        Map<String, MolangValue> live = Map.of(
                "ribbonphy_leftmahua_rot.x", MolangValue.number(9.5),
                "ribbonphy_leftmahua_rot.y", MolangValue.number(0.0),
                "ribbonphy_leftmahua_rot.z", MolangValue.number(-4.0));

        drive.observe(live);
        assertFalse(drive.authoredByModel(mahua), "第 1 步还不够（抗孤立写）");
        drive.observe(live);
        assertFalse(drive.authoredByModel(mahua), "第 2 步还不够");
        drive.observe(live);
        assertTrue(drive.authoredByModel(mahua), "连续 3 步非零后交还作者");
        assertEquals(1, drive.authoredCount());
        assertEquals(List.of("LeftMahua=true"), events, "切换只报一次");

        // 作者的通道公式读的是自己的变量，宿主不再叠加：LeftMahua2 的作者值没动，仍由宿主算。
        int mahua2 = channelOf(spec, "LeftMahua2");
        assertFalse(drive.authoredByModel(mahua2), "没被作者驱动的通道不受影响");
    }

    @Test
    void singleFrameBlipDoesNotHandOver() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonAuthorDrive drive = new RibbonAuthorDrive(spec);
        int mahua = channelOf(spec, "LeftMahua");
        Map<String, MolangValue> blip = Map.of("ribbonphy_leftmahua_rot.x", MolangValue.number(3.0));
        Map<String, MolangValue> zero = Map.of("ribbonphy_leftmahua_rot.x", MolangValue.number(0.0));
        drive.observe(blip);
        drive.observe(zero);
        drive.observe(blip);
        assertFalse(drive.authoredByModel(mahua), "非连续的孤立写不能夺走控制权");
    }

    // ── 3. 作者回零 30 步：接回并 settle ────────────────────────────────

    @Test
    void authoredChannelReturnsToHostAfterThirtyIdleStepsAndSettles() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonPhysicsSolver solver = new RibbonPhysicsSolver(spec);
        RibbonAuthorDrive drive = new RibbonAuthorDrive(spec);
        int mahua = channelOf(spec, "LeftMahua");
        String[] mahuaVariables = drive.variablesOf(mahua).clone();
        int[] resumes = {0};
        // 与 RibbonPhysicsRuntime 的接线一致：接回时先 resettle 再继续积分。
        drive.listener((channel, bone, authored) -> {
            if (!authored) {
                resumes[0]++;
                solver.resettle(bone, drive.variablesOf(channel));
            }
        });

        for (int step = 0; step < 90; step++) {
            solver.step(LATERAL);
        }
        Map<String, MolangValue> driven = Map.of(
                "ribbonphy_leftmahua_rot.x", MolangValue.number(11.0),
                "ribbonphy_leftmahua_rot.z", MolangValue.number(6.0));
        for (int step = 0; step < 3; step++) {
            drive.observe(driven);
        }
        assertTrue(drive.authoredByModel(mahua), "先确认已让位");

        // 作者停手：值恒零（时间线结束 / 切到没有物理的 clip）。
        Map<String, MolangValue> idle = Map.of("ribbonphy_leftmahua_rot.x", MolangValue.number(0.0));
        for (int step = 0; step < RibbonAuthorDrive.IDLE_STEPS - 1; step++) {
            drive.observe(idle);
        }
        assertTrue(drive.authoredByModel(mahua), "回零不足 30 步时不抢回控制权");
        assertEquals(0, resumes[0]);

        drive.observe(idle);
        assertFalse(drive.authoredByModel(mahua), "回零满 30 步后宿主接回");
        assertEquals(1, resumes[0], "接回只报一次");

        // settle：接回后前 SETTLE_STEPS 步输出仍然 0（不突变），之后重新收敛到非零。
        for (int step = 0; step < RibbonPhysicsSolver.SETTLE_STEPS; step++) {
            solver.step(LATERAL);
            for (String variable : mahuaVariables) {
                assertEquals(0.0f, valueOf(solver, variable), 1e-9f,
                        "settle 期间 " + variable + " 必须保持 0");
            }
        }
        for (int step = 0; step < 60; step++) {
            solver.step(LATERAL);
        }
        assertEquals(0.0f, valueOf(solver, "ribbonphy_leftmahua_rot.y"), 1e-9f, "y 通道恒 0");
        assertNotEquals(0.0f, valueOf(solver, "ribbonphy_leftmahua_rot.z"), 1e-6f,
                "settle 之后要真的接回运动");
    }

    @Test
    void nonZeroConstantKeepsTheAuthorInControl() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonAuthorDrive drive = new RibbonAuthorDrive(spec);
        int mahua = channelOf(spec, "LeftMahua");
        Map<String, MolangValue> constant = Map.of("ribbonphy_leftmahua_rot.x", MolangValue.number(7.0));
        for (int step = 0; step < 300; step++) {
            drive.observe(constant);
        }
        assertTrue(drive.authoredByModel(mahua),
                "作者把非零常量留在表里说明它仍在管这条通道，宿主不得叠加");
    }

    // ── 4. 切换只报一次 ────────────────────────────────────────────────

    @Test
    void eachSwitchReportsExactlyOnce() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonAuthorDrive drive = new RibbonAuthorDrive(spec);
        List<String> events = new ArrayList<>();
        drive.listener((channel, bone, authored) -> events.add(bone + (authored ? "=authored" : "=host")));

        Map<String, MolangValue> moving = Map.of(
                "ribbonphy_leftmahua_rot.x", MolangValue.number(5.0),
                "ribbonphy_leftmahua_rot.z", MolangValue.number(-3.0));
        Map<String, MolangValue> idle = Map.of("ribbonphy_leftmahua_rot.x", MolangValue.number(0.0));

        for (int step = 0; step < 300; step++) {
            drive.observe(moving);
        }
        assertEquals(List.of("LeftMahua=authored"), events, "稳定在 authored 时不得重复报");

        for (int step = 0; step < 300; step++) {
            drive.observe(idle);
        }
        assertEquals(2, events.size(), "接回再报一次，整个过程中只有两条：" + events);
        assertEquals("LeftMahua=host", events.get(1));
        for (int step = 0; step < 300; step++) {
            drive.observe(idle);
        }
        assertEquals(2, events.size(), "稳定在 host 时也不得重复报：" + events);
    }

    // ── 变量映射 ────────────────────────────────────────────────────────

    @Test
    void channelVariablesCoverOnlySolverOwnOutputs() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        RibbonAuthorDrive drive = new RibbonAuthorDrive(spec);
        assertArrayEquals(
                new String[]{"ribbonphy_leftmahua_rot.x", "ribbonphy_leftmahua_rot.y",
                        "ribbonphy_leftmahua_rot.z"},
                drive.variablesOf(channelOf(spec, "LeftMahua")),
                "丝带通道依赖自己的三个输出分量");
        assertArrayEquals(
                new String[]{"l1_p0", "l2_p0", "l3_p0"},
                drive.variablesOf(channelOf(spec, "BagA")),
                "弹簧驱动通道依赖弹簧族输出");
        assertArrayEquals(
                new String[]{"lh1_p1", "ll1_p1"},
                drive.variablesOf(channelOf(spec, "LeftBraids2")),
                "LH/LL 族的输出也要认");
    }

    // ── 5. 开销 ────────────────────────────────────────────────────────

    /**
     * 200 通道 × 3 变量：每步 600 次 {@code Map.get} + 比较。要求 &lt; 0.1 ms/步；
     * 断言宽松到 0.1 ms（真值打印出来），CI 抖动下也不会假失败。
     */
    @Test
    void twoHundredChannelsStayUnderOneTenthMillisecondPerStep() {
        RibbonPhysicsSpec spec = syntheticSpec(200);
        RibbonAuthorDrive drive = new RibbonAuthorDrive(spec);
        Map<String, MolangValue> live = new HashMap<>(1024);
        for (int channel = 0; channel < 200; channel++) {
            String base = "ribbonphy_auth_" + channel + "_rot";
            live.put(base + ".x", MolangValue.number(1.0 + channel));
            live.put(base + ".y", MolangValue.number(0.5));
            live.put(base + ".z", MolangValue.number(-0.25 - channel));
        }
        for (int step = 0; step < 200; step++) {
            drive.observe(live);
        }
        int steps = 600;
        long start = System.nanoTime();
        for (int step = 0; step < steps; step++) {
            drive.observe(live);
        }
        double perStepMs = (System.nanoTime() - start) / 1.0e6 / steps;
        System.out.println("[SM-PHYSICS-TEST] authorDrive channels=200 variables=" + live.size()
                + " perStepMs=" + String.format(Locale.ROOT, "%.5f", perStepMs));
        assertEquals(200, drive.authoredCount(), "200 条通道都该被判定为作者驱动");
        assertTrue(perStepMs < 0.1, "单步检测开销应远低于 0.1 ms，实际 " + perStepMs + " ms");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static int channelOf(RibbonPhysicsSpec spec, String bone) {
        for (int channel = 0; channel < spec.channels().size(); channel++) {
            if (spec.channels().get(channel).bone().equals(bone)) {
                return channel;
            }
        }
        throw new IllegalStateException("spec 里没有骨骼通道 " + bone);
    }

    /** 求解器变量表取值（键必须存在，免得 null 被当 0 蒙混过关）。 */
    private static float valueOf(RibbonPhysicsSolver solver, String variable) {
        Float value = solver.snapshot().get(variable);
        assertNotNull(value, "求解器变量表里没有 " + variable);
        return value;
    }

    /** 200 条通道，每条依赖自己的 {@code ribbonphy_auth_<n>_rot.{x,y,z}}。 */
    private static RibbonPhysicsSpec syntheticSpec(int count) {
        List<RibbonPhysicsSpec.Chain> chains = new ArrayList<>(count);
        List<RibbonPhysicsSpec.Channel> channels = new ArrayList<>(count);
        List<String> variables = new ArrayList<>(count * 3);
        for (int i = 0; i < count; i++) {
            String base = "ribbonphy_auth_" + i + "_rot";
            String bone = "bone" + i;
            chains.add(new RibbonPhysicsSpec.Chain(List.of(new RibbonPhysicsSpec.ChainNode(
                    bone, base, 0.1f, -4.0f, 0.2f, 4.0f, 2.0f, 0.5f, 20.0f))));
            channels.add(new RibbonPhysicsSpec.Channel(bone,
                    RibbonExpression.compile("-v." + base + ".x"),
                    RibbonExpression.compile("v." + base + ".y"),
                    RibbonExpression.compile("v." + base + ".z")));
            variables.add(base + ".x");
            variables.add(base + ".y");
            variables.add(base + ".z");
        }
        return new RibbonPhysicsSpec("synthetic-author", channels, chains, List.of(), variables);
    }
}
