package com.micaftic.morpher.client.model.core;

import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.ModelDocument.JsonArray;
import dev.spm.core.api.ModelDocument.JsonBoolean;
import dev.spm.core.api.ModelDocument.JsonNumber;
import dev.spm.core.api.ModelDocument.JsonObject;
import dev.spm.core.api.ModelDocument.JsonString;
import dev.spm.core.api.ModelDocument.JsonValue;
import dev.spm.core.format.bbmodel.BbmodelControllerLibrary;

import java.math.BigDecimal;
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
 * <h2>生效面</h2>
 * <ul>
 *   <li>状态与状态里的动画列表 + 每项作者权重
 *       （{@code "animations": ["a", {"b": 0.5}]}）→ 宿主 {@code BlendEntry}（权重作为 Molang 文本）；</li>
 *   <li>转移：数组 {@code {target: condition}} / map / 裸状态名（无条件），按作者顺序求值，
 *       第一个满足者生效；无条件转移在宿主侧写成常量表达式 {@code "1"}；</li>
 *   <li>{@code initial_state}，缺失时取内核选定的第一个状态；</li>
 *   <li><b>作者 JSON 里读回的状态字段</b>：{@code blend_transition}（秒数，或
 *       {@code time → weight} 曲线）、{@code blend_transitions}（曲线）、
 *       {@code blend_via_shortest_path}（bool）、{@code on_entry} / {@code on_exit}（脚本数组）、
 *       {@code sound_effects}。</li>
 * </ul>
 *
 * <h2>为什么这些字段必须从 {@code metadata} 里读</h2>
 * 内核运行期**执行**这些字段：{@code PoseControllerDefinition.decode} 接受的 state 字段就是
 * {@code animations / transitions / on_entry / on_exit / blend_transition / blend_transitions /
 * sound_effects / blend_via_shortest_path}，并落到 {@code ControllerDefinition.State}
 * （{@code blendSeconds} / {@code blendCurve} / {@code onEntry} / {@code onExit}）。但内核
 * **编译期**暴露的 {@link BbmodelControllerLibrary.State} 只带
 * {@code name / animations / transitions} 三个访问器——它的职责是「求值状态机」，不是搬运
 * 作者的混合与脚本声明。适配层因此按 controller → state 去 {@code document.metadata()} 的
 * 原始 {@code animation_controllers} 里取值，形状与 legacy YSM 路径
 * （{@code YSMFolderDeserializer}）完全一致，脚本字符串照原样交给
 * {@code AnimationMapper} → {@code HostMolangScript} 那条同一条编译通道
 * （再由 {@code HostAnimationAssets.controllerToCoreJson} 的 {@code safeExprJson} /
 * {@code sanitizeTimelineScript} 做内核 JSON 写出与坏语句抢救）。
 *
 * <p>丢掉这些字段的真实后果（已实测）：作者写 {@code on_entry: ["v.hold_sword=false;"]}
 * 不执行 → 退出条件读的变量永不成立 → 使用/挥击结束状态永不出栈
 * （「使用工具后动画不重置」）。</p>
 *
 * <h2>仍然不执行的字段</h2>
 * {@code particle_effects}：内核 {@code PoseControllerDefinition.decode} 的 state 白名单里没有它，
 * 写进内核 JSON 会让整份控制器以 {@code UNSUPPORTED} 失败，因此**只记录、不搬运**，
 * 由 {@link Adapted#declaredUnsupported()} 显式报告（不让它静默消失）。
 */
public final class CoreControllerAdapter {

    /** 转移条件缺失时使用的常量表达式：宿主控制器求值器只接受 Molang 文本。 */
    private static final String ALWAYS_TRUE = "1";

    /**
     * 内核执行端拿不到、因此只记录不搬运的控制器字段。
     *
     * <p>{@code sound_effects} 不在此列：{@code PoseControllerDefinition.decode} 会把 state 的
     * {@code sound_effects} 解成音效名列表（{@code PoseControllerDefinition.sounds}），
     * 宿主 {@code HostAnimationAssets.controllerToCoreJson} 也已经写出该字段。</p>
     */
    private static final List<String> DECLARED_UNSUPPORTED = List.of("particle_effects");

    private CoreControllerAdapter() {
    }

    /**
     * 适配一份文档的全部控制器。
     *
     * @param document 内核模型文档
     * @param library  {@link CoreModelSource#controllerLibrary()} 的产出
     * @return 宿主控制器文件（可直接进 {@code RawMainEntity.animationControllerFiles}）+ 降级/恢复记录
     */
    public static Adapted adapt(ModelDocument document, BbmodelControllerLibrary library) {
        var file = new com.micaftic.morpher.resource.pojo.RawYsmModel.RawAnimationControllerFile();
        file.name = "animation_controllers";
        // 与 legacy 的控制器文件一样需要一个稳定 hash；内核控制器名有序，用它做稳定标识。
        file.hash = String.join("|", library.names());
        Map<String, Map<String, JsonObject>> authored = authoredStates(document);
        Set<String> recovered = new LinkedHashSet<>();
        Set<String> unsupported = new LinkedHashSet<>();
        for (String name : library.names()) {
            var controller = library.controller(name);
            var raw = new com.micaftic.morpher.resource.pojo.RawYsmModel.RawAnimationController();
            raw.animationName = name;
            raw.initialState = controller.initialState();
            Map<String, JsonObject> authoredStates = authored.getOrDefault(name, Map.of());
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
                JsonObject authoredState = authoredStates.get(state.name());
                if (authoredState != null) {
                    applyAuthoredState(authoredState, rawState, recovered);
                }
                raw.states.add(rawState);
            }
            file.controllers.put(name, raw);
        }
        collectDeclaredUnsupported(authored, unsupported);
        return new Adapted(file, Set.copyOf(unsupported), Set.copyOf(recovered), library.names());
    }

    /**
     * 把作者 state 里「内核执行端支持、但编译期访问器不给」的字段搬进宿主 raw。
     *
     * <p>读法逐字段对齐 {@code YSMFolderDeserializer.parseControllers}：{@code blend_transition}
     * 是数字时按秒，是对象时按曲线；{@code blend_transitions} 一律按曲线；
     * {@code blend_via_shortest_path} 走 bool；{@code on_entry} / {@code on_exit} 是字符串数组，
     * 字符串**原样**进 raw（不在这里预编译，交给宿主既有的那条 Molang 编译通道）。</p>
     *
     * @param authored  作者写的那份 state 对象
     * @param into      宿主 raw state（就地填）
     * @param recovered 收集「真的搬到内核 JSON 里」的字段名（值为空/零时不算搬过去）
     */
    private static void applyAuthoredState(
            JsonObject authored,
            com.micaftic.morpher.resource.pojo.RawYsmModel.RawControllerState into,
            Set<String> recovered) {
        JsonValue declaredCurve = authored.get("blend_transitions");
        JsonValue declaredScalar = authored.get("blend_transition");
        if (declaredCurve instanceof JsonObject curve && readBlendCurve(curve, into.blendTransitions)) {
            recovered.add("blend_transitions");
        }
        if (declaredScalar instanceof JsonNumber number) {
            float seconds = (float) number.value();
            if (Float.isFinite(seconds)) {
                into.blendTransitionValue = seconds;
                if (seconds > 0.0f) {
                    recovered.add("blend_transition");
                }
            }
        } else if (declaredScalar instanceof JsonObject curve && !(declaredCurve instanceof JsonObject)
                && readBlendCurve(curve, into.blendTransitions)) {
            // 历史投射与手写 JSON 都曾把点曲线写在标量字段名下；与 YSMFolderDeserializer 一致，
            // 两者都存在时 blend_transitions 优先，标量不再覆盖曲线。
            recovered.add("blend_transition");
        }
        if (authored.get("blend_via_shortest_path") instanceof JsonBoolean shortest && shortest.value()) {
            into.blendViaShortestPath = true;
            recovered.add("blend_via_shortest_path");
        }
        if (readScriptList(authored.get("on_entry"), into.onEntry)) {
            recovered.add("on_entry");
        }
        if (readScriptList(authored.get("on_exit"), into.onExit)) {
            recovered.add("on_exit");
        }
        if (readSoundList(authored.get("sound_effects"), into.soundEffects)) {
            recovered.add("sound_effects");
        }
    }

    /**
     * 读 {@code {seconds: outgoing_weight}} 曲线，跳过非有限数字的点。
     *
     * <p>重复时间键取后写（{@code "0"} 与 {@code "0.0"} 解析到同一个 float），与 legacy
     * {@code YSMFolderDeserializer.readBlendCurve} 的 {@code map.put} 同语义。</p>
     *
     * @return 是否至少放进一个点（只有真的放进去了才算「恢复」）
     */
    private static boolean readBlendCurve(JsonObject curve, Map<Float, Float> into) {
        boolean added = false;
        for (int index = 0; index < curve.size(); index++) {
            String key = curve.key(index);
            JsonValue value = curve.value(index);
            if (key == null || !(value instanceof JsonNumber number)) {
                continue;
            }
            float time;
            try {
                time = Float.parseFloat(key.trim());
            } catch (NumberFormatException unplaceable) {
                // 非数字键放不上曲线；同一个 state 的其它点照常读取。
                continue;
            }
            float weight = (float) number.value();
            if (!Float.isFinite(time) || !Float.isFinite(weight)) {
                continue;
            }
            into.put(time, weight);
            added = true;
        }
        return added;
    }

    /**
     * 读 {@code on_entry} / {@code on_exit} 脚本列表。
     *
     * <p>数组形状是唯一实测形状（真机包：{@code "on_entry": ["v.sword_a=1;"]}）；单字符串也接受，
     * 因为手写控制器里出现过。非标量项（对象/数组）跳过：把 JSON 文本当 Molang 喂下去只会让
     * 整份控制器在第一次编译时失败，跳过与「先失败再抢救」的最终结果相同，但不会连累同状态
     * 里其它合法语句。</p>
     *
     * @return 是否读到至少一条脚本
     */
    private static boolean readScriptList(JsonValue raw, List<String> into) {
        boolean added = false;
        if (raw instanceof JsonArray array) {
            for (JsonValue entry : array.values()) {
                String script = scriptText(entry);
                if (!script.isBlank()) {
                    into.add(script);
                    added = true;
                }
            }
        } else {
            String script = scriptText(raw);
            if (!script.isBlank()) {
                into.add(script);
                added = true;
            }
        }
        return added;
    }

    /** 标量 JSON → 脚本文本；与 legacy {@code YsmJsonSupport.getJsonString} 对原始字符串的处理一致。 */
    private static String scriptText(JsonValue raw) {
        if (raw instanceof JsonString text) {
            return text.value();
        }
        if (raw instanceof JsonNumber number) {
            return BigDecimal.valueOf(number.value()).stripTrailingZeros().toPlainString();
        }
        if (raw instanceof JsonBoolean bool) {
            return bool.value() ? "true" : "false";
        }
        return "";
    }

    /**
     * 读 {@code sound_effects}：字符串名或 {@code {"effect": "..."}}（两种形状内核都接受）。
     *
     * @return 是否读到至少一个非空音效名
     */
    private static boolean readSoundList(JsonValue raw, List<String> into) {
        boolean added = false;
        if (raw instanceof JsonArray array) {
            for (JsonValue entry : array.values()) {
                String effect = "";
                if (entry instanceof JsonObject object) {
                    if (object.get("effect") instanceof JsonString name) {
                        effect = name.value();
                    }
                } else {
                    effect = scriptText(entry);
                }
                if (!effect.isBlank()) {
                    into.add(effect);
                    added = true;
                }
            }
        } else if (raw instanceof JsonString single && !single.value().isBlank()) {
            into.add(single.value());
            added = true;
        }
        return added;
    }

    /**
     * 作者原始 {@code animation_controllers} → {@code controller 名 → state 名 → state 对象}。
     *
     * <p>只做结构索引，不解释语义。两种容器形状都吃：bbmodel 工程把作者原文整份当 metadata
     * 归档，因此是数组 {@code [{"name": ..., "states": {...}}]}；内核 YSM 投射（
     * {@code HistoricalSceneProjection} / {@code RawYsmParser}）则是
     * {@code {"<controller 名>": {"states": {...}}}} 对象。名称一律原样使用，绝不改写。</p>
     */
    private static Map<String, Map<String, JsonObject>> authoredStates(ModelDocument document) {
        Map<String, Map<String, JsonObject>> authored = new LinkedHashMap<>();
        if (document == null || document.metadata() == null) {
            return authored;
        }
        JsonValue raw = document.metadata().get("animation_controllers");
        if (raw instanceof JsonArray array) {
            for (JsonValue element : array.values()) {
                if (!(element instanceof JsonObject controller)) {
                    continue;
                }
                String name = controller.get("name") instanceof JsonString text ? text.value()
                        : "controller_" + authored.size();
                putAuthoredStates(authored, name, controller.get("states"));
            }
        } else if (raw instanceof JsonObject map) {
            for (int index = 0; index < map.size(); index++) {
                if (map.value(index) instanceof JsonObject controller) {
                    putAuthoredStates(authored, map.key(index), controller.get("states"));
                }
            }
        }
        return authored;
    }

    private static void putAuthoredStates(
            Map<String, Map<String, JsonObject>> authored, String controller, JsonValue states) {
        if (!(states instanceof JsonObject stateMap) || controller == null || controller.isBlank()) {
            return;
        }
        Map<String, JsonObject> byName = authored.computeIfAbsent(controller, ignored -> new LinkedHashMap<>());
        for (int index = 0; index < stateMap.size(); index++) {
            if (stateMap.value(index) instanceof JsonObject state) {
                byName.putIfAbsent(stateMap.key(index), state);
            }
        }
    }

    /**
     * 扫描作者 state 里内核执行端仍然拿不到的字段名（{@link #DECLARED_UNSUPPORTED}）。
     *
     * <p>只判断字段是否存在，值一概不读——这些字段不搬运，所以也没有值可读；目的是让「仍然不生效」
     * 在日志与测试里可见，而不是默默消失。复用已经建好的结构索引，不重复扫 metadata。</p>
     */
    private static void collectDeclaredUnsupported(
            Map<String, Map<String, JsonObject>> authored, Set<String> into) {
        for (Map<String, JsonObject> states : authored.values()) {
            for (JsonObject state : states.values()) {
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
     * @param declaredUnsupported 作者写过、内核执行端仍拿不到的字段名（空集表示没有残留降级）
     * @param recoveredFields     已从作者 JSON 搬回宿主 raw 的字段名
     * @param names               控制器名（与内核一致，按作者顺序）
     */
    public record Adapted(com.micaftic.morpher.resource.pojo.RawYsmModel.RawAnimationControllerFile file,
                          Set<String> declaredUnsupported, Set<String> recoveredFields, List<String> names) {
        public Adapted {
            names = List.copyOf(names);
        }

        public boolean isEmpty() {
            return this.file.controllers.isEmpty();
        }

        /**
         * 仍然不生效的降级摘要；没有残留降级时返回 {@code null}。
         *
         * <p>与 {@link #recoveredSummary()} 分开：这里是要玩家/作者看见的 WARN，
         * 恢复是正常的搬运记录，走 DEBUG。</p>
         */
        public String unsupportedSummary() {
            return this.declaredUnsupported.isEmpty() ? null
                    : "authored controller field(s) still not executable by the kernel (archived only, not "
                    + "carried into the kernel state graph): " + this.declaredUnsupported;
        }

        /** 已从作者 JSON 恢复的字段摘要；什么都没恢复时返回 {@code null}。 */
        public String recoveredSummary() {
            return this.recoveredFields.isEmpty() ? null
                    : "recovered authored controller field(s) from the source JSON: " + this.recoveredFields;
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
        return new Adapted(file, Set.of(), Set.of(), new ArrayList<>());
    }
}
