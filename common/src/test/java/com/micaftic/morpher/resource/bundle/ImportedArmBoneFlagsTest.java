package com.micaftic.morpher.resource.bundle;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.resource.models.GeometryDescription;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 手部/背景旗标与左右臂分区的骨名解析回归。
 *
 * <p>YSM 原生模型的骨名是 {@code LeftArm}/{@code RightArm}，而 bbmodel 与 Figura 导入
 * 普遍是 {@code rightArm}/{@code right_arm}。旗标曾经用 {@code parentMap.containsKey("RightArm")}
 * 精确比对，导入模型一律判 false，导致第一人称不渲染自定义手（只剩原版史蒂夫的手）。
 * 本测试锁住「归一化后应判 true」的语义。</p>
 */
class ImportedArmBoneFlagsTest {

    private static BuiltModel mesh(Map<String, String> parents, String... boneNames) {
        ModelBone[] bones = new ModelBone[boneNames.length];
        for (int i = 0; i < boneNames.length; i++) {
            bones[i] = new ModelBone(boneNames[i], false, false, false, 0f, 0f, 0f, 0f, 0f, 0f);
        }
        return GeometryBaker.buildMesh(bones, parents,
                new GeometryDescription("geometry.test", 64, 64, 1, 1, new double[]{0, 0, 0}),
                new boolean[]{true});
    }

    private static Map<String, String> parents(String... names) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String name : names) {
            map.put(name, "");
        }
        return map;
    }

    @Test
    void ysmCapitalizedBonesKeepWorking() {
        BuiltModel model = mesh(parents("LeftArm", "RightArm", "Background"),
                "LeftArm", "RightArm", "Background");
        assertTrue(model.hasCustomLeftHand, "LeftArm must count as a custom hand");
        assertTrue(model.hasCustomRightHand, "RightArm must count as a custom hand");
        assertTrue(model.hasCustomLimbs, "Background must count as custom limbs");
    }

    @Test
    void importedBedrockBonesResolveHands() {
        BuiltModel model = mesh(parents("leftArm", "rightArm"),
                "leftArm", "rightArm");
        assertTrue(model.hasCustomLeftHand, "bbmodel leftArm must count as a custom hand");
        assertTrue(model.hasCustomRightHand, "bbmodel rightArm must count as a custom hand");
    }

    @Test
    void importedSnakeCaseAndMultiWordBonesResolveHands() {
        assertTrue(mesh(parents("left_arm", "right_arm"), "left_arm", "right_arm").hasCustomRightHand);
        assertTrue(mesh(parents("Left Arm", "Right Arm"), "Left Arm", "Right Arm").hasCustomLeftHand);
    }

    @Test
    void armPartMaskFollowsTheSameNormalization() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("right_arm", "");
        map.put("left_arm", "");
        map.put("head", "");
        BuiltModel model = mesh(map, "right_arm", "left_arm", "head");
        int right = -1, left = -1, head = -1;
        for (int i = 0; i < model.bones.size(); i++) {
            switch (model.bones.get(i).getName()) {
                case "right_arm" -> right = model.bones.get(i).partMask;
                case "left_arm" -> left = model.bones.get(i).partMask;
                case "head" -> head = model.bones.get(i).partMask;
                default -> { }
            }
        }
        assertTrue(right == 2, "right_arm must be tagged as the right-arm part, got " + right);
        assertTrue(left == 1, "left_arm must be tagged as the left-arm part, got " + left);
        assertTrue(head == 0, "head must stay unparted, got " + head);
    }

    @Test
    void modelWithoutArmsStillReportsNoCustomHands() {
        BuiltModel model = mesh(parents("head"), "head");
        assertFalse(model.hasCustomLeftHand);
        assertFalse(model.hasCustomRightHand);
        assertFalse(model.hasCustomLimbs);
    }
}
