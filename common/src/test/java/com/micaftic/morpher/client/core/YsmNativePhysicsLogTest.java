package com.micaftic.morpher.client.core;

import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * YSM 原生物理降级日志：数量统计 + 按模型去重 + 物理专用 clip 缺失提示。
 *
 * <p>断言走 {@link YsmNativePhysicsLog.Recorder}（去重之后才回调），不解析 logger 输出。</p>
 */
class YsmNativePhysicsLogTest {

    private final List<String> channels = new ArrayList<>();
    private final List<String> missing = new ArrayList<>();

    @BeforeEach
    void setUp() {
        YsmNativePhysicsLog.clearDedupe();
        YsmNativePhysicsLog.setRecorder(new YsmNativePhysicsLog.Recorder() {
            @Override
            public void variableChannels(String model, int count, List<String> sampleVariables) {
                channels.add(model + "=" + count);
            }

            @Override
            public void missingPhysicsClip(String model, String clipName) {
                missing.add(model + "->" + clipName);
            }
        });
    }

    @AfterEach
    void tearDown() {
        YsmNativePhysicsLog.setRecorder(null);
        YsmNativePhysicsLog.clearDedupe();
    }

    @Test
    void countsNativePhysicsChannelsOncePerModel() {
        // 2 条骨骼通道（rotation 读 v.L1、position 读 v.LH3）+ 1 条 clip 时间线 = 3
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        clips.put("hair_swing", clipSpec("hair_swing",
                bone("hair1", List.of(frame("-v.L1_P0*0.2+v.L2_P0*0.2")), List.of(frame("v.LH3_P1")), List.of()),
                List.of()));
        clips.put("ribbon_math", clipSpec("ribbon_math",
                bone("ribbon1", List.of(frame("math.sin(query.anim_time*90)")), List.of(), List.of()),
                List.of(timeline("v.ribbonphy_Ribbon_rot = 1;"))));
        // 同一模型装配两次（登录后重载、切维度都走这条路）：只能记一次
        int first = YsmNativePhysicsLog.reportRaw("模型A", raws(clips), List.of(), clips.keySet());
        int second = YsmNativePhysicsLog.reportRaw("模型A", raws(clips), List.of(), clips.keySet());

        assertEquals(3, first);
        assertEquals(3, second);
        assertEquals(List.of("模型A=3"), channels);
    }

    @Test
    void staysSilentWhenModelHasNoPhysicsVariables() {
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        clips.put("idle", clipSpec("idle",
                bone("body", List.of(frame("math.sin(query.anim_time*180)*10")), List.of(), List.of()),
                List.of(timeline("v.anim_time = 0;"))));

        int count = YsmNativePhysicsLog.reportRaw("模型B", raws(clips), List.of(), clips.keySet());

        assertEquals(0, count);
        assertTrue(channels.isEmpty(), "0 条通道时不打日志");
    }

    @Test
    void countsControllerExpressionsToo() {
        RawYsmModel.RawControllerState state = new RawYsmModel.RawControllerState();
        state.name = "default";
        state.onEntry = List.of("v.L5 = 1;");
        state.onExit = List.of("variable.lumizh = 0;");
        state.animations = List.of(new AbstractMap.SimpleEntry<>("idle", "v.ribbonphy_is_riding"));
        state.transitions = List.of(new AbstractMap.SimpleEntry<>("swing", "v.L7 > 0.5"));

        int count = YsmNativePhysicsLog.reportRaw("模型C", List.of(), List.of(state), Set.of());

        // on_entry 1 + animations 1 + transitions 1（on_exit 是普通变量，不算）
        assertEquals(3, count);
        assertEquals(List.of("模型C=3"), channels);
    }

    @Test
    void reportsMissingPhysicsClipOnce() {
        RawYsmModel.RawControllerState state = new RawYsmModel.RawControllerState();
        state.name = "default";
        state.animations = List.of(
                new AbstractMap.SimpleEntry<>("hair_physics", "1"),
                new AbstractMap.SimpleEntry<>("idle", "1"));
        Set<String> resolvable = new LinkedHashSet<>(Set.of("idle"));

        YsmNativePhysicsLog.reportRaw("模型D", List.of(), List.of(state), resolvable);
        YsmNativePhysicsLog.reportRaw("模型D", List.of(), List.of(state), resolvable);

        assertEquals(List.of("模型D->hair_physics"), missing, "物理专用 clip 缺失只报一次，普通缺失不在这里报");
    }

    @Test
    void skipsMissingClipCheckWhenDefinitionSetUnknown() {
        RawYsmModel.RawControllerState state = new RawYsmModel.RawControllerState();
        state.name = "default";
        state.animations = List.of(new AbstractMap.SimpleEntry<>("Hair_Physics", "1"));

        YsmNativePhysicsLog.reportRaw("模型E", List.of(), List.of(state), null);

        assertTrue(missing.isEmpty());
    }

    // ── 夹具 ─────────────────────────────────────────────────────────────

    private static List<RawYsmModel.RawAnimation> raws(Map<String, ClipSpec> clips) {
        List<RawYsmModel.RawAnimation> out = new ArrayList<>(clips.size());
        for (ClipSpec clip : clips.values()) {
            out.add(clip.raw());
        }
        return out;
    }

    private static ClipSpec clipSpec(String name, RawYsmModel.RawBoneAnimation bone,
                                     List<RawYsmModel.RawTimelineEvent> timeline) {
        RawYsmModel.RawAnimation raw = new RawYsmModel.RawAnimation();
        raw.name = name;
        raw.length = 1.0f;
        raw.loopMode = 1;
        raw.boneAnimations = new ArrayList<>(List.of(bone));
        raw.timelineEvents = new ArrayList<>(timeline);
        return new ClipSpec(name, raw, List.of(), "main", false, false);
    }

    private static RawYsmModel.RawBoneAnimation bone(String name,
                                                    List<RawYsmModel.RawKeyframe> rotation,
                                                    List<RawYsmModel.RawKeyframe> position,
                                                    List<RawYsmModel.RawKeyframe> scale) {
        RawYsmModel.RawBoneAnimation bone = new RawYsmModel.RawBoneAnimation();
        bone.boneName = name;
        bone.rotation = new ArrayList<>(rotation);
        bone.position = new ArrayList<>(position);
        bone.scale = new ArrayList<>(scale);
        return bone;
    }

    private static RawYsmModel.RawKeyframe frame(String expression) {
        RawYsmModel.RawKeyframe keyframe = new RawYsmModel.RawKeyframe();
        keyframe.timestamp = 0.0f;
        keyframe.postData = new Object[]{expression, 0.0f, 0.0f};
        return keyframe;
    }

    private static RawYsmModel.RawTimelineEvent timeline(String script) {
        RawYsmModel.RawTimelineEvent event = new RawYsmModel.RawTimelineEvent();
        event.timestamp = 0.01f;
        event.events = new ArrayList<>(List.of(script));
        return event;
    }
}
