package com.micaftic.morpher.client.core;

import com.micaftic.morpher.client.animation.molang.AnimationProgramAnalyzer;
import com.micaftic.morpher.client.animation.molang.PhysicsManager;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.MissingBoneChannelReport;
import com.micaftic.morpher.resource.bundle.AnimationMapper;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.Skeleton;
import dev.spm.core.scene.MolangBindings;
import dev.spm.core.scene.MolangValue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 覆盖 2026-12-07 莉奈娅「解码成功但永远停在绑定姿态」四条修复的单元测试。
 *
 * <p>每一条对应一个可独立失败的行为，不依赖 Minecraft 运行时（不构造 Entity / 不加载日志实现）：</p>
 * <ol>
 *   <li>{@code query.mod.ysm.first_order} / {@code second_order} 绑定后真的求值，非法参数按
 *       {@code missing} 降级；</li>
 *   <li>控制器状态里的空名 clip 项被跳过，真实 clip 仍然保留；</li>
 *   <li>指向骨架不存在骨骼的通道被统计成一条模型级报告，且去重；</li>
 *   <li>装配期预扫描把字面量参数的调用点变成可直接命中的 {@code MolangBindings.Call}。</li>
 * </ol>
 */
class HostAnimationBindingFixesTest {

    // ------------------------------------------------------------ 1. namespaced physics bindings

    /** 一个 second_order 采样必须真的走 PhysicsManager，而不是恒 0 / 恒 missing。 */
    @Test
    void namespacedSecondOrderSamplesThroughPhysicsManager() {
        HostMolangBindings.FrameCallCache cache = new HostMolangBindings.FrameCallCache(null);
        PhysicsManager physics = new PhysicsManager();
        cache.bindPhysics(physics);
        physics.updateSimulation(0.0, true);

        MolangBindings.Call call = call("query.mod.ysm.second_order",
                MolangValue.text("眼睛yaw"), MolangValue.number(0.0),
                MolangValue.number(1.0), MolangValue.number(0.8), MolangValue.number(0.0));

        // First sample seeds the filter with no motion, then a 60 input must be tracked-but-damped.
        MolangValue first = HostMolangBindings.resolveNamespacedPhysics(call, cache, true);
        assertTrue(Double.isFinite(first.number()), "second_order must resolve to a number, not missing");
        assertEquals(0.0, first.number(), 1e-9);

        MolangBindings.Call step = call("query.mod.ysm.second_order",
                MolangValue.text("眼睛yaw"), MolangValue.number(60.0),
                MolangValue.number(1.0), MolangValue.number(0.8), MolangValue.number(0.0));
        double sampled = 0.0;
        // A second-order filter emits the *previous* simulation value, so it needs a couple of steps
        // before the input becomes visible; that lag is exactly the effect the pack asks for.
        for (int i = 1; i <= 3; i++) {
            physics.updateSimulation(i / 60.0, false);
            sampled = HostMolangBindings.resolveNamespacedPhysics(step, cache, true).number();
        }
        assertTrue(sampled > 0.0 && sampled < 60.0,
                "a second-order filter must lag its input, got " + sampled);
    }

