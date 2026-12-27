package com.micaftic.morpher.client.animation.ribbon;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.Skeleton;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把「作者写在包里的物理参数」读成 {@link RibbonPhysicsSpec}。
 *
 * <p>解析对象只有三处，全部来自解密后的 YSM 包本身（不需要任何原生实现）：</p>
 *
 * <h2>1. 骨骼通道公式</h2>
 * <p>{@code bones.<骨骼>.rotation} 的每个分量若引用了物理变量，就把这条骨骼登记为物理通道，
 * 三个分量原文交给 {@link RibbonExpression} 编译。真实样例：</p>
 * <pre>
 * "LeftMahua":    ["-v.ribbonphy_LeftMahua_rot.x", "-v.ribbonphy_LeftMahua_rot.y", "v.ribbonphy_LeftMahua_rot.z"]
 * "BagA":         ["-(v.L1_P0+v.L2_P0)*0.5", "v.L3_P0/6", "v.L3_P0/6"]
 * "LeftBraids2":  ["-v.LH1_P1", 0.0, "-v.LL1_p1"]
 * </pre>
 * <p>同一骨骼在多个 clip 里各写一份时取 <b>clip 名排序后的第一份</b>（作者在这几个包里写的是同一套公式）。</p>
 *
 * <h2>2. 时间线里的参数常量</h2>
 * <ul>
 *   <li>{@code v.L<n>_F / _C / _R = 数字} —— 作者自己的弹簧表：自然频率(Hz) / 阻尼比 / 参考幅度(度)；</li>
 *   <li>{@code v.ribbonphy_v_d_l.{x,y,z} = 数字} 后紧跟
 *       {@code v.ribbonphy_<骨骼>_rot = fn.QuaternionToOl(...)} —— 该骨骼的 <b>静止段向量</b>；</li>
 *   <li>{@code v.ribbonphy_all_positions_t_<骨骼>.x = … + v.ribbonphy_v_d.x * <段长> / v.ribbonphy_pLen}
 *       —— 该骨骼的 <b>段长</b>（像素）；</li>
 *   <li>{@code ysm.first_order('ribbonphy_<骨骼>_rot_x', …, <response>)} —— 该骨骼的 <b>响应时间</b>，
 *       换算成自然频率 {@code f = 1 / (2π·response)}（宿主 {@code FirstOrder} 用的是同一个指数平滑语义）；</li>
 *   <li>{@code V.ribbonphy_is_riding = 0/1} —— 作者用「骑乘」切基准朝向，仅记录，不改求解。</li>
 * </ul>
 *
 * <h2>3. 骨骼层级</h2>
 * <p>丝带链的父→子关系取内核 {@link Skeleton#parent(int)}：作者靠命名分链（{@code LeftMahua} /
 * {@code LeftMahua2} …），但命名不是契约，层级才是。找不到层级信息时退化成单节链。</p>
 *
 * <p>解析是纯函数、无状态，模型装配期调用一次。</p>
 */
final class RibbonPhysicsParser {

    /** 链长上限：单模型 200 链 × 16 节的性能要求（更长的尾巴截断，尾部跟着最后一节走）。 */
    static final int MAX_NODES_PER_CHAIN = 16;
    /** 链数上限，防御病态包。 */
    static final int MAX_CHAINS = 256;

    private static final Pattern VARIABLE_TOKEN =
            Pattern.compile("(?i)\\b(?:v|variable)\\.([A-Za-z0-9_.]*)");
    private static final Pattern SPRING_VARIABLE = Pattern.compile("^(?:l|lh|ll)\\d+_[a-z0-9]+$");
    private static final Pattern FIRST_ORDER = Pattern.compile(
            "ysm\\.first_order\\s*\\(\\s*'([^']+)'\\s*,[^,]*,\\s*(-?\\d+(?:\\.\\d+)?)\\s*\\)");
    private static final Pattern REST_VECTOR = Pattern.compile(
            "v\\.ribbonphy_v_d_l\\.([xyzXYZ])\\s*=\\s*(-?\\d+(?:\\.\\d+)?)");
    private static final Pattern ROT_BINDING = Pattern.compile(
            "v\\.ribbonphy_([A-Za-z0-9_]+)_rot\\s*=\\s*fn\\.QuaternionToOl");
    private static final Pattern SEGMENT_LENGTH = Pattern.compile(
            "v\\.ribbonphy_all_positions_t_[A-Za-z0-9_]+\\.x\\s*=[^;]*\\*\\s*(-?\\d+(?:\\.\\d+)?)\\s*/\\s*v\\.ribbonphy_pLen");
    private static final Pattern SPRING_PARAM = Pattern.compile(
            "v\\.(L\\d+)_([FCRfcr])\\s*=\\s*(-?\\d+(?:\\.\\d+)?)");
    private static final Pattern RIDING_FLAG = Pattern.compile(
            "(?i)v\\.ribbonphy_is_riding\\s*=\\s*(-?\\d)");

    private RibbonPhysicsParser() {
    }

    /**
     * @param identity 日志/诊断用的模型标识（可为 {@code null}）
     * @param clips    该模型已解析的原始 clip（含 timeline 原文）
     * @param skeleton 骨骼层级；{@code null} 时所有链退化为单节
     */
    static RibbonPhysicsSpec parse(
            @Nullable String identity,
            @Nullable Collection<RawYsmModel.RawAnimation> clips,
            @Nullable Skeleton skeleton) {
        String safeIdentity = identity == null ? "unknown" : identity;
        if (clips == null || clips.isEmpty()) {
            return RibbonPhysicsSpec.empty(safeIdentity);
        }
        // 稳定顺序：同名 clip 取排序后的第一份，结果可复现。
        List<RawYsmModel.RawAnimation> ordered = new ArrayList<>();
        for (RawYsmModel.RawAnimation clip : clips) {
            if (clip != null) {
                ordered.add(clip);
            }
        }
        ordered.sort(Comparator.comparing(clip -> clip.name == null ? "" : clip.name));

        Map<String, Object[]> rawChannels = new LinkedHashMap<>();
        Map<String, Map<Integer, Integer>> springAxisVotes = new LinkedHashMap<>();
        Map<String, Float> firstOrderResponse = new LinkedHashMap<>();
        Map<String, float[]> restVectors = new LinkedHashMap<>();
        Map<String, Float> segmentLengths = new LinkedHashMap<>();
        Map<String, float[]> springTable = new LinkedHashMap<>();
        boolean ridingFrame = false;

        for (RawYsmModel.RawAnimation clip : ordered) {
            collectChannels(clip, rawChannels, springAxisVotes);
        }
        if (rawChannels.isEmpty()) {
            // 没有任何骨骼通道引用物理变量：连时间线都不扫（绝大多数包走到这里就结束）。
            return RibbonPhysicsSpec.empty(safeIdentity);
        }
        for (RawYsmModel.RawAnimation clip : ordered) {
            collectTimeline(clip, firstOrderResponse, restVectors, segmentLengths, springTable);
            ridingFrame |= containsRidingFlag(clip);
        }

        // ── 弹簧族 ────────────────────────────────────────────────────────
        Map<String, Float> frequencies = new LinkedHashMap<>();
        Map<String, Float> dampings = new LinkedHashMap<>();
        Map<String, Float> rests = new LinkedHashMap<>();
        for (Map.Entry<String, float[]> entry : springTable.entrySet()) {
            float[] values = entry.getValue();
            if (values[0] > 0) {
                frequencies.put(entry.getKey(), values[0]);
            }
            if (values[1] >= 0) {
                dampings.put(entry.getKey(), values[1]);
            }
            if (values[2] != 0) {
                rests.put(entry.getKey(), values[2]);
            }
        }
        float defaultDamping = median(dampings.values(), RibbonPhysicsSpec.DEFAULT_DAMPING);
        List<RibbonPhysicsSpec.SpringDef> springs = new ArrayList<>();
        for (Map.Entry<String, Map<Integer, Integer>> entry : new TreeMap<>(springAxisVotes).entrySet()) {
            String variable = entry.getKey();
            int axis = dominantAxis(entry.getValue());
            String tableKey = springTableKey(variable);
            float frequency = tableKey != null && frequencies.containsKey(tableKey)
                    ? frequencies.get(tableKey) : RibbonPhysicsSpec.DEFAULT_FREQUENCY;
            float damping = tableKey != null && dampings.containsKey(tableKey)
                    ? dampings.get(tableKey) : defaultDamping;
            float rest = tableKey != null && rests.containsKey(tableKey)
                    ? Math.abs(rests.get(tableKey)) : RibbonPhysicsSpec.DEFAULT_REST_DEGREES;
            springs.add(new RibbonPhysicsSpec.SpringDef(variable, axis, sanitizeFrequency(frequency),
                    sanitizeDamping(damping), Math.max(1.0f, Math.min(180.0f, rest))));
        }

        // ── 通道（编译公式） ──────────────────────────────────────────────
        List<RibbonPhysicsSpec.Channel> channels = new ArrayList<>(rawChannels.size());
        Set<String> variables = new LinkedHashSet<>();
        Map<String, String> outputBaseByBone = new LinkedHashMap<>();
        for (Map.Entry<String, Object[]> entry : rawChannels.entrySet()) {
            String bone = entry.getKey();
            Object[] raw = entry.getValue();
            RibbonExpression x = RibbonExpression.compile(asSource(raw[0]));
            RibbonExpression y = RibbonExpression.compile(asSource(raw[1]));
            RibbonExpression z = RibbonExpression.compile(asSource(raw[2]));
            if (x == null || y == null || z == null) {
                continue;
            }
            channels.add(new RibbonPhysicsSpec.Channel(bone, x, y, z));
            for (RibbonExpression expression : new RibbonExpression[]{x, y, z}) {
                for (String variable : expression.variables()) {
                    variables.add(variable);
                }
            }
            String base = ribbonOutputBase(x.variables(), y.variables(), z.variables());
            if (base != null) {
                outputBaseByBone.put(bone, base);
            }
        }

        // ── 丝带链 ────────────────────────────────────────────────────────
        List<RibbonPhysicsSpec.Chain> chains = buildChains(
                outputBaseByBone, restVectors, segmentLengths, firstOrderResponse,
                recordedDamping(dampings, defaultDamping), skeleton);
        for (RibbonPhysicsSpec.Chain chain : chains) {
            for (RibbonPhysicsSpec.ChainNode node : chain.nodes()) {
                variables.add(node.outputBase() + ".x");
                variables.add(node.outputBase() + ".y");
                variables.add(node.outputBase() + ".z");
            }
        }
        for (RibbonPhysicsSpec.SpringDef spring : springs) {
            variables.add(spring.variable());
        }
        if (ridingFrame) {
            variables.add("ribbonphy_is_riding");
        }
        List<String> variableOrder = new ArrayList<>(new TreeMap<>(toIndexMap(variables)).keySet());
        return new RibbonPhysicsSpec(safeIdentity, channels, chains, springs, variableOrder);
    }

    private static Map<String, Integer> toIndexMap(Set<String> variables) {
        Map<String, Integer> map = new LinkedHashMap<>();
        int index = 0;
        for (String variable : variables) {
            map.put(variable, index++);
        }
        return map;
    }

    private static float recordedDamping(Map<String, Float> dampings, float fallback) {
        return dampings.isEmpty() ? fallback : median(dampings.values(), fallback);
    }

    // ── 通道收集 ────────────────────────────────────────────────────────

    private static void collectChannels(
            RawYsmModel.RawAnimation clip,
            Map<String, Object[]> sink,
            Map<String, Map<Integer, Integer>> springAxisVotes) {
        if (clip.boneAnimations == null) {
            return;
        }
        for (RawYsmModel.RawBoneAnimation bone : clip.boneAnimations) {
            if (bone == null || bone.boneName == null || bone.rotation == null || bone.rotation.isEmpty()) {
                continue;
            }
            Object[] data = firstKeyframe(bone.rotation);
            if (data == null || data.length < 3) {
                continue;
            }
            boolean physics = false;
            boolean assignment = false;
            for (int i = 0; i < 3; i++) {
                String source = asSource(data[i]);
                if (source == null) {
                    continue;
                }
                for (String variable : physicsVariables(source)) {
                    physics = true;
                    if (SPRING_VARIABLE.matcher(variable).matches()) {
                        springAxisVotes
                                .computeIfAbsent(variable, key -> new LinkedHashMap<>())
                                .merge(i, 1, Integer::sum);
                    }
                }
                if (source.indexOf('=') >= 0) {
                    assignment = true;
                }
            }
            if (!physics) {
                continue;
            }
            if (assignment) {
                // 作者把绑定/开关写成语句（`V.ribbonphy_is_riding=0;`），不是通道值。
                continue;
            }
            sink.putIfAbsent(bone.boneName, new Object[]{data[0], data[1], data[2]});
        }
    }

    private static @Nullable Object[] firstKeyframe(List<RawYsmModel.RawKeyframe> frames) {
        for (RawYsmModel.RawKeyframe frame : frames) {
            if (frame == null) {
                continue;
            }
            if (frame.postData != null) {
                return frame.postData;
            }
        }
        return null;
    }

    /** 数字原样成字面量；字符串原样；其它（结构体/数组）返回 {@code null}。 */
    private static @Nullable String asSource(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof Number number) {
            return Double.toString(number.doubleValue());
        }
        return null;
    }

    /** 公式里出现的、属于物理族的变量（归一化名字，保序去重）。 */
    static List<String> physicsVariables(@Nullable String source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        List<String> found = new ArrayList<>(4);
        Matcher matcher = VARIABLE_TOKEN.matcher(source);
        while (matcher.find()) {
            String variable = RibbonExpression.normalize(matcher.group(1));
            if (!variable.isEmpty() && isPhysicsVariable(variable) && !found.contains(variable)) {
                found.add(variable);
            }
        }
        return found;
    }

    static boolean isPhysicsVariable(String normalized) {
        if (normalized.startsWith("ribbonphy_")) {
            return true;
        }
        return SPRING_VARIABLE.matcher(normalized).matches();
    }

    // ── 时间线参数 ──────────────────────────────────────────────────────

    private static void collectTimeline(
            RawYsmModel.RawAnimation clip,
            Map<String, Float> firstOrderResponse,
            Map<String, float[]> restVectors,
            Map<String, Float> segmentLengths,
            Map<String, float[]> springTable) {
        if (clip.timelineEvents == null) {
            return;
        }
        float[] pendingRest = new float[]{Float.NaN, Float.NaN, Float.NaN};
        for (RawYsmModel.RawTimelineEvent event : clip.timelineEvents) {
            if (event == null || event.events == null) {
                continue;
            }
            for (String statement : event.events) {
                if (statement == null || statement.isEmpty()) {
                    continue;
                }
                readRestVector(statement, pendingRest);
                readRotationBinding(statement, pendingRest, restVectors);
                readSegmentLength(statement, segmentLengths);
                readSpringTable(statement, springTable);
                readFirstOrder(statement, firstOrderResponse);
            }
        }
    }

    /** 作者用「骑乘」切基准朝向（{@code ride} / {@code pre_parallel1} 里的 {@code V.ribbonphy_is_riding}）。 */
    private static boolean containsRidingFlag(RawYsmModel.RawAnimation clip) {
        if (clip.timelineEvents == null) {
            return false;
        }
        for (RawYsmModel.RawTimelineEvent event : clip.timelineEvents) {
            if (event == null || event.events == null) {
                continue;
            }
            for (String statement : event.events) {
                if (statement != null && RIDING_FLAG.matcher(statement).find()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void readRestVector(String statement, float[] pending) {        if (statement.indexOf("v_d_l") < 0) {
            return;
        }
        Matcher matcher = REST_VECTOR.matcher(statement);
        while (matcher.find()) {
            String axis = matcher.group(1).toLowerCase(Locale.ROOT);
            float value = Float.parseFloat(matcher.group(2));
            switch (axis) {
                case "x" -> pending[0] = value;
                case "y" -> pending[1] = value;
                case "z" -> pending[2] = value;
                default -> {
                }
            }
        }
        // 段长式里也会出现 `v.ribbonphy_v_d.x`；上面只匹配 `v_d_l`，不会误命中。
    }

    private static void readRotationBinding(String statement, float[] pending, Map<String, float[]> sink) {
        if (statement.indexOf("QuaternionToOl") < 0) {
            return;
        }
        Matcher matcher = ROT_BINDING.matcher(statement);
        while (matcher.find()) {
            String bone = matcher.group(1);
            if (Float.isFinite(pending[0]) || Float.isFinite(pending[1]) || Float.isFinite(pending[2])) {
                sink.putIfAbsent(bone, new float[]{pending[0], pending[1], pending[2]});
            }
            pending[0] = Float.NaN;
            pending[1] = Float.NaN;
            pending[2] = Float.NaN;
        }
    }

    private static void readSegmentLength(String statement, Map<String, Float> sink) {
        if (statement.indexOf("all_positions_t_") < 0) {
            return;
        }
        Matcher matcher = SEGMENT_LENGTH.matcher(statement);
        while (matcher.find()) {
            String bone = segmentBoneOf(statement, matcher.start());
            if (bone != null) {
                sink.putIfAbsent(bone, Float.parseFloat(matcher.group(1)));
            }
        }
    }

    /** 从 `all_positions_t_<骨骼>.x` 里取骨骼名。 */
    private static @Nullable String segmentBoneOf(String statement, int matchStart) {
        int marker = statement.indexOf("all_positions_t_", matchStart);
        if (marker < 0) {
            return null;
        }
        int start = marker + "all_positions_t_".length();
        int end = start;
        while (end < statement.length()) {
            char c = statement.charAt(end);
            if (Character.isLetterOrDigit(c) || c == '_') {
                end++;
            } else {
                break;
            }
        }
        return end > start ? statement.substring(start, end) : null;
    }

    private static void readSpringTable(String statement, Map<String, float[]> sink) {
        if (statement.indexOf("_F") < 0 && statement.indexOf("_C") < 0 && statement.indexOf("_R") < 0) {
            return;
        }
        Matcher matcher = SPRING_PARAM.matcher(statement);
        while (matcher.find()) {
            String slot = matcher.group(1);
            String field = matcher.group(2).toUpperCase(Locale.ROOT);
            float value = Float.parseFloat(matcher.group(3));
            float[] row = sink.computeIfAbsent(slot, key -> new float[]{0.0f, -1.0f, 0.0f});
            switch (field) {
                case "F" -> row[0] = value;
                case "C" -> row[1] = value;
                case "R" -> row[2] = value;
                default -> {
                }
            }
        }
    }

    private static void readFirstOrder(String statement, Map<String, Float> sink) {
        if (statement.indexOf("first_order") < 0) {
            return;
        }
        Matcher matcher = FIRST_ORDER.matcher(statement);
        while (matcher.find()) {
            String node = matcher.group(1);
            float response = Float.parseFloat(matcher.group(2));
            // 节点名形如 `ribbonphy_LeftMahua_rot_x` / `…_rot_z`，按 `_rot` 前缀归一。
            int axis = node.lastIndexOf('_');
            String base = axis > 0 ? node.substring(0, axis) : node;
            if (base.endsWith("_rot")) {
                // 与通道变量同一套归一化（去前缀、小写），否则链节点取不到自己的响应时间。
                sink.putIfAbsent(RibbonExpression.normalize(base), response);
            }
        }
    }

    // ── 链路 ────────────────────────────────────────────────────────────

    private static List<RibbonPhysicsSpec.Chain> buildChains(
            Map<String, String> outputBaseByBone,
            Map<String, float[]> restVectors,
            Map<String, Float> segmentLengths,
            Map<String, Float> firstOrderResponse,
            float damping,
            @Nullable Skeleton skeleton) {
        if (outputBaseByBone.isEmpty()) {
            return List.of();
        }
        Map<String, Integer> indexByName = new LinkedHashMap<>();
        List<String> names = List.of();
        if (skeleton != null) {
            names = skeleton.names();
            for (int i = 0; i < names.size(); i++) {
                indexByName.put(names.get(i), i);
            }
        }
        Map<String, List<String>> childrenOf = new LinkedHashMap<>();
        Map<String, String> parentOf = new LinkedHashMap<>();
        List<String> roots = new ArrayList<>();
        for (String bone : outputBaseByBone.keySet()) {
            Integer index = indexByName.get(bone);
            String parentName = null;
            if (index != null && skeleton != null) {
                int parent = skeleton.parent(index);
                if (parent >= 0 && parent < names.size()) {
                    parentName = names.get(parent);
                }
            }
            if (parentName == null || !outputBaseByBone.containsKey(parentName)) {
                roots.add(bone);
            } else {
                parentOf.put(bone, parentName);
            }
        }
        for (Map.Entry<String, String> entry : parentOf.entrySet()) {
            childrenOf.computeIfAbsent(entry.getValue(), key -> new ArrayList<>()).add(entry.getKey());
        }
        Comparator<String> bySkeletonOrder = Comparator.comparingInt(
                bone -> indexByName.getOrDefault(bone, Integer.MAX_VALUE));
        roots.sort(bySkeletonOrder);
        for (List<String> children : childrenOf.values()) {
            children.sort(bySkeletonOrder);
        }

        List<RibbonPhysicsSpec.Chain> chains = new ArrayList<>();
        Deque<List<String>> pending = new ArrayDeque<>();
        for (String root : roots) {
            List<String> seed = new ArrayList<>();
            seed.add(root);
            pending.add(seed);
        }
        while (!pending.isEmpty() && chains.size() < MAX_CHAINS) {
            List<String> path = pending.poll();
            String tip = path.get(path.size() - 1);
            List<String> children = childrenOf.get(tip);
            while (children != null && !children.isEmpty() && path.size() < MAX_NODES_PER_CHAIN) {
                // 第一个子节接着走，其余子节各自开一条新链（分叉的头发束）。
                for (int i = children.size() - 1; i >= 1; i--) {
                    List<String> branch = new ArrayList<>(path);
                    branch.add(children.get(i));
                    pending.add(branch);
                }
                path.add(children.get(0));
                tip = path.get(path.size() - 1);
                children = childrenOf.get(tip);
            }
            chains.add(toChain(path, outputBaseByBone, restVectors, segmentLengths, firstOrderResponse,
                    damping, skeleton, indexByName, names));
        }
        return chains;
    }

    private static RibbonPhysicsSpec.Chain toChain(
            List<String> path,
            Map<String, String> outputBaseByBone,
            Map<String, float[]> restVectors,
            Map<String, Float> segmentLengths,
            Map<String, Float> firstOrderResponse,
            float damping,
            @Nullable Skeleton skeleton,
            Map<String, Integer> indexByName,
            List<String> names) {
        List<RibbonPhysicsSpec.ChainNode> nodes = new ArrayList<>(path.size());
        for (int i = 0; i < path.size(); i++) {
            String bone = path.get(i);
            String base = outputBaseByBone.get(bone);
            float[] rest = restVectors.get(bone);
            float length = segmentLengths.getOrDefault(bone, defaultLength(bone, i == 0 ? null : path.get(i - 1),
                    skeleton, indexByName, names));
            if (rest == null) {
                rest = defaultRest(bone, i == 0 ? null : path.get(i - 1), length, skeleton, indexByName, names);
            }
            float response = firstOrderResponse.getOrDefault(base, 0.1f);
            float frequency = sanitizeFrequency((float) (1.0 / (2.0 * Math.PI * Math.max(0.01f, response))));
            float amplitude = Math.max(6.0f, Math.min(45.0f, 6.0f + 2.0f * length));
            nodes.add(new RibbonPhysicsSpec.ChainNode(bone, base, rest[0], rest[1], rest[2],
                    Math.max(0.25f, length), frequency, sanitizeDamping(damping), amplitude));
        }
        return new RibbonPhysicsSpec.Chain(nodes);
    }

    /** 没有作者段长时用绑定姿态的骨间距离（像素）当段长。 */
    private static float defaultLength(String bone, @Nullable String parent, @Nullable Skeleton skeleton,
                                       Map<String, Integer> indexByName, List<String> names) {
        Integer child = indexByName.get(bone);
        Integer mother = parent == null ? null : indexByName.get(parent);
        if (skeleton == null || child == null || mother == null) {
            return 4.0f;
        }
        float dx = skeleton.pivot(child, 0) - skeleton.pivot(mother, 0);
        float dy = skeleton.pivot(child, 1) - skeleton.pivot(mother, 1);
        float dz = skeleton.pivot(child, 2) - skeleton.pivot(mother, 2);
        float distance = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        return distance > 0.01f && Float.isFinite(distance) ? distance : 4.0f;
    }

    /** 没有作者静止段向量时，用绑定姿态的父子位移方向当静止方向。 */
    private static float[] defaultRest(String bone, @Nullable String parent, float length,
                                       @Nullable Skeleton skeleton, Map<String, Integer> indexByName,
                                       List<String> names) {
        Integer child = indexByName.get(bone);
        Integer mother = parent == null ? null : indexByName.get(parent);
        if (skeleton == null || child == null || mother == null) {
            return new float[]{0.0f, -length, 0.0f};
        }
        float dx = skeleton.pivot(child, 0) - skeleton.pivot(mother, 0);
        float dy = skeleton.pivot(child, 1) - skeleton.pivot(mother, 1);
        float dz = skeleton.pivot(child, 2) - skeleton.pivot(mother, 2);
        float norm = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (norm < 1.0e-4f) {
            return new float[]{0.0f, -length, 0.0f};
        }
        return new float[]{dx / norm * length, dy / norm * length, dz / norm * length};
    }

    // ── 小工具 ──────────────────────────────────────────────────────────

    /** 通道里 {@code ribbonphy_<名字>_rot} 这类输出变量的前缀（归一化后）；没有则 {@code null}。 */
    private static @Nullable String ribbonOutputBase(String[]... componentVariables) {
        for (String[] variables : componentVariables) {
            for (String variable : variables) {
                int dot = variable.indexOf('.');
                String base = dot >= 0 ? variable.substring(0, dot) : variable;
                if (base.startsWith("ribbonphy_") && base.endsWith("_rot")) {
                    return base;
                }
            }
        }
        return null;
    }

    /**
     * 从「这条弹簧被写在哪些分量里」投票决定驱动轴：0 = 俯仰、1 = 偏航、2 = 横滚。
     * 平票时按 {@code 0 > 2 > 1} 取（真实包里 {@code v.L3_P0} 同时出现在 y 与 z，
     * 但绝大多数骨骼把它当横滚用，见莉奈娅 {@code pre_parallel2}）。
     */
    private static int dominantAxis(Map<Integer, Integer> votes) {
        int bestAxis = 0;
        int bestVotes = -1;
        for (int axis : new int[]{0, 2, 1}) {
            Integer count = votes.get(axis);
            if (count != null && count > bestVotes) {
                bestVotes = count;
                bestAxis = axis;
            }
        }
        return bestAxis;
    }

    /** {@code l1_p0} → {@code L1}；{@code lh1_p1} → {@code null}（作者表只覆盖 L 族）。 */
    private static @Nullable String springTableKey(String variable) {
        if (!variable.startsWith("l") || variable.startsWith("lh") || variable.startsWith("ll")) {
            return null;
        }
        int underscore = variable.indexOf('_');
        if (underscore <= 1) {
            return null;
        }
        return variable.substring(0, underscore).toUpperCase(Locale.ROOT);
    }

    private static float sanitizeFrequency(float frequency) {
        if (!Float.isFinite(frequency) || frequency <= 0.0f) {
            return RibbonPhysicsSpec.DEFAULT_FREQUENCY;
        }
        return Math.max(0.1f, Math.min(12.0f, frequency));
    }

    private static float sanitizeDamping(float damping) {
        if (!Float.isFinite(damping) || damping < 0.0f) {
            return RibbonPhysicsSpec.DEFAULT_DAMPING;
        }
        return Math.max(0.05f, Math.min(1.5f, damping));
    }

    private static float median(Collection<Float> values, float fallback) {
        List<Float> sorted = new ArrayList<>();
        for (Float value : values) {
            if (value != null && Float.isFinite(value)) {
                sorted.add(value);
            }
        }
        if (sorted.isEmpty()) {
            return fallback;
        }
        sorted.sort(Float::compare);
        return sorted.get(sorted.size() / 2);
    }
}

