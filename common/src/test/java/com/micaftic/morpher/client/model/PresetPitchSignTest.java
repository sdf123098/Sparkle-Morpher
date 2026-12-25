package com.micaftic.morpher.client.model;

import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锁定内置 bbmodel 动作预设的俯仰符号、外展方向与挥手幅度。
 *
 * <p>回归背景（2026-12-02 录屏 & 2026-12-25 复测）：
 * <ul>
 *   <li>预设按 Java 模型语义作者化（手臂前举 = 负 X），宿主/内核这条链却是 Bedrock 侧约定；
 *       翻符号必须在 {@code CoreEulerCompat} 欧拉重排之前执行，否则多轴旋转的 Y/Z 耦合会损坏，
 *       导致 {@code jump} / {@code ladder_*} / {@code climbing} / {@code swing_offhand} 外展反成内收。</li>
 *   <li>{@code fly} / {@code elytra_fly} / {@code idle} 等多条动作的左右臂 Z 符号曾与腿部相反，
 *       导致创造模式飞行时手臂内缩。</li>
 *   <li>{@code extra0}（挥手）原为 {@code -140°}、{@code attack_empty} / {@code swing_offhand} 原为 {@code -150°}，
 *       上抬幅度过大。</li>
 * </ul>
 *
 * <p>这里断言的是**存储角**以及经宿主采样（{@code (-x, -y, +z)}）和 {@code rotateZYX(z, y, x)}
 * 作用到下垂手臂向量 {@code (0, -1, 0)} 后的真实三维指向。</p>
 */
class PresetPitchSignTest {

    private static Object[] rotationAt(String clipName, String boneName, int frameIndex) {
        ClipSpec clip = BuiltinBbmodelActionPreset.mainAnimations().get(clipName);
        assertNotNull(clip, clipName + " 应存在于内置预设");
        for (RawYsmModel.RawBoneAnimation bone : clip.raw().boneAnimations) {
            if (!boneName.equals(bone.boneName)) {
                continue;
            }
            assertNotNull(bone.rotation, clipName + "/" + boneName + " 应有 rotation 通道");
            return bone.rotation.get(frameIndex).postData;
        }
        throw new AssertionError(clipName + " 里没有骨骼 " + boneName);
    }

    private static float firstRotationX(String clipName, String boneName) {
        return ((Number) rotationAt(clipName, boneName, 0)[0]).floatValue();
    }

    /** 模拟 PoseAnimationLibrary 采样 (-x,-y,+z) + SpmRenderMath.rotateZYX(z,y,x) 作用于下垂肢体 (0,-1,0)。 */
    private static Vector3f renderedLimbTip(ClipSpec clip, String boneName, int frameIndex) {
        for (RawYsmModel.RawBoneAnimation bone : clip.raw().boneAnimations) {
            if (!boneName.equals(bone.boneName)) {
                continue;
            }
            Object[] d = bone.rotation.get(frameIndex).postData;
            float bx = (float) Math.toRadians(-((Number) d[0]).floatValue());
            float by = (float) Math.toRadians(-((Number) d[1]).floatValue());
            float bz = (float) Math.toRadians(((Number) d[2]).floatValue());
            return new Vector3f(0.0f, -1.0f, 0.0f).rotate(new Quaternionf().rotateZYX(bz, by, bx));
        }
        throw new AssertionError(clip.name() + " 里没有骨骼 " + boneName);
    }

    private static void assertLimbSplaysOutward(String clipName, String boneName, int frameIndex, float vanillaSide) {
        ClipSpec standard = BuiltinBbmodelActionPreset.mainAnimations().get(clipName);
        assertNotNull(standard, clipName + " 应存在于内置预设");
        Vector3f tipStd = renderedLimbTip(standard, boneName, frameIndex);
        assertTrue(tipStd.x * vanillaSide > 0.02f,
                clipName + "/" + boneName + "[" + frameIndex + "] 标准侧向应外展，实际 tip=" + tipStd);

        // 同时验证 Core/Bedrock 镜像骨骼（Left=-X, Right=+X）经 withMirroredBoneRemap 后同样外展
        SemanticSkeleton mirroredSkeleton = new SemanticSkeleton(
                Map.of(
                        "LEFT_UPPER_ARM", "left_arm",
                        "RIGHT_UPPER_ARM", "right_arm",
                        "LEFT_UPPER_LEG", "left_leg",
                        "RIGHT_UPPER_LEG", "right_leg"),
                Map.of("left_arm", -1.0f, "right_arm", 1.0f, "left_leg", -1.0f, "right_leg", 1.0f));
        ClipSpec mirrored = standard.withMirroredBoneRemap(
                name -> switch (name) {
                    case "LeftArm" -> "left_arm";
                    case "RightArm" -> "right_arm";
                    case "LeftLeg" -> "left_leg";
                    case "RightLeg" -> "right_leg";
                    default -> name;
                },
                mirroredSkeleton::mirrorsPresetBone);
        String targetBone = switch (boneName) {
            case "LeftArm" -> "left_arm";
            case "RightArm" -> "right_arm";
            case "LeftLeg" -> "left_leg";
            case "RightLeg" -> "right_leg";
            default -> boneName;
        };
        Vector3f tipMir = renderedLimbTip(mirrored, targetBone, frameIndex);
        assertTrue(tipMir.x * (-vanillaSide) > 0.02f,
                clipName + "/" + boneName + "[" + frameIndex + "] 镜像侧向应外展，实际 tip=" + tipMir);
    }

