package com.micaftic.morpher.core.gui;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 轮盘齿轮落空告警的去重与文案（对应 {@link RouletteConfigGroupWarning}）。
 */
final class RouletteConfigGroupWarningTest {

    @AfterEach void clearDedupeTable() {
        RouletteConfigGroupWarning.resetForTests();
    }

    @Test void sameValueIsReportedOnlyOncePerProcess() {
        assertTrue(RouletteConfigGroupWarning.firstTime("combat"), "首次落空应当留痕");
        assertFalse(RouletteConfigGroupWarning.firstTime("combat"), "同一个 #值 不应刷屏");
        assertFalse(RouletteConfigGroupWarning.firstTime("combat"));
        assertTrue(RouletteConfigGroupWarning.firstTime("dance"), "不同的 #值 应当各自留痕一次");
        assertFalse(RouletteConfigGroupWarning.firstTime("dance"));
    }

    @Test void emptyValueNeverClaimsFirstTime() {
        assertFalse(RouletteConfigGroupWarning.firstTime(null));
        assertFalse(RouletteConfigGroupWarning.firstTime(""));
    }

    @Test void messageNamesTheValueAndTheModel() {
        assertEquals(
                "[SM-ANIM] roulette entry '#combat' matches no config group in model 'alice'; the gear does nothing",
                RouletteConfigGroupWarning.message("combat", "alice"));
        // 传入带 # 的原始值也要归一成单层 #
        assertEquals(
                "[SM-ANIM] roulette entry '#combat' matches no config group in model 'alice'; the gear does nothing",
                RouletteConfigGroupWarning.message("#combat", "alice"));
        // 模型 id 缺失时不抛异常，文案仍可读
        assertEquals(
                "[SM-ANIM] roulette entry '#combat' matches no config group in model ''; the gear does nothing",
                RouletteConfigGroupWarning.message("combat", null));
    }
}
