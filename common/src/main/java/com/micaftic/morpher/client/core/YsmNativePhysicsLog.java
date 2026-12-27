package com.micaftic.morpher.client.core;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * YSM 原生发丝 / 丝带物理（YSM 的 C++ 侧）在 Sparkle Morpher 上的<b>降级可观测性</b>。
 *
 * <p>YSM 宿主用原生代码计算 {@code v.ribbonphy_*} / {@code v.L*} 这类「丝带物理变量」，
 * 再把结果写回绑定它们的骨骼；SPM 不实现这套 C++ 物理，这些变量恒为默认值，相关骨骼停在
 * 绑定姿态。以前这件事<b>一行日志都没有</b>，用户只看到「头发、丝带不会动」。这里在模型装配期
 * 扫一次已解析的表达式文本，按模型去重后打一条 WARN，说明降级存在。</p>
 *
 * <p>统计口径（第 1 项与 {@code tools/pack_audit.py} 的 {@code physics_channels} 同义，方便与体检报告
 * 对账；第 2、3 项是这里补充的，体检脚本不覆盖）：
 * <ol>
 *   <li><b>骨骼通道</b>：某个 clip 的某骨骼 rotation / position / scale 通道里，只要有一个关键帧的
 *       pre / post 表达式引用了物理变量，就算 1 条通道（同一变量在多个 clip 里出现会重复计数，
 *       因为那确实是多个被写死的通道）；</li>
 *   <li><b>时间线脚本</b>：YSM 常把整条丝带物理写在一个 clip 的 timeline 里，这里每个这样的 clip 只算
 *       1 条通道 —— 展开到变量名会把数量放大到没有意义（莉奈娅一条时间线就引用 700+ 个中间变量）；</li>
 *   <li><b>控制器表达式</b>：{@code animations} 权重、{@code transitions} 条件、{@code on_entry} /
 *       {@code on_exit} 里每条引用物理变量的脚本各算 1 条。</li>
 * </ol>
 * 覆盖不到的部分：已经写进模型的 <b>properties</b>（extra_animations / 配置表）只存片段名或数值，
 * 不含 molang；子实体（vehicle / projectile）不进这里，它们走各自的装配路径。</p>
 *
 * <p>另有第二类降级：控制器引用了 {@code hair_physics} 这类<b>物理专用 clip 而包里根本没定义</b>
 * （爱丽丝包就是这样，一个物理变量都没有，只有缺失的 {@code hair_physics}）。这种情况现有代码已经
 * 会把它替换成内置的 {@code empty}，这里额外补一条更明确的话，说明「那一层永远是空的」。</p>
 *
 * <p><b>2026-12-07 起：</b>本类仍然只做「可观测」，<b>统计口径与去重行为都没变</b>；唯一变化是告警文案
 * —— 这些通道已由 {@code client.animation.ribbon.RibbonPhysicsRuntime} 的宿主弹簧求解器接管
 * （读作者写在包里的 {@code v.L*_F/C/R} 参数表、{@code v.ribbonphy_v_d_l} 静止段向量与
 * {@code ysm.first_order} 响应时间），相关骨骼不再停在绑定姿态，所以不再说 “stay at bind pose”。</p>
 */
public final class YsmNativePhysicsLog {

    /**
     * YSM 原生丝带物理变量：{@code v.ribbonphy_<名字>}、{@code v.L12}、{@code v.LH3}、{@code v.LL7}，
     * 以及 {@code variable.} 写法（YSM 里两者同义）。大小写不敏感：真实包里出现过 {@code V.ribbonphy_is_riding}。
     */
    private static final Pattern PHYSICS_VARIABLE = Pattern.compile(
            "\\b(?:v|variable)\\.(?:ribbonphy_[A-Za-z0-9_]*|(?:LH|LL|L)\\d+)",
            Pattern.CASE_INSENSITIVE);

    /**
     * 「物理专用 clip」的名字特征。YSM 作者一般把整条发丝 / 丝带物理单独导成一个 clip，命名里带
     * {@code physics}（{@code hair_physics} / {@code Hair_Physics}）或 {@code ribbon}。
     */
    private static final Pattern PHYSICS_CLIP_NAME = Pattern.compile("physic|ribbon", Pattern.CASE_INSENSITIVE);

    /** 已打过「变量通道」日志的模型（进程内一次；模型重载 / 重复装配不重复打）。 */
    private static final Set<String> REPORTED_MODELS = ConcurrentHashMap.newKeySet();

    /** 已打过「物理 clip 缺失」日志的 model + clip 组合。 */
    private static final Set<String> REPORTED_MISSING_CLIPS = ConcurrentHashMap.newKeySet();

    private static final int DEDUPE_LIMIT = 4096;

    /** 测试注入点：只记录「将要打出的告警」，不去解析日志输出。生产环境为 null。 */
    @Nullable
    private static volatile Recorder recorder;

