package com.micaftic.morpher.client.model.core;

import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.ModelDocument.JsonArray;
import dev.spm.core.api.ModelDocument.JsonObject;
import dev.spm.core.api.ModelDocument.JsonValue;
import dev.spm.core.format.bbmodel.BbmodelControllerLibrary;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 内核 {@link BbmodelControllerLibrary} → 宿主 {@code RawAnimationController} 结构
 * （再由 {@code AnimationMapper.buildControllers} 变成 {@code ControllerSpec}，
 * 走 {@code ModelAssemblyFactory} 现有控制器槽与 {@code PlayerAnimationController}）。
 *
 * <h2>生效面（与内核声明一致）</h2>
 * <ul>
 *   <li>状态与状态里的动画列表 + 每项作者权重
 *       （{@code "animations": ["a", {"b": 0.5}]}）→ 宿主 {@code BlendEntry}（权重作为 Molang 文本）；</li>
 *   <li>转移：数组 {@code {target: condition}} / map / 裸状态名（无条件），按作者顺序求值，
 *       第一个满足者生效；无条件转移在宿主侧写成常量表达式 {@code "1"}；</li>
 *   <li>{@code initial_state}，缺失时取内核选定的第一个状态。</li>
 * </ul>
 *
 * <h2>内核明确声明「不执行」的部分：这里显式记录，不静默</h2>
 * {@code blend_transition}/{@code blend_via_shortest_path}、状态级 {@code sound_effects}/
 * {@code particle_effects}、{@code on_entry}/{@code on_exit} 命令列表：
 * {@link BbmodelControllerLibrary} 的 javadoc 声明这些字段只归档、不执行，因此内核的
 * {@code Controller}/{@code State}/{@code Transition} 里根本没有对应访问器。适配层不会去
 * {@code metadata} 里再翻它们（那就是重造 legacy 解析），而是把「作者写过、本轮不生效」的
 * 字段名收集进 {@link Adapted#declaredUnsupported()}，由调用方记一条日志、由测试断言它非空，
 * 保证这是**显式**降级而不是静默丢失。
 */
public final class CoreControllerAdapter {

    /** 转移条件缺失时使用的常量表达式：宿主控制器求值器只接受 Molang 文本。 */
    private static final String ALWAYS_TRUE = "1";

    /** 内核声明不执行、但作者可能写过的控制器字段（仅用于「显式记录」，不影响求值）。 */
    private static final List<String> DECLARED_UNSUPPORTED = List.of(
            "blend_transition", "blend_via_shortest_path", "sound_effects", "particle_effects",
            "on_entry", "on_exit");

    private CoreControllerAdapter() {
    }

    /**
     * 适配一份文档的全部控制器。
     *
     * @param document 内核模型文档
     * @param library  {@link CoreModelSource#controllerLibrary()} 的产出
     * @return 宿主控制器文件（可直接进 {@code RawMainEntity.animationControllerFiles}）+ 降级记录
     */
    public static Adapted adapt(ModelDocument document, BbmodelControllerLibrary library) {
        var file = new com.micaftic.morpher.resource.pojo.RawYsmModel.RawAnimationControllerFile();
        file.name = "animation_controllers";
        // 与 legacy 的控制器文件一样需要一个稳定 hash；内核控制器名有序，用它做稳定标识。
        file.hash = String.join("|", library.names());
        Set<String> unsupported = new LinkedHashSet<>();
        for (String name : library.names()) {
            var controller = library.controller(name);
            var raw = new com.micaftic.morpher.resource.pojo.RawYsmModel.RawAnimationController();
            raw.animationName = name;
            raw.initialState = controller.initialState();
            for (var state : controller.states().values()) {
                var rawState = new com.micaftic.morpher.resource.pojo.RawYsmModel.RawControllerState();
                rawState.name = state.name();
                for (var clipWeight : state.animations()) {
                    double weight = clipWeight.weight();
                    String blend = weight == 1.0 || !Double.isFinite(weight) ? "" : Double.toString(weight);
                    rawState.animations.add(Map.entry(clipWeight.clip(), blend));
                }
                for (var transition : state.transitions()) {
                    String condition = transition.condition() == null ? ALWAYS_TRUE : transition.condition();
                    rawState.transitions.add(Map.entry(transition.targetState(), condition));
                }
                raw.states.add(rawState);
            }
            file.controllers.put(name, raw);
        }
        collectDeclaredUnsupported(document, unsupported);
        return new Adapted(file, Set.copyOf(unsupported), library.names());
    }

    /**
     * 只读扫描 {@code metadata.animation_controllers} 里「作者写过但内核不执行」的字段名。
     *
     * <p>这不是语义解析：只判断字段是否存在（{@code containsKey}），值一概不读，
     * 目的仅仅是让降级在日志与测试里可见。</p>
     */
    private static void collectDeclaredUnsupported(ModelDocument document, Set<String> into) {
        if (document.metadata() == null) {
            return;
        }
        JsonValue raw = document.metadata().get("animation_controllers");
        List<JsonValue> controllers = raw instanceof JsonArray array ? array.values() : List.of();
        for (JsonValue element : controllers) {
            if (!(element instanceof JsonObject controller)) {
                continue;
            }
            if (!(controller.get("states") instanceof JsonObject states)) {
                continue;
            }
            for (int index = 0; index < states.size(); index++) {
                if (!(states.value(index) instanceof JsonObject state)) {
                    continue;
                }
                for (String field : DECLARED_UNSUPPORTED) {
                    if (state.get(field) != null) {
                        into.add(field);
                    }
                }
            }
        }
    }

    /**
     * 适配结果。
     *
     * @param file                宿主控制器文件
     * @param declaredUnsupported 作者写过、内核声明不执行的字段名（空集表示没有降级）
     * @param names               控制器名（与内核一致，按作者顺序）
     */
    public record Adapted(com.micaftic.morpher.resource.pojo.RawYsmModel.RawAnimationControllerFile file,
                          Set<String> declaredUnsupported, List<String> names) {
        public Adapted {
            names = List.copyOf(names);
        }

        public boolean isEmpty() {
            return this.file.controllers.isEmpty();
        }

        /** 降级日志用的一行文本；没有降级时返回 {@code null}。 */
        public String unsupportedSummary() {
            return this.declaredUnsupported.isEmpty() ? null
                    : "authored controller field(s) not executed by the kernel: " + this.declaredUnsupported;
        }
    }

    /** 便捷：只取控制器映射（供 {@code AnimationMapper.buildControllers} 直接消费）。 */
    public static Map<String, com.micaftic.morpher.resource.pojo.RawYsmModel.RawAnimationController>
    controllerMap(Adapted adapted) {
        return new LinkedHashMap<>(adapted.file().controllers);
    }

    /** 便捷：空适配结果（没有控制器时用）。 */
    public static Adapted empty() {
        var file = new com.micaftic.morpher.resource.pojo.RawYsmModel.RawAnimationControllerFile();
        file.name = "animation_controllers";
        file.hash = "";
        return new Adapted(file, Set.of(), new ArrayList<>());
    }
}