    /** first_order 与 second_order 用同一族参数语义，非法参数降级成 missing 而不是抛异常。 */
    @Test
    void namespacedFirstOrderResolvesAndDegradesOnBadArguments() {
        HostMolangBindings.FrameCallCache cache = new HostMolangBindings.FrameCallCache(null);
        PhysicsManager physics = new PhysicsManager();
        cache.bindPhysics(physics);
        physics.updateSimulation(0.0, true);

        MolangValue ok = HostMolangBindings.resolveNamespacedPhysics(
                call("query.mod.ysm.first_order",
                        MolangValue.text("尾巴"), MolangValue.number(12.0), MolangValue.number(0.5)),
                cache, false);
        assertTrue(Double.isFinite(ok.number()));

        // No identity / too few arguments degrade to missing instead of throwing.
        assertEquals(MolangValue.missing(), HostMolangBindings.resolveNamespacedPhysics(
                call("query.mod.ysm.first_order", MolangValue.number(1.0), MolangValue.number(2.0)),
                cache, false));
        assertEquals(MolangValue.missing(), HostMolangBindings.resolveNamespacedPhysics(
                call("query.mod.ysm.second_order",
                        MolangValue.text("眼睛yaw"), MolangValue.number(1.0), MolangValue.number(1.0)),
                cache, true));
        assertEquals(MolangValue.missing(), HostMolangBindings.resolveNamespacedPhysics(
                call("query.mod.ysm.second_order",
                        MolangValue.text("  "), MolangValue.number(1.0),
                        MolangValue.number(1.0), MolangValue.number(0.8), MolangValue.number(0.0)),
                cache, true));
        // An upstream value that is itself missing (unbound query) reads as 0 like every other
        // missing MolangValue, so the filter simply does not move instead of poisoning the frame.
        HostMolangBindings.FrameCallCache fresh = new HostMolangBindings.FrameCallCache(null);
        PhysicsManager isolated = new PhysicsManager();
        fresh.bindPhysics(isolated);
        isolated.updateSimulation(0.0, true);
        assertEquals(0.0, HostMolangBindings.resolveNamespacedPhysics(
                call("query.mod.ysm.first_order",
                        MolangValue.text("尾巴2"), MolangValue.missing(), MolangValue.number(1.0)),
                fresh, false).number(), 1e-9);
    }

    /** 没有物理域时（GUI / watch 脚本）：透明降级成输入直通，绝不返回 missing 把整帧打掉。 */
    @Test
    void namespacedPhysicsWithoutDomainPassesInputThrough() {
        MolangValue value = HostMolangBindings.resolveNamespacedPhysics(
                call("query.mod.ysm.first_order",
                        MolangValue.text("尾巴"), MolangValue.number(7.5), MolangValue.number(0.5)),
                null, false);
        assertEquals(7.5, value.number(), 1e-9);
    }

    // ------------------------------------------------------------ 2. blank controller clip entries

    @Test
    void blankControllerClipNamesAreSkipped() {
        RawYsmModel.RawControllerState state = new RawYsmModel.RawControllerState();
        state.name = "default";
        state.animations.add(entry("parallel0", ""));
        state.animations.add(entry("", ""));
        state.animations.add(entry("   ", ""));
        state.animations.add(entry("shiping", "q.life_time"));

        RawYsmModel.RawAnimationController controller = new RawYsmModel.RawAnimationController();
        controller.animationName = "player.parallel_0";
        controller.initialState = "default";
        controller.states.add(state);

        Map<String, HostAnimationAssets.ControllerSpec> specs =
                AnimationMapper.buildControllers(Map.of(controller.animationName, controller), false);
        HostAnimationAssets.ControllerSpec spec = specs.get("player.parallel_0");
        assertNotNull(spec);

        List<String> names = new ArrayList<>();
        for (HostAnimationAssets.BlendEntry blend : spec.states().get("default").animations()) {
            names.add(blend.animationName());
        }
        assertEquals(List.of("parallel0", "shiping"), names,
                "blank clip names must not become pose entries that resolve to the empty pose");
        assertNotNull(spec.states().get("default").animations().get(1).weight(),
                "the surviving entry keeps its authored blend weight");
    }

    // ------------------------------------------------------------ 3. missing skeleton bone channels

