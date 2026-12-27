package com.micaftic.morpher.client.model;

import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostMolangScript;
import com.micaftic.morpher.resource.YsmAnimationParsing;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锁定「预设骨名 → 实际骨骼」的侧向镜像规则。
 *
 * <p>回归背景（2026-12-02 实测）：零动画 bbmodel {@code pillager.banner.geo-2.fixed.bbmodel}
 * 的 {@code rightarm} 立方体在 <b>+X</b>，而 {@code builtin/bbmodel/animations/*} 以 vanilla
 * 人形参照系（右肢 −X）作者化。只换骨名不换符号时：
 * <ul>
 *   <li>{@code extra0}（挥手）的 {@code RightArm.z}: 0↔25 反向 → 手臂朝反方向摆；</li>
 *   <li>{@code fly} 的 {@code LeftLeg.z=+5 / RightLeg.z=-5} 反向 → 双腿由外张变内收（内八）。</li>
 * </ul>
 *
 * <p>这里断言的是**变换本身**（预设内容是否被改动由资源隔离测试负责），
 * 素材用出厂 {@code extra0} / {@code fly} 的真实数值。</p>
 */
class PresetBoneMirrorTest {

    // ---- 侧向分类 -------------------------------------------------------

    @Test
    void presetSideClassifiesVanillaReferenceFrame() {
        // vanilla 人形：Right* 在 −X，Left* 在 +X
        assertEquals(-1.0f, SemanticSkeleton.presetSideOf("RightArm"));
        assertEquals(-1.0f, SemanticSkeleton.presetSideOf("RightLeg"));
        assertEquals(-1.0f, SemanticSkeleton.presetSideOf("right_arm"));
        assertEquals(-1.0f, SemanticSkeleton.presetSideOf("ArmRight"));
        assertEquals(1.0f, SemanticSkeleton.presetSideOf("LeftArm"));
        assertEquals(1.0f, SemanticSkeleton.presetSideOf("LeftLowerLeg"));
        // 中轴永远不镜像
        assertEquals(0.0f, SemanticSkeleton.presetSideOf("Body"));
        assertEquals(0.0f, SemanticSkeleton.presetSideOf("Head"));
        assertEquals(0.0f, SemanticSkeleton.presetSideOf("Waist"));
        assertEquals(0.0f, SemanticSkeleton.presetSideOf(""));
        assertEquals(0.0f, SemanticSkeleton.presetSideOf(null));
    }

    @Test
    void mirroredModelTriggersMirrorOnlyForOppositeSides() {
        // 本样本：rightarm 枢轴 +5、leftarm −5、rightLeg +2、leftLeg −2、body 0
        Map<String, Float> sides = new LinkedHashMap<>();
        sides.put("rightarm", 1.0f);
        sides.put("leftarm", -1.0f);
        sides.put("rightLeg", 1.0f);
        sides.put("leftLeg", -1.0f);
        sides.put("body", 0.0f);
        SemanticSkeleton mirrored = new SemanticSkeleton(Map.of("RIGHT_UPPER_ARM", "rightarm"), sides);

        assertTrue(mirrored.mirrorsPresetBone("RightArm", "rightarm"), "右肢落在 +X：必须镜像");
        assertTrue(mirrored.mirrorsPresetBone("LeftArm", "leftarm"), "左肢落在 −X：必须镜像");
        assertTrue(mirrored.mirrorsPresetBone("LeftLeg", "leftLeg"));
        assertFalse(mirrored.mirrorsPresetBone("Body", "body"), "中轴不镜像");
    }

    @Test
    void standardHumanoidDoesNotMirror() {
        // 标准 vanilla 布局：rightarm 枢轴 −5
        Map<String, Float> sides = new LinkedHashMap<>();
        sides.put("rightarm", -1.0f);
        sides.put("leftarm", 1.0f);
        SemanticSkeleton standard = new SemanticSkeleton(Map.of("RIGHT_UPPER_ARM", "rightarm"), sides);

        assertFalse(standard.mirrorsPresetBone("RightArm", "rightarm"));
        assertFalse(standard.mirrorsPresetBone("LeftArm", "leftarm"));
    }

    @Test
    void unknownSideNeverMirrors() {
        SemanticSkeleton noSides = new SemanticSkeleton(Map.of("RIGHT_UPPER_ARM", "rightarm"));
        assertEquals(0.0f, noSides.sideOf("rightarm"));
        assertFalse(noSides.mirrorsPresetBone("RightArm", "rightarm"), "侧向未知时保持现状");
        assertFalse(noSides.mirrorsPresetBone("RightArm", "不存在的骨"));
    }

    // ---- 变换本身 -------------------------------------------------------

    @Test
    void mirrorNegatesRotationYAndZAndPositionX() {
        String json = """
                {"format_version":"1.8.0","animations":{"probe":{
                  "loop":true,"animation_length":1.0,"bones":{
                    "RightArm":{"rotation":{"0":[-140.0,10.0,25.0],"1":[-140.0,-10.0,-25.0]},
                                "position":{"0":[2.0,3.0,4.0]}},
                    "Body":{"rotation":[8.0,0.0,0.0]}
                  }}}}""";
        ClipSpec source = parse("probe", json);

        ClipSpec mirrored = source.withMirroredBoneRemap(name -> name, (preset, target) -> true);

        RawYsmModel.RawBoneAnimation arm = bone(mirrored, "RightArm");
        assertNotNull(arm);
        float[] first = triplet(arm.rotation.get(0));
        assertEquals(-140.0f, first[0], 1e-4f, "X 不受镜像影响");
        assertEquals(-10.0f, first[1], 1e-4f, "Y 取负");
        assertEquals(-25.0f, first[2], 1e-4f, "Z 取负");
        float[] second = triplet(arm.rotation.get(1));
        assertEquals(10.0f, second[1], 1e-4f);
        assertEquals(25.0f, second[2], 1e-4f);

        float[] pos = triplet(arm.position.get(0));
        assertEquals(-2.0f, pos[0], 1e-4f, "position 的 X 取负");
        assertEquals(3.0f, pos[1], 1e-4f);
        assertEquals(4.0f, pos[2], 1e-4f);

        // 源 clip 不被就地修改（关键帧是共享对象，必须深拷贝）
        float[] srcFirst = triplet(bone(source, "RightArm").rotation.get(0));
        assertEquals(25.0f, srcFirst[2], 1e-4f, "源 clip 必须保持不变");
    }

    @Test
    void nonMirroredRemapOnlyRenames() {
        String json = """
                {"format_version":"1.8.0","animations":{"probe":{
                  "loop":true,"animation_length":1.0,"bones":{
                    "RightArm":{"rotation":[10.0,20.0,30.0]}}}}}""";
        ClipSpec source = parse("probe", json);

        ClipSpec renamed = source.withMirroredBoneRemap(name -> "rightarm", (preset, target) -> false);

        RawYsmModel.RawBoneAnimation arm = bone(renamed, "rightarm");
        assertNotNull(arm);
        float[] rot = triplet(arm.rotation.get(0));
        assertEquals(10.0f, rot[0], 1e-4f);
        assertEquals(20.0f, rot[1], 1e-4f);
        assertEquals(30.0f, rot[2], 1e-4f);
    }

    @Test
    void molangComponentsAreLeftUntouched() {
        String json = """
                {"format_version":"1.8.0","animations":{"probe":{
                  "loop":true,"animation_length":1.0,"bones":{
                    "RightArm":{"rotation":{"0":["math.cos(query.anim_time*360)*25",0,25]}}}}}}""";
        ClipSpec source = parse("probe", json);

        ClipSpec mirrored = source.withMirroredBoneRemap(name -> name, (preset, target) -> true);

        Object[] rot = bone(mirrored, "RightArm").rotation.get(0).postData;
        assertTrue(rot[0] instanceof String, "Molang 分量保持字符串");
        assertEquals(25.0f, ((Number) rot[2]).floatValue(), 1e-4f, "可静态求值的分量仍镜像");
    }

    // ---- 出厂预设的真实数值回归 ------------------------------------------

    @Test
    void factoryWaveClipStopsMirroringAfterRemap() {
        // builtin/bbmodel/animations/extra.animation.json 的 extra0（轮盘「Wave」）
        String json = """
                {"format_version":"1.8.0","animations":{"extra0":{
                  "loop":true,"animation_length":1.0,"bones":{
                    "RightArm":{"rotation":{"0.0":[-140.0,0.0,0.0],"0.25":[-140.0,0.0,25.0],
                                            "0.5":[-140.0,0.0,0.0],"0.75":[-140.0,0.0,25.0],
                                            "1.0":[-140.0,0.0,0.0]}}}}}}""";
        ClipSpec source = parse("extra0", json);
        Map<String, Float> sides = Map.of("rightarm", 1.0f);

        ClipSpec out = source.withMirroredBoneRemap(
                name -> "RightArm".equals(name) ? "rightarm" : name,
                new SemanticSkeleton(Map.of("RIGHT_UPPER_ARM", "rightarm"), sides)::mirrorsPresetBone);

        RawYsmModel.RawBoneAnimation arm = bone(out, "rightarm");
        assertNotNull(arm, "骨名应重映射到模型实际骨骼");
        assertEquals(-140.0f, triplet(arm.rotation.get(0))[0], 1e-4f, "抬臂方向不变");
        assertEquals(-25.0f, triplet(arm.rotation.get(1))[2], 1e-4f, "摆动方向随侧向翻转（挥手不再反向）");
        assertEquals(-25.0f, triplet(arm.rotation.get(3))[2], 1e-4f);
        assertEquals(0.0f, triplet(arm.rotation.get(2))[2], 1e-4f);
    }

    @Test
    void factoryFlyClipLegsSplayOutwardAfterRemap() {
        // builtin/bbmodel/animations/main.animation.json 的 fly
        String json = """
                {"format_version":"1.8.0","animations":{"fly":{
                  "loop":true,"animation_length":1.0,"bones":{
                    "LeftLeg":{"rotation":{"0":[25.0,0.0,5.0],"0.5":[30.0,0.0,8.0],"1":[25.0,0.0,5.0]}},
                    "RightLeg":{"rotation":{"0":[25.0,0.0,-5.0],"0.5":[30.0,0.0,-8.0],"1":[25.0,0.0,-5.0]}}}}}}""";
        ClipSpec source = parse("fly", json);
        Map<String, Float> sides = new LinkedHashMap<>();
        sides.put("leftLeg", -1.0f);
        sides.put("rightLeg", 1.0f);

        ClipSpec out = source.withMirroredBoneRemap(
                name -> switch (name) {
                    case "LeftLeg" -> "leftLeg";
                    case "RightLeg" -> "rightLeg";
                    default -> name;
                },
                new SemanticSkeleton(Map.of("LEFT_UPPER_LEG", "leftLeg", "RIGHT_UPPER_LEG", "rightLeg"), sides)
                        ::mirrorsPresetBone);

        // 左腿在 −X：Z 取负后脚尖朝 −X（外侧）；右腿在 +X：Z 取正后脚尖朝 +X（外侧）。
        // 镜像前两者都是朝中线收 —— 就是实测的「腾空内八」。
        assertEquals(-5.0f, triplet(bone(out, "leftLeg").rotation.get(0))[2], 1e-4f);
        assertEquals(5.0f, triplet(bone(out, "rightLeg").rotation.get(0))[2], 1e-4f);
        // X（抬腿方向）不变
        assertEquals(25.0f, triplet(bone(out, "leftLeg").rotation.get(0))[0], 1e-4f);
    }

    // ---- helpers --------------------------------------------------------

    private static ClipSpec parse(String name, String json) {
        RawYsmModel.RawAnimationFile parsed =
                YsmAnimationParsing.parseAnimationFile(json.getBytes(StandardCharsets.UTF_8));
        RawYsmModel.RawAnimation raw = parsed.animations.get(name);
        assertNotNull(raw, "Missing clip " + name);
        return new ClipSpec(name, raw, List.<HostMolangScript>of(), "test", true, false);
    }

    private static RawYsmModel.RawBoneAnimation bone(ClipSpec clip, String boneName) {
        for (RawYsmModel.RawBoneAnimation bone : clip.raw().boneAnimations) {
            if (boneName.equals(bone.boneName)) {
                return bone;
            }
        }
        return null;
    }

    private static float[] triplet(RawYsmModel.RawKeyframe frame) {
        Object[] data = frame.postData;
        return new float[]{
                ((Number) data[0]).floatValue(),
                ((Number) data[1]).floatValue(),
                ((Number) data[2]).floatValue()};
    }
}