    private YsmNativePhysicsLog() {
    }

    /**
     * 告警收集器（测试用）。
     *
     * <p>去重已经在调用它之前完成，所以同一个模型装配两次只会有一次回调。</p>
     */
    public interface Recorder {
        /** 变量通道降级：{@code model} 引用了 {@code channels} 条原生物理通道。 */
        void variableChannels(String model, int channels, List<String> sampleVariables);

        /** 物理专用 clip 缺失：{@code model} 的控制器引用了未定义的 {@code clipName}。 */
        void missingPhysicsClip(String model, String clipName);
    }

    /** 装配期入口：{@code PlayerModelBundle} 构造完成后调用一次。 */
    public static void reportAssembly(
            @Nullable String model,
            @Nullable Map<String, ClipSpec> clips,
            @Nullable Map<String, ClipSpec> armClips,
            @Nullable Map<String, ControllerSpec> controllers) {
        List<RawYsmModel.RawAnimation> rawClips = new ArrayList<>();
        collectRawClips(clips, rawClips);
        collectRawClips(armClips, rawClips);
        List<RawYsmModel.RawControllerState> controllerStates = new ArrayList<>();
        if (controllers != null) {
            for (ControllerSpec controller : controllers.values()) {
                if (controller == null || controller.raw() == null || controller.raw().states == null) {
                    continue;
                }
                controllerStates.addAll(controller.raw().states);
            }
        }
        // 可解析的片段名以「发给 core 编译的那份 key 集」为准。decode 阶段被内核拒收的片段在这里
        // 仍算已定义 —— 那种情况已经由 HostAnimationAssets.reportDroppedClips 的 WARN 报过，不重复报。
        Set<String> resolvable = new LinkedHashSet<>();
        if (clips != null) {
            resolvable.addAll(clips.keySet());
        }
        reportRaw(model, rawClips, controllerStates, resolvable);
    }

    /**
     * 扫描 + 打日志的核心入口（包内可见，便于用裸 POJO 直接验证）。
     *
     * @param resolvableClipNames 装配期库里可解析的片段名；{@code null} 表示无法判定，跳过缺失判定
     * @return 统计到的物理通道条数
     */
    static int reportRaw(
            @Nullable String model,
            @Nullable Collection<RawYsmModel.RawAnimation> clips,
            @Nullable Collection<RawYsmModel.RawControllerState> controllerStates,
            @Nullable Set<String> resolvableClipNames) {
        String safeModel = (model == null || model.isBlank()) ? "unknown" : model;
        Count count = new Count();
        if (clips != null) {
            for (RawYsmModel.RawAnimation clip : clips) {
                countClip(clip, count);
            }
        }
        if (controllerStates != null) {
            for (RawYsmModel.RawControllerState state : controllerStates) {
                countControllerState(state, count);
            }
        }
        if (count.channels > 0 && addDedupe(REPORTED_MODELS, safeModel)) {
            YesSteveModel.LOGGER.warn(
                    "[SM-ANIM] YSM-native physics variables referenced by {}: {} channels; "
                            + "the host ribbon spring solver now takes these bones over",
                    safeModel, count.channels);
            Recorder sink = recorder;
            if (sink != null) {
                sink.variableChannels(safeModel, count.channels, List.copyOf(count.samples));
            }
        }
        reportMissingPhysicsClips(safeModel, controllerStates, resolvableClipNames);
        return count.channels;
    }

    /** 清空进程内去重表（测试之间互不影响）。 */
    static void clearDedupe() {
        REPORTED_MODELS.clear();
        REPORTED_MISSING_CLIPS.clear();
    }

    /** 注入告警收集器；传 {@code null} 取消。 */
    static void setRecorder(@Nullable Recorder sink) {
        recorder = sink;
    }

    // ── 缺失的物理专用 clip ───────────────────────────────────────────────

    private static void reportMissingPhysicsClips(
            String model,
            @Nullable Collection<RawYsmModel.RawControllerState> controllerStates,
            @Nullable Set<String> resolvableClipNames) {
        if (controllerStates == null || resolvableClipNames == null || controllerStates.isEmpty()) {
            return;
        }
        Set<String> referenced = new LinkedHashSet<>();
        for (RawYsmModel.RawControllerState state : controllerStates) {
            if (state == null || state.animations == null) {
                continue;
            }
            for (Map.Entry<String, String> entry : state.animations) {
                if (entry == null) {
                    continue;
                }
                String name = entry.getKey();
                if (name != null && !name.isBlank()) {
                    referenced.add(name);
                }
            }
        }
        for (String name : referenced) {
            if (!PHYSICS_CLIP_NAME.matcher(name).find() || resolvableClipNames.contains(name)) {
                continue;
            }
            if (!addDedupe(REPORTED_MISSING_CLIPS, model + '\u0000' + name)) {
                continue;
            }
            YesSteveModel.LOGGER.warn(
                    "[SM-ANIM] YSM-native physics clip '{}' is not defined by {}; that layer stays empty",
                    name, model);
            Recorder sink = recorder;
            if (sink != null) {
                sink.missingPhysicsClip(model, name);
            }
        }
    }