    @Test
    void missingBoneChannelsAreCountedOncePerModel() {
        HostAnimationAssets.clearMissingBoneChannelReports();
        try {
            Skeleton skeleton = new Skeleton(List.of("Root", "LeftArm"), new int[]{-1, 0}, new float[6]);
            Map<String, ClipSpec> clips = new LinkedHashMap<>();
            clips.put("walk", clip("walk",
                    bone("LeftArm", 2, true),
                    bone("clothe", 4, true),
                    bone("long_h1", 3, true),
                    bone("Root", 1, false)));

            MissingBoneChannelReport report =
                    HostAnimationAssets.reportMissingBoneChannels("ysm:linnea", clips, skeleton);
            assertNotNull(report, "channels on bones the skeleton does not have must be reported");
            assertEquals(2, report.channels(), "clothe + long_h1 each carry a rotation channel");
            assertEquals(2, report.rotationChannels());
            assertEquals("walk", report.firstClip());
            assertEquals("clothe", report.firstBone());
            assertEquals(2, report.bones().size());
            assertSame(report, HostAnimationAssets.missingBoneChannels("ysm:linnea"));

            // Same model + same totals again: the statistic is recomputed but the WARN is not repeated.
            HostAnimationAssets.reportMissingBoneChannels("ysm:linnea", clips, skeleton);
            assertEquals(1, HostAnimationAssets.reportedMissingBoneChannelModels(),
                    "one WARN per model, not per clip compile");

            // A model whose channels all resolve reports nothing at all.
            Map<String, ClipSpec> healthy = new LinkedHashMap<>();
            healthy.put("walk", clip("walk", bone("LeftArm", 2, true)));
            assertNull(HostAnimationAssets.reportMissingBoneChannels("ysm:healthy", healthy, skeleton));
            assertNull(HostAnimationAssets.missingBoneChannels("ysm:healthy"));
        } finally {
            HostAnimationAssets.clearMissingBoneChannelReports();
        }
    }

    // ------------------------------------------------------------ 4. assembly-time call prefetch

    /**
     * 预扫描必须把「参数全是字面量」的调用点变成与运行时完全一致的 {@code MolangBindings.Call}
     * （名字 + 已求值参数 + occurrence=-1 + controllerScope），这样第一帧就不用靠全帧重算去发现。
     */
    @Test
    void prefetchProducesExactCallsForLiteralSites() {
        HostMolangScript script = HostMolangScript.compile(
                "v.a=ysm.bone_pivot_abs('ribbonphy_all_Coll_a').x;"
                        + "v.b=query.position_delta(2)*2;"
                        + "v.c=ctrl.hold('main_hand');");

        List<MolangBindings.Call> calls = AnimationProgramAnalyzer.literalCalls(script, "player.parallel_0");
        Set<String> names = new LinkedHashSet<>();
        for (MolangBindings.Call call : calls) {
            names.add(call.name() + "/" + call.controllerScope());
            assertEquals(-1L, call.occurrence(), "core stamps occurrence=-1 for every host call");
        }
        assertTrue(names.contains("ysm.bone_pivot_abs/player.parallel_0"), names.toString());
        assertTrue(names.contains("query.position_delta/player.parallel_0"), names.toString());
        assertTrue(names.contains("ctrl.hold/player.parallel_0"), names.toString());

        MolangBindings.Call pivot = null;
        for (MolangBindings.Call call : calls) {
            if ("ysm.bone_pivot_abs".equals(call.name())) {
                pivot = call;
            }
        }
        assertNotNull(pivot);
        assertEquals(List.of(MolangValue.text("ribbonphy_all_Coll_a")), pivot.arguments(),
                "arguments must be the evaluated literals, not the source text");
    }

    /**
     * 只有字面量参数的调用点可以被预测：参数里带 q./v. 的站点必须被跳过，否则预扫描会塞进
     * 一堆永远命不中的死条目（那是纯成本、零收益）。
     */
    @Test
    void prefetchSkipsDynamicArgumentsAndCoreNativeCalls() {
        HostMolangScript dynamic = HostMolangScript.compile(
                "v.a=query.mod.ysm.second_order('眼睛yaw', q.head_yaw/180, 1, 0.8, 0);");
        assertTrue(AnimationProgramAnalyzer.literalCalls(dynamic, "").isEmpty(),
                "a call with a dynamic argument cannot be pre-bound");

        // ysm.second_order / ysm.first_order are integrated by spm-core itself and never reach the
        // host binding map, so prefetching them would only add per-frame work.
        HostMolangScript nativeCall = HostMolangScript.compile("v.a=ysm.second_order('spring', 1, 1, 0.5, 0);");
        assertTrue(AnimationProgramAnalyzer.literalCalls(nativeCall, "").isEmpty());

        HostMolangScript literal = HostMolangScript.compile("v.a=query.mod.ysm.second_order('spring', 4, 1, 0.8, 0);");
        List<MolangBindings.Call> calls = AnimationProgramAnalyzer.literalCalls(literal, "");
        assertEquals(1, calls.size(), "the namespaced spelling is a host call and must be prefetched");
        assertEquals("query.mod.ysm.second_order", calls.getFirst().name());
        assertEquals(5, calls.getFirst().arguments().size());
    }

