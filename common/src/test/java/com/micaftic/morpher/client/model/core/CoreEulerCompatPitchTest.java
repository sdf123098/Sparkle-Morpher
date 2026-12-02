package com.micaftic.morpher.client.model.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锁定「预设作者角 → 宿主存储角」的俯仰符号。
 *
 * <p>回归背景（2026-12-02 录屏）：全链路是「作者角 → 本换算 → 宿主采样（对 X/Z 各取一次负）→ 渲染」。
 * 本换算顺手把 X 也取负时，三次负号叠加后动作俯仰整体翻到反方向：挥手的右手抬到身后、
 * 挥剑从背后起手、持盾手臂背在身后。这里把「X 保持作者符号」钉死。</p>
 */
class CoreEulerCompatPitchTest {

    @Test
    void authoredForwardRaiseKeepsItsSign() {
        // Blockbench 里「手臂前举」用负 X 作者化（-140 接近举过头）
        float[] storage = CoreEulerCompat.xyzToHostStorage(-140f, 0f, 0f);
        assertEquals(-140f, storage[0], 0.01f,
                "存储角必须保持作者的负 X，采样那一次取负才会把它送成 +X（宿主的前）");
    }

    @Test
    void authoredHoldPoseKeepsItsSign() {
        float[] storage = CoreEulerCompat.xyzToHostStorage(-36f, 0f, 8f);
        assertTrue(storage[0] < 0f, "持物手臂（作者 -36）换算后仍应为负 X，否则手臂会甩到背后");
    }

    @Test
    void yawAndRollAreUnaffected() {
        float[] storage = CoreEulerCompat.xyzToHostStorage(0f, 0f, 25f);
        assertEquals(25f, storage[2], 0.01f, "Z 分量保持原样");
    }
}
