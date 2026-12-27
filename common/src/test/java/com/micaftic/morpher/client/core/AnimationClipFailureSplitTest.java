package com.micaftic.morpher.client.core;

import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.resource.models.GeometryDescription;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.Skeleton;
import dev.spm.core.scene.AnimationDecodeLimits;
import dev.spm.core.scene.MolangException;
import dev.spm.core.scene.PoseAnimationLibrary;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 逐片段兜底的<b>失败分流</b>：资源上限类丢弃、作者写错类清洗。
 *
 * <p>背景：清洗路径会把编译不过的表达式替换成 {@code 0.0}。对作者写错这是有用的；对资源上限
 * （单表达式/累计字符数、key 数、脚本步数）却是「合法但错」的片段：{@code hasClip} 仍为 true，
 * 差集日志看不到，表现出来正是「物理不生效但一切正常」。所以这里锁三件事：</p>
 * <ol>
 *   <li>超限片段必须被<b>丢弃</b>（差集 WARN 因此能报出来）；</li>
 *   <li>语法错误的片段仍按旧行为被<b>清洗</b>保留，且 WARN 文本必须能指到片段 + 骨骼通道 + 表达式；</li>
 *   <li>正常片段两条路径都不触发。</li>
 * </ol>
 */
class AnimationClipFailureSplitTest {

    private static BuiltModel skeletonModel() {
        BuiltModel.BakedBone root = new BuiltModel.BakedBone();
        root.name = "root";
        root.parentIdx = -1;
        ModelBone bone = new ModelBone("root", false, false, false, 0f, 0f, 0f, 0f, 0f, 0f);
        BuiltModel model = new BuiltModel(
                new ModelBone[]{bone},
                new String[37][0],
                new boolean[3],
                new GeometryDescription("geometry.test", 64, 64, 1, 1, new double[]{0, 0, 0}),
                new boolean[1]);
        model.bakedBones = List.of(root);
        model.bakedBoneOrder = new int[]{0};
        return model;
    }

    private static RawYsmModel.RawAnimation rotate(String expression) {
        RawYsmModel.RawAnimation animation = new RawYsmModel.RawAnimation();
        animation.name = "clip";
        animation.length = 1.0f;
        animation.loopMode = 1;
        RawYsmModel.RawBoneAnimation bone = new RawYsmModel.RawBoneAnimation();
        bone.boneName = "root";
        RawYsmModel.RawKeyframe keyframe = new RawYsmModel.RawKeyframe();
        keyframe.timestamp = 0.0f;
        keyframe.postData = new Object[]{expression, expression, expression};
        bone.rotation.add(keyframe);
        animation.boneAnimations.add(bone);
        return animation;
    }

    private static ClipSpec clip(String name, String expression) {
        return new ClipSpec(name, rotate(expression), List.of(), "main", false, false);
    }

    private static PoseAnimationLibrary compile(Map<String, ClipSpec> clips, AnimationDecodeLimits limits) {
        BuiltModel model = skeletonModel();
        Skeleton skeleton = HostAnimationAssets.buildSkeleton(model);
        BonePose bind = HostAnimationAssets.buildBindPose(model);
        return HostAnimationAssets.compileLibrary("test:failure-split", clips, skeleton, bind, limits);
    }

    /** ① 单表达式超过核心上限：自定义上限（1.3.8 的 localYsm() 就是硬上限）。 */
    @Test
    void capacityFailuresDropTheClipInsteadOfZeroingIt() {
        String oversized = "0" + "+0".repeat(70_000);   // ~140 KB，远高于 131072
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        clips.put("healthy", clip("healthy", "0"));
        clips.put("oversized", clip("oversized", oversized));

        PoseAnimationLibrary library = compile(clips, AnimationDecodeLimits.localYsm());

        assertTrue(library.hasClip("healthy"));
        assertFalse(library.hasClip("oversized"),
                "超限表达式必须让片段消失（差集 WARN 才能报出来），不能再被清洗成常量 0 留在库里");
        assertEquals(oversized.length(), HostAnimationAssets.longestExpressionLength(clips.get("oversized")));
    }

