package com.micaftic.morpher.core.gui.molang;

import java.util.List;

/**
 * radio（下拉单选）读取值的解析规则。
 *
 * <p>对齐原版 YSM {@code AnimationRouletteScreen#radioIndex}：把读到的数值四舍五入成索引，
 * <b>越界就返回 -1</b>（一个都不选中），而不是钳到首/末项。钳位的错误行为可以在共用同一个
 * {@code v.roaming.index22} 的两个 radio 上直接看到：{@code 待机动画} 有 5 项、
 * {@code 真实相机辅助绑定} 有 2 项，选完待机第 4/5 项再打开后者，会被错误地显示成「开」并高亮。</p>
 *
 * <p>{@code range} / {@code checkbox} 不走这里：它们各自读 double / boolean，不受索引越界影响。</p>
 */
public final class RadioIndex {

    /** 无选中：索引越界（原版 YSM 用 -1 表示「一项都不选中」）。 */
    public static final int NONE = -1;

    /** 无选中时折叠按钮上显示的占位文本（原版 UI 是并排的勾选框，天然没有「当前值」文本）。 */
    public static final String NONE_LABEL = "—";

    private RadioIndex() {
    }

    /**
     * 把 Molang 读到的数值解析成 label 索引。
     *
     * @param value      读到的原始值（null 视为 0，与 {@code MolangOption.ofIndex} 的初始缓存一致）
     * @param labelCount label 数量
     * @return {@code 0..labelCount-1}；越界返回 {@link #NONE}
     */
    public static int resolve(Integer value, int labelCount) {
        int index = value == null ? 0 : value;
        return index >= 0 && index < labelCount ? index : NONE;
    }

    /** label 文本；无选中（或越界）返回占位符，调用方据此不画选中框。 */
    public static String labelAt(List<String> labels, int index) {
        if (index < 0 || index >= labels.size()) {
            return NONE_LABEL;
        }
        return labels.get(index);
    }

    /** 渲染层是否应当画选中态。 */
    public static boolean isSelected(int index) {
        return index != NONE;
    }
}
