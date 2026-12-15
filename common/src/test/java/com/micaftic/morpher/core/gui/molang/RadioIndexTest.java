package com.micaftic.morpher.core.gui.molang;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * radio 越界必须「一个都不选中」（原版 YSM {@code AnimationRouletteScreen#radioIndex} 返回 -1），
 * 不能钳到首/末项。
 *
 * <p>触发场景：临战爱丽丝里 {@code v.roaming.index22} 被两个 radio 共用 ——
 * {@code 待机动画} 有 5 项、{@code 真实相机辅助绑定} 有 2 项。选完待机第 4/5 项后打开后者，
 * 钳位实现会把它错显示成「开」并高亮，越界实现什么都不选中。</p>
 */
class RadioIndexTest {

    private static final List<String> FIVE = List.of("a", "b", "c", "d", "e");
    private static final List<String> TWO = List.of("off", "on");

    @Test
    void returnsTheIndexWhenItIsInRange() {
        assertEquals(0, RadioIndex.resolve(0, 5));
        assertEquals(4, RadioIndex.resolve(4, 5));
        assertEquals(1, RadioIndex.resolve(1, 2));
    }

    @Test
    void returnsNoneWhenTheValueIsOutOfRange() {
        assertEquals(RadioIndex.NONE, RadioIndex.resolve(5, 5));
        assertEquals(RadioIndex.NONE, RadioIndex.resolve(-1, 5));
        assertEquals(RadioIndex.NONE, RadioIndex.resolve(0, 0));
    }

    @Test
    void sharedVariableSelectsNothingInTheShorterRadio() {
        // 同一个 v.roaming.index22 = 4：5 项的那组选中第 5 项，2 项的那组一项都不选中。
        assertEquals(4, RadioIndex.resolve(4, FIVE.size()));
        assertEquals(RadioIndex.NONE, RadioIndex.resolve(4, TWO.size()));
        assertTrue(RadioIndex.isSelected(RadioIndex.resolve(4, FIVE.size())));
        assertFalse(RadioIndex.isSelected(RadioIndex.resolve(4, TWO.size())));
    }

    @Test
    void missingValueFallsBackToTheFirstLabel() {
        // 与 MolangOption.ofIndex 的初始缓存（0）一致；只有越界才是「无选中」。
        assertEquals(0, RadioIndex.resolve(null, 5));
    }

    @Test
    void noSelectionRendersAPlaceholderInsteadOfALabel() {
        assertEquals(RadioIndex.NONE_LABEL, RadioIndex.labelAt(FIVE, RadioIndex.NONE));
        assertEquals(RadioIndex.NONE_LABEL, RadioIndex.labelAt(FIVE, 9));
        assertEquals("d", RadioIndex.labelAt(FIVE, 3));
    }
}
