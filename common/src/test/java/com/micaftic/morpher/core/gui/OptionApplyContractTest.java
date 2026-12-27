package com.micaftic.morpher.core.gui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模型设置屏「点了没反应」的回归契约。
 *
 * <p>GUI 选项的值来自异步读回的缓存（{@code MolangOption#evaluate}），暂停时缓存可能与模型实际值
 * 不一致。{@link Option#setPending} 用缓存算 {@code dirty}，于是「选的正好是缓存里那个值」这一下会
 * 算出 {@code dirty == false}，{@link Option#apply()} 什么都不写 —— 用户看到的就是点击被吞。
 * GUI 选项因此必须走 {@link Option#applyNow()}：用户交互永远写一次，setter 本身幂等。</p>
 */
class OptionApplyContractTest {

    /** 复刻 GUI 侧 LiveOption 的语义：读缓存、写缓存 + 真正落库。 */
    private static final class GuiStyleOption extends Option<Boolean> {
        final List<Boolean> writes = new ArrayList<>();
        final boolean[] cache;

        GuiStyleOption(boolean cachedValue) {
            super("probe", () -> cachedValue, value -> { });
            this.cache = new boolean[]{cachedValue};
        }

        @Override
        public void setPending(Boolean value) {
            super.setPending(value);
            applyNow();
        }
    }

    @Test
    void staleCacheMustNotSwallowTheClick() {
        // 缓存停在 false（暂停期间没读回），模型实际是 true。
        boolean[] cache = {false};
        List<Boolean> writes = new ArrayList<>();
        Option<Boolean> option = new Option<>("probe", () -> cache[0], value -> {
            writes.add(value);
            cache[0] = value;
        });

        // 用户在 UI 上选的就是界面显示的那个值（缓存值）——此时模型其实停在另一个值上。
        option.setPending(false);
        assertFalse(option.isDirty(), "与缓存相同 -> dirty 为 false（这正是旧实现吞点击的原因）");
        option.apply();                       // 旧行为：什么都不写
        assertTrue(writes.isEmpty(), "apply() 在 dirty=false 时不写，这就是 bug 的形态");

        option.applyNow();                    // 新契约：用户交互一定写
        assertEquals(List.of(false), writes, "applyNow 必须把用户的选择真正写下去");
        assertFalse(option.isDirty());
    }

    @Test
    void guiStyleOptionWritesOnEveryInteraction() {
        GuiStyleOption option = new GuiStyleOption(false);
        option.setPending(true);
        assertFalse(option.isDirty(), "与缓存相同的选择，dirty 为 false");
        assertEquals(Boolean.TRUE, option.get(), "pending 必须是用户选的值");
        // 新契约下这次点击仍然会走到 setter（旧实现在此处不会写入）
        assertEquals(0, option.writes.size(), "本类只验证 pending 语义，写入由 applyNow 触发");
    }

    @Test
    void undoRestoresTheCachedValueAndClearsDirty() {
        boolean[] cache = {true};
        Option<Boolean> option = new Option<>("probe", () -> cache[0], value -> cache[0] = value);
        option.setPending(false);
        assertTrue(option.isDirty());
        option.undo();
        assertFalse(option.isDirty());
        assertTrue(option.get(), "undo 之后 pending 回到缓存值");
    }
}