    // ── 统计 ─────────────────────────────────────────────────────────────

    /** 累计器：通道数 + 前几个变量名样本（只用于测试与排查，不进日志正文）。 */
    private static final class Count {
        private int channels;
        private final List<String> samples = new ArrayList<>(4);
        private static final int SAMPLE_LIMIT = 3;

        void hit(String variable) {
            this.channels++;
            if (variable != null && this.samples.size() < SAMPLE_LIMIT && !this.samples.contains(variable)) {
                this.samples.add(variable);
            }
        }
    }

    private static void countClip(@Nullable RawYsmModel.RawAnimation clip, Count count) {
        if (clip == null) {
            return;
        }
        if (clip.boneAnimations != null) {
            for (RawYsmModel.RawBoneAnimation bone : clip.boneAnimations) {
                if (bone == null) {
                    continue;
                }
                countChannel(bone.rotation, count);
                countChannel(bone.position, count);
                countChannel(bone.scale, count);
            }
        }
        // 时间线：整条 clip 只算 1 条通道（见类注释的口径说明）。
        if (clip.timelineEvents != null) {
            outer:
            for (RawYsmModel.RawTimelineEvent timeline : clip.timelineEvents) {
                if (timeline == null || timeline.events == null) {
                    continue;
                }
                for (String event : timeline.events) {
                    String variable = firstPhysicsVariable(event);
                    if (variable != null) {
                        count.hit(variable);
                        break outer;
                    }
                }
            }
        }
    }

    /** 一条骨骼通道（rotation / position / scale 之一）里只要有任意关键帧引用物理变量就算一条。 */
    private static void countChannel(@Nullable List<RawYsmModel.RawKeyframe> frames, Count count) {
        if (frames == null || frames.isEmpty()) {
            return;
        }
        for (RawYsmModel.RawKeyframe frame : frames) {
            if (frame == null) {
                continue;
            }
            String variable = firstPhysicsVariable(frame.postData);
            if (variable == null) {
                variable = firstPhysicsVariable(frame.preData);
            }
            if (variable != null) {
                count.hit(variable);
                return;
            }
        }
    }

    private static void countControllerState(@Nullable RawYsmModel.RawControllerState state, Count count) {
        if (state == null) {
            return;
        }
        countExpressions(state.animations, count);
        countExpressions(state.transitions, count);
        countScripts(state.onEntry, count);
        countScripts(state.onExit, count);
    }

    private static void countExpressions(
            @Nullable List<Map.Entry<String, String>> entries, Count count) {
        if (entries == null) {
            return;
        }
        for (Map.Entry<String, String> entry : entries) {
            if (entry == null) {
                continue;
            }
            String variable = firstPhysicsVariable(entry.getValue());
            if (variable != null) {
                count.hit(variable);
            }
        }
    }

    private static void countScripts(@Nullable List<String> scripts, Count count) {
        if (scripts == null) {
            return;
        }
        for (String script : scripts) {
            String variable = firstPhysicsVariable(script);
            if (variable != null) {
                count.hit(variable);
            }
        }
    }

    // ── 变量识别 ─────────────────────────────────────────────────────────

    private static @Nullable String firstPhysicsVariable(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Matcher matcher = PHYSICS_VARIABLE.matcher(text);
        return matcher.find() ? matcher.group() : null;
    }

    /**
     * 关键帧数据是 {@code Object[]{x, y, z}}，元素可能是数字数组、String 表达式或嵌套数组；
     * 这里只认带物理变量名的 String。
     */
    private static @Nullable String firstPhysicsVariable(@Nullable Object data) {
        if (data instanceof String text) {
            return firstPhysicsVariable(text);
        }
        if (data instanceof Object[] nested) {
            for (Object element : nested) {
                String variable = firstPhysicsVariable(element);
                if (variable != null) {
                    return variable;
                }
            }
        }
        return null;
    }

    // ── 去重 ─────────────────────────────────────────────────────────────

    private static boolean addDedupe(Set<String> sink, String key) {
        if (sink.size() > DEDUPE_LIMIT) {
            sink.clear();
        }
        return sink.add(key);
    }

    private static void collectRawClips(
            @Nullable Map<String, ClipSpec> clips, List<RawYsmModel.RawAnimation> out) {
        if (clips == null) {
            return;
        }
        for (ClipSpec clip : clips.values()) {
            if (clip != null && clip.raw() != null) {
                out.add(clip.raw());
            }
        }
    }
}