    /** 一个真实的包体片段：莉奈娅丝带求解器的多语句 timeline 也必须能被预扫描解析出来。 */
    @Test
    void prefetchWalksCompoundTimelineStatements() {
        HostMolangScript script = HostMolangScript.compile(
                "(v.init<3)?{(v.r=(!(v.riding)?(q.body_y_rotation):(q.eye_target_y_rotation)));"
                        + "(v.d.x_all=(query.position_delta(2)*math.sin(v.r)+query.position_delta(0)*math.cos(v.r)));"
                        + "(v.Col_a.x=-ysm.bone_pivot_abs('ribbonphy_all_Coll_a').x);};");
        Set<String> names = new LinkedHashSet<>();
        for (MolangBindings.Call call : AnimationProgramAnalyzer.literalCalls(script, "player.parallel_0")) {
            names.add(call.name());
        }
        assertTrue(names.contains("query.position_delta"), names.toString());
        assertTrue(names.contains("ysm.bone_pivot_abs"), names.toString());
        assertFalse(names.contains("math.sin"), "math.* is not a host call");
    }

    // ------------------------------------------------------------ 5. debug_output & has_any_curios

    /**
     * 希瞳-和服_v1.0.4 previously dropped frames after 8 retries on {@code query.debug_output} and
     * {@code ysm.has_any_curios}. Both (plus the {@code query.mod.ysm.*} spelling) must be served
     * through dynamic providers and resolve to concrete non-missing values ({@code 0.0}).
     */
    @Test
    void debugOutputAndCuriosQueriesResolveWithoutMissing() {
        for (String name : new String[]{
                "query.debug_output",
                "ysm.has_any_curios",
                "query.mod.ysm.has_any_curios"}) {
            assertTrue(HostMolangBindings.isDynamicHostCall(name),
                    name + " must be registered as a dynamic host call so it cannot trigger 8-attempt drops");
            MolangValue value = HostMolangBindings.resolveNoOpHostCall(name);
            assertNotEquals(MolangValue.missing(), value, name + " must not resolve to missing");
            assertEquals(0.0, value.number(), 1e-9, name + " must resolve to 0.0 (no-op / false)");
        }
    }

    // ------------------------------------------------------------ helpers

    private static MolangBindings.Call call(String name, MolangValue... arguments) {
        return new MolangBindings.Call(name, List.of(arguments), -1L, "");
    }

    private static Map.Entry<String, String> entry(String key, String value) {
        return Map.entry(key, value);
    }

    private static RawYsmModel.RawBoneAnimation bone(String name, int keyframes, boolean rotation) {
        RawYsmModel.RawBoneAnimation bone = new RawYsmModel.RawBoneAnimation();
        bone.boneName = name;
        for (int i = 0; i < keyframes; i++) {
            RawYsmModel.RawKeyframe keyframe = new RawYsmModel.RawKeyframe();
            keyframe.timestamp = i * 0.1f;
            keyframe.postData = new Object[]{0.0, 0.0, 0.0};
            if (rotation) {
                bone.rotation.add(keyframe);
            } else {
                bone.position.add(keyframe);
            }
        }
        return bone;
    }

    private static ClipSpec clip(String name, RawYsmModel.RawBoneAnimation... bones) {
        RawYsmModel.RawAnimation raw = new RawYsmModel.RawAnimation();
        raw.name = name;
        raw.length = 1.0f;
        raw.boneAnimations = new ArrayList<>(List.of(bones));
        return new ClipSpec(name, raw, List.of(), null, false, false);
    }
}
