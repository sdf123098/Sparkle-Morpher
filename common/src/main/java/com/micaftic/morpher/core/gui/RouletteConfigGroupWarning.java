package com.micaftic.morpher.core.gui;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 轮盘「齿轮」落空时的告警去重与文案。
 *
 * <p>轮盘条目值形如 {@code #combat}，指向 {@code extra_animation_buttons} 里的配置组；
 * 该配置组不存在时点击齿轮不会有任何反应（运行层降级却被静默吞掉）。
 * 为满足「运行层降级必须可观测」，这里按 {@code #值} 在进程内去重，
 * 同一个值只允许调用方打一次 WARN，不改变点击行为。</p>
 *
 * <p>本类只做纯逻辑（去重 + 文案），日志由调用方用 {@code YesSteveModel.LOGGER} 输出，
 * 便于单元测试直接验证。</p>
 */
final class RouletteConfigGroupWarning {

    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    private RouletteConfigGroupWarning() {
    }

    /**
     * 登记一次落空；返回 true 表示这是该 {@code #值} 在本进程内第一次出现，
     * 调用方据此决定是否打印 WARN。
     */
    static boolean firstTime(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        return REPORTED.add(value);
    }

    /**
     * 拼接告警文案，形如
     * {@code [SM-ANIM] roulette entry '#combat' matches no config group in model 'mymodel'; the gear does nothing}。
     */
    static String message(String value, String model) {
        String name = value == null ? "" : value;
        if (name.startsWith("#")) {
            name = name.substring(1);
        }
        String modelName = model == null ? "" : model;
        return "[SM-ANIM] roulette entry '#" + name + "' matches no config group in model '"
                + modelName + "'; the gear does nothing";
    }

    /** 测试用：清空去重表，避免用例之间相互影响。 */
    static void resetForTests() {
        REPORTED.clear();
    }
}
