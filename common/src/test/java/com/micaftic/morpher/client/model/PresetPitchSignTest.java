package com.micaftic.morpher.client.model;

import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锁定内置 bbmodel 动作预设的俯仰符号。
 *
 * <p>回归背景（2026-12-02 录屏）：预设按 Java 模型语义作者化（手臂前举 = 负 X），宿主/内核这条链
 * 却是 Bedrock 侧约定；不翻符号时挥手抬到身后、挥剑从背后起手、持盾手臂背在身后。
 * 换算放在 {@code BuiltinBbmodelActionPreset}（而不是共享的 {@code CoreEulerCompat}，
 * 后者是「宿主采样 == 内核采样」等价测试的常数）。</p>
 *
 * <p>这里断言的是**存储角**：宿主采样还会对 X 取一次负，所以存储角为负 = 采样后为正 = 朝前。</p>
 */
class PresetPitchSignTest {

    private static float firstRotationX(String clipName, String boneName) {
        ClipSpec clip = BuiltinBbmodelActionPreset.mainAnimations().get(clipName);
        assertNotNull(clip, clipName + " 应存在于内置预设");
        for (RawYsmModel.RawBoneAnimation bone : clip.raw().boneAnimations) {
            if (!boneName.equals(bone.boneName)) {
                continue;
            }
            assertNotNull(bone.rotation, clipName + "/" + boneName + " 应有 rotation 通道");
            Object[] post = bone.rotation.get(0).postData;
            return ((Number) post[0]).floatValue();
        }
        throw new AssertionError(clipName + " 里没有骨骼 " + boneName);
    }

    @Test
    void waveRaisesTheArmForward() {
        // 作者 -140（抬手过头前举）→ 存储 -140 → 采样 +140 = 身前
        assertEquals(-140f, firstRotationX("extra0", "RightArm"), 0.01f,
                "挥手必须抬到身前：存储角要保留作者的负 X");
    }

    @Test
    void heldWeaponKeepsAForwardPitch() {
        float stored = firstRotationX("hold_mainhand:sword", "RightArm");
        assertTrue(stored < 0f, "持剑手臂的存储角应为负（采样后朝前），实际 " + stored);
    }
}
