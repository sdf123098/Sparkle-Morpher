package com.micaftic.morpher.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * YSM 配置表单（部件开关）生效时机契约。
 *
 * <p>2.3.x（geckolib 旧内核）在用户改一个 checkbox/range/radio 时是<b>立即求值</b>的；
 * 2.4 的 {@code HostAnimationProcessor.execute} 只把表达式排进 {@code pendingExpressions}，
 * 要等下一次动画求值（{@code tickAnimation -> runPending}）才执行。模型设置屏打开时单机会暂停、
 * 或者该 animatable 本帧不再求值，于是点了没有任何变化，看起来就是「部件切换不显示」。</p>
 *
 * <p>契约：{@code MolangOption.execute} 必须在写入后同步触发一次求值，把排队赋值立即落表。</p>
 */
class ConfigFormImmediateApplyTest {

    @Test
    void configFormWritesApplyWithoutWaitingForTheNextAnimationTick() throws IOException {
        String source = RepoSourceLookup.readSource(
                "com/micaftic/morpher/core/gui/molang/MolangOption.java");
        int write = source.indexOf("animatable.executeExpression(script, true, false, null);");
        int apply = source.indexOf("applyPendingNow(animatable);");
        assertTrue(write > 0, "the config form must still queue the assignment through executeExpression");
        assertTrue(apply > write, "the queued assignment must be applied right after the write, not on the next tick");
        assertTrue(source.contains("animatable.processAnimation(0.0f)"),
                "the immediate apply must reuse the normal evaluation path (processAnimation)");
    }
}