    @Test
    void waveRaisesTheArmForwardAtModerateAngleAndWavesOutward() {
        // 作者 -110（自然抬手前举）→ 翻前转后存储 -110 → 采样 +110 = 身前略高于肩
        assertEquals(-110f, firstRotationX("extra0", "RightArm"), 0.01f,
                "挥手必须抬到身前且角度适中：存储角应为 -110");
        ClipSpec wave = BuiltinBbmodelActionPreset.mainAnimations().get("extra0");
        Vector3f t0 = renderedLimbTip(wave, "RightArm", 0);
        assertTrue(t0.z < -0.8f && t0.y > 0.2f && t0.y < 0.6f,
                "挥手起手应朝身前适度抬起，实际 tip=" + t0);
        assertLimbSplaysOutward("extra0", "RightArm", 1, -1.0f);
    }

    @Test
    void heldWeaponKeepsAForwardPitch() {
        float stored = firstRotationX("hold_mainhand:sword", "RightArm");
        assertTrue(stored < 0f, "持剑手臂的存储角应为负（采样后朝前），实际 " + stored);
    }

    @Test
    void flightAndMultiAxisActionsSplayArmsOutward() {
        assertLimbSplaysOutward("fly", "LeftArm", 0, 1.0f);
        assertLimbSplaysOutward("fly", "RightArm", 0, -1.0f);
        assertLimbSplaysOutward("fly", "LeftLeg", 0, 1.0f);
        assertLimbSplaysOutward("fly", "RightLeg", 0, -1.0f);
        assertLimbSplaysOutward("elytra_fly", "LeftArm", 0, 1.0f);
        assertLimbSplaysOutward("elytra_fly", "RightArm", 0, -1.0f);
        assertLimbSplaysOutward("idle", "LeftArm", 0, 1.0f);
        assertLimbSplaysOutward("idle", "RightArm", 0, -1.0f);
        assertLimbSplaysOutward("jump", "LeftArm", 1, 1.0f);
        assertLimbSplaysOutward("jump", "RightArm", 1, -1.0f);
        assertLimbSplaysOutward("ladder_stillness", "LeftArm", 0, 1.0f);
        assertLimbSplaysOutward("ladder_stillness", "RightArm", 0, -1.0f);
        assertLimbSplaysOutward("climbing", "RightArm", 0, -1.0f);
        assertLimbSplaysOutward("death", "LeftArm", 3, 1.0f);
        assertLimbSplaysOutward("death", "RightArm", 3, -1.0f);
        assertLimbSplaysOutward("extra2", "LeftArm", 1, 1.0f);
        assertLimbSplaysOutward("extra2", "RightArm", 1, -1.0f);
    }

    @Test
    void swingClipsUseNaturalForwardAngleAndNeverRaiseAboveHorizontal() {
        // 参照原版史蒂夫第三人称挥击（HumanoidModel.setupAttackAnimation，head.xRot=0 时峰值约 -86.4°）：
        // 所有挥击动作的每一帧末端 y 都必须 <= 0（绝不向上高举越过水平线）。
        String[] allSwings = {
                "swing_hand", "swing_offhand", "attack_empty",
                "swing:sword", "swing:axe", "swing:pickaxe",
                "swing:shovel", "swing:hoe", "swing:mace", "swing:trident"
        };
        for (String clipName : allSwings) {
            ClipSpec clip = BuiltinBbmodelActionPreset.mainAnimations().get(clipName);
            assertNotNull(clip, clipName + " 应存在于内置预设");
            String armBone = "swing_offhand".equals(clipName) ? "LeftArm" : "RightArm";
            float vanillaSide = "swing_offhand".equals(clipName) ? 1.0f : -1.0f;
            RawYsmModel.RawBoneAnimation arm = null;
            for (RawYsmModel.RawBoneAnimation bone : clip.raw().boneAnimations) {
                if (armBone.equals(bone.boneName)) {
                    arm = bone;
                    break;
                }
            }
            assertNotNull(arm, clipName + " 应驱动 " + armBone);
            float minTipZ = 0.0f;
            for (int i = 0; i < arm.rotation.size(); i++) {
                Vector3f tip = renderedLimbTip(clip, armBone, i);
                assertTrue(tip.y <= 0.001f,
                        clipName + "/" + armBone + "[" + i + "] 不应向上抬过水平面（对标原版史蒂夫），实际 tip=" + tip);
                minTipZ = Math.min(minTipZ, tip.z);
            }
            assertTrue(minTipZ < -0.7f,
                    clipName + "/" + armBone + " 应明显朝前挥出，实际 minTipZ=" + minTipZ);
            if (!"swing_hand".equals(clipName)) {
                // 峰值阶段（frameIndex=2）应如原版史蒂夫一样微向外摆出
                assertLimbSplaysOutward(clipName, armBone, 2, vanillaSide);
            }
        }
    }
}
