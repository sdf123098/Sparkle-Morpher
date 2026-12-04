package com.micaftic.morpher.client.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Timeline 脚本的<b>逐语句抢救</b>。
 *
 * <p>背景（真实模型 Trissy_特莉丝）：一段物理脚本里只有一条语句写错（多了一个右括号，
 * {@code v.MBreast_v0dot=v.MBreast_vertical_speed-v.MBreast_v0)/v.time;}）。spm-core 把整段
 * timeline 当作<b>一个</b> sequence 解析，遇到第一条坏语句就抛；
 * {@code PoseAnimationLibrary.fromModel} 随之拒绝整条 clip，整段物理（包括同一段里合法的
 * {@code v.time=1/60}）全部不执行。宿主把这个未定义的 {@code v.time} 读成 0，
 * 于是所有 {@code /v.time} 变成除零，累加器被推到 1e3 量级 —— 表现为「头发乱飘」。</p>
 *
 * <p>这个测试锁的行为：**详情整段被拒时，逐条合法的语句必须被保留**，使同一段里
 * {@code v.time=1/60} 仍然生效；而不是把整段脚本一起丢掉。</p>
 */
class TimelineScriptSalvageTest {

    /** 一条合法语句，与坏语句同处一段。 */
    private static final String GOOD_TIME_STEP = "v.time=1/60;";

    /** 真实的坏语句：多一个右括号。 */
    private static final String BAD_STATEMENT =
            "v.MBreast_v0dot=v.MBreast_vertical_speed-v.MBreast_v0)/v.time;";

    /** 另一条合法语句，坏语句之后。 */
    private static final String GOOD_AFTER = "v.MBreast_v0=v.MBreast_vertical_speed;";

    @Test
    void keepsGoodStatementsWhenTheWholeScriptIsRejected() {
        String script = GOOD_TIME_STEP + "\n" + BAD_STATEMENT + "\n" + GOOD_AFTER;

        String sanitized = HostAnimationAssets.sanitizeTimelineScriptForTest(script, true);

        assertNotNull(sanitized, "整段被拒时不能返回 null；至少合法语句要活下来");
        assertTrue(sanitized.contains("v.time=1/60"),
                "时间步必须保留，否则同一段里所有 /v.time 都会除零。实际：" + sanitized);
        assertTrue(sanitized.contains("v.MBreast_v0=v.MBreast_vertical_speed"),
                "坏语句之后的合法语句也必须保留。实际：" + sanitized);
        assertFalse(sanitized.contains("v.MBreast_v0dot=v.MBreast_vertical_speed-v.MBreast_v0)"),
                "坏语句本身不能原样留下。实际：" + sanitized);
    }

    @Test
    void leavesAValidScriptUntouched() {
        String script = GOOD_TIME_STEP + "\n" + "v.MBreast_v0dot=(v.MBreast_vertical_speed-v.MBreast_v0)/v.time;";

        String sanitized = HostAnimationAssets.sanitizeTimelineScriptForTest(script, true);

        assertNotNull(sanitized);
        assertTrue(sanitized.contains("v.time=1/60"));
        assertTrue(sanitized.contains("v.MBreast_v0dot=(v.MBreast_vertical_speed-v.MBreast_v0)/v.time"));
    }

    @Test
    void unbalancedParenIsRepairedNotDropped() {
        // normalizeLegacyMolang 的 balanceParens 会丢掉多余的右括号，所以这条「多一个 )」的语句
        // 在单条层面是**可修复**的，会变成 `...-v.MBreast_v0/v.time`（合法但语义被改）。
        // 这是宿主既有的宽容策略，不属于本测试要锁的行为；这里只把它记录下来，
        // 说明「坏括号」本身不会导致整段丢失 —— 整段丢失另有原因（见类注释与 C 方案）。
        String sanitized = HostAnimationAssets.sanitizeTimelineScriptForTest(BAD_STATEMENT, true);
        assertNotNull(sanitized, "多一个右括号应被 balanceParens 修成合法语句，而不是整段丢弃");
        assertFalse(sanitized.contains(")/v.time"),
                "多余的右括号必须被去掉。实际：" + sanitized);
    }

    @Test
    void sanitizeOffPreservesOriginalText() {
        String script = GOOD_TIME_STEP + "\n" + BAD_STATEMENT;
        String sanitized = HostAnimationAssets.sanitizeTimelineScriptForTest(script, false);
        assertNotNull(sanitized);
        assertTrue(sanitized.contains("v.time=1/60"));
    }
}
