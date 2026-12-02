package com.micaftic.morpher.resource.bbmodel;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 锁定 locator 推断的包围盒口径：内核导入器把立方体挂在 {@code bone@<uuid>} 子骨上，
 * 结构骨（body / rightarm）自身没有 cube。若只看 bone.cubes，就会判定“无几何”，
 * 鞘翅挂点退回骨骼枢轴（= 腰），手部挂点退回肩部枢轴。
 */
class LocatorInferenceSubtreeTest {

    private static RawYsmModel.RawGeometry torsoGeometry() {
        RawYsmModel.RawGeometry geometry = new RawYsmModel.RawGeometry();
        geometry.bones = new ArrayList<>();

        RawYsmModel.RawBone body = new RawYsmModel.RawBone();
        body.name = "body";
        body.parentName = "waist";
        body.pivot = new float[]{0f, 12f, 0f};
        geometry.bones.add(body);

        // 躯干立方体：x[-4,4] y[6,24] z[-3,3]，挂在子骨上（真实导入形态）
        RawYsmModel.RawBone bodyCube = new RawYsmModel.RawBone();
        bodyCube.name = "body@11111111-1111-1111-1111-111111111111";
        bodyCube.parentName = "body";
        bodyCube.pivot = new float[]{0f, 0f, 0f};
        bodyCube.cubes.add(quad(0f, 6f, -3f, 0f, 24f, -3f, 0f, 24f, 3f, 0f, 6f, 3f));
        geometry.bones.add(bodyCube);

        RawYsmModel.RawBone rightArm = new RawYsmModel.RawBone();
        rightArm.name = "rightarm";
        rightArm.parentName = "body";
        rightArm.pivot = new float[]{5f, 22f, 0f};
        geometry.bones.add(rightArm);

        // 手臂立方体：x[4,8] y[12,24] z[-2,2]
        RawYsmModel.RawBone armCube = new RawYsmModel.RawBone();
        armCube.name = "rightarm@22222222-2222-2222-2222-222222222222";
        armCube.parentName = "rightarm";
        armCube.pivot = new float[]{0f, 0f, 0f};
        armCube.cubes.add(quad(4f, 12f, -2f, 4f, 24f, -2f, 4f, 24f, 2f, 4f, 12f, 2f));
        armCube.cubes.add(quad(8f, 12f, -2f, 8f, 24f, -2f, 8f, 24f, 2f, 8f, 12f, 2f));
        geometry.bones.add(armCube);

        return geometry;
    }

    private static RawYsmModel.RawCube quad(float... values) {
        RawYsmModel.RawFace face = new RawYsmModel.RawFace();
        face.positions = new float[4][3];
        for (int i = 0; i < 4; i++) {
            // RawGeometry 的坐标以格为单位（*16 转成 1/16 格）
            face.positions[i][0] = values[i * 3] / 16f;
            face.positions[i][1] = values[i * 3 + 1] / 16f;
            face.positions[i][2] = values[i * 3 + 2] / 16f;
        }
        RawYsmModel.RawCube cube = new RawYsmModel.RawCube();
        cube.faces.add(face);
        return cube;
    }

    private static RawYsmModel.RawBone find(List<RawYsmModel.RawBone> bones, String name) {
        for (RawYsmModel.RawBone bone : bones) {
            if (name.equals(bone.name)) {
                return bone;
            }
        }
        return null;
    }

    @Test
    void elytraLocatorSitsOnShoulderEvenWhenCubesLiveOnChildBones() {
        RawYsmModel.RawGeometry geometry = torsoGeometry();
        LocatorInference.ensureElytraLocator(geometry);

        RawYsmModel.RawBone locator = find(geometry.bones, "ElytraLocator");
        assertNotNull(locator, "ElytraLocator 应被合成");
        assertEquals("body", locator.parentName);
        // 肩线 y=24、躯干背面 z=3 + 0.25 退让；绝不是腰（y=12）
        assertEquals(24f, locator.pivot[1], 0.001f, "挂点必须落在躯干顶部而不是腰部");
        assertEquals(3.25f, locator.pivot[2], 0.001f, "挂点贴背，只留 0.25/16 格退让");
        assertEquals(0f, locator.pivot[0], 0.001f);
    }

    @Test
    void handLocatorUsesWholeArmBounds() {
        RawYsmModel.RawGeometry geometry = torsoGeometry();
        LocatorInference.ensureHandLocators(geometry);

        RawYsmModel.RawBone right = find(geometry.bones, "RightHandLocator");
        assertNotNull(right, "RightHandLocator 应被合成");
        assertEquals("rightarm", right.parentName);
        // 手臂立方体 y[12,24]：挂点在腕部（minY=12），不是肩部枢轴 22
        assertEquals(12f, right.pivot[1], 0.001f, "手部挂点必须落在腕部（子骨几何的底部）");
        assertEquals(6f, right.pivot[0], 0.001f, "手部挂点取手臂立方体水平中心");
    }
}