    /** ② 语法错误（作者写错）：清洗保留，且 WARN 文本能指到片段 + 通道 + 表达式。 */
    @Test
    void syntaxFailuresAreSanitizedAndTheWarningNamesTheChannel() {
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        clips.put("broken", clip("broken", "((("));

        PoseAnimationLibrary library = compile(clips, AnimationDecodeLimits.localYsm());

        assertTrue(library.hasClip("broken"), "作者写错的片段仍应被清洗后保留");
        assertTrue(library.clipSummary("broken").rotationBones().contains("root"),
                "清洗后的片段仍要保留通道（值为常量 0）");

        HostAnimationAssets.SanitizeReport report = new HostAnimationAssets.SanitizeReport();
        report.record(new HostAnimationAssets.SanitizeScope("broken", "root", "rotation"), "(((");
        String warning = HostAnimationAssets.sanitizedClipWarningText("test:failure-split", "broken",
                new MolangException(MolangException.Reason.SYNTAX, "Unexpected token"), report);
        assertTrue(warning.contains("'broken'"), warning);
        assertTrue(warning.contains("root.rotation"), warning);
        assertTrue(warning.contains("'((('"), warning);
        assertTrue(warning.contains("replaced with 0"), warning);
    }

    /** ③ 正常片段：两条路径都不触发。 */
    @Test
    void healthyClipTouchesNeitherPath() {
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        clips.put("walk", clip("walk", "5"));

        PoseAnimationLibrary library = compile(clips, AnimationDecodeLimits.localYsm());

        assertTrue(library.hasClip("walk"));
        assertTrue(library.clipSummary("walk").rotationBones().contains("root"));
    }

    /** 失败分类本身：核心异常按 reason 判，非 Molang 异常按消息文本兜底。 */
    @Test
    void classifyFailureSeparatesCapacityFromAuthorMistakes() {
        assertEquals(HostAnimationAssets.ClipFailureKind.CAPACITY,
                HostAnimationAssets.classifyFailure(
                        new MolangException(MolangException.Reason.CAPACITY, "At most 1 animation keys")));
        assertEquals(HostAnimationAssets.ClipFailureKind.CAPACITY,
                HostAnimationAssets.classifyFailure(
                        new MolangException(MolangException.Reason.STEPS, "script budget exceeded")));
        assertEquals(HostAnimationAssets.ClipFailureKind.CAPACITY,
                HostAnimationAssets.classifyFailure(
                        new MolangException(MolangException.Reason.DEPTH, "too deep")));
        assertEquals(HostAnimationAssets.ClipFailureKind.AUTHOR,
                HostAnimationAssets.classifyFailure(
                        new MolangException(MolangException.Reason.SYNTAX, "Unexpected token")));
        assertEquals(HostAnimationAssets.ClipFailureKind.AUTHOR,
                HostAnimationAssets.classifyFailure(
                        new MolangException(MolangException.Reason.UNKNOWN_FUNCTION, "Unknown function")));
        // 除了 MolangException，别的异常按文本兜底；认不出来就沿用旧的清洗行为。
        assertEquals(HostAnimationAssets.ClipFailureKind.CAPACITY,
                HostAnimationAssets.classifyFailure(
                        new IllegalStateException("Animation expression source limit exceeded: single=9, maximum=1")));
        assertEquals(HostAnimationAssets.ClipFailureKind.AUTHOR,
                HostAnimationAssets.classifyFailure(new IllegalStateException("nonsense")));
    }

    /** 限额类的 WARN 文本必须带片段名、最长表达式长度和上限值。 */
    @Test
    void capacityDropWarningNamesClipLengthAndLimits() {
        ClipSpec oversized = clip("aly_dshrb", "0" + "+0".repeat(200));
        String warning = HostAnimationAssets.capacityDropWarningText("ysm:main", "aly_dshrb", oversized,
                new MolangException(MolangException.Reason.CAPACITY,
                        "Animation expression source limit exceeded: single=401, maximum=131072"),
                AnimationDecodeLimits.localYsm());
        assertTrue(warning.contains("'aly_dshrb'"), warning);
        assertTrue(warning.contains("longest expression in this clip=401"), warning);
        assertTrue(warning.contains("single-expression limit=131072"), warning);
        assertTrue(warning.contains("total-expression limit=33554432"), warning);
        assertTrue(warning.contains("valid-but-wrong"), warning);
    }
}
