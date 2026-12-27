package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.format.bbmodel.BbmodelAnimationLibrary;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 内核 bbmodel 动画库 → 宿主 {@link AnimationClipSet} / {@link ClipSpec}。
 *
 * <p>内核 {@link BbmodelAnimationLibrary} 是唯一的数值权威：适配层只做两件事——
 * 决定「在哪些时刻落关键帧」，以及「把内核采样值换算回宿主作者单位」，
 * 好让宿主现有求值路径（{@code HostAnimationAssets.compileLibrary} →
 * {@code PoseAnimationLibrary.sample}）重新得出与内核 {@code sample(...)} 一致的结果。</p>
 *
 * <h2>为什么需要反向换算</h2>
 * 宿主 {@code ClipSpec} 存的是**作者单位**的 keyframe（角度 / 像素 / 倍率）；求值时
 * {@code PoseAnimationLibrary} 统一做一次
 * <pre>rot = (-x, -y, +z)·π/180，pos = (-x, +y, +z)/16，scale = 1·s</pre>
 * （YSM 渲染端 {@code rotateZYX} + X/Y 取负的语义）。内核 {@code sample(...)} 给的是
 * **最终**局部通道：rotation 已是弧度且未取符号，translation 已是 block 单位，scale 已是倍率。
 * 适配层写回的值因此是这套求值的逆：
 * <pre>
 * rotation  stored = (-deg(kx), -deg(ky), +deg(kz))
 * position  stored = (-kx·16, +ky·16, +kz·16)      // k* 是内核 block 单位平移
 * scale     stored =  (ksx, ksy, ksz)              // 宿主求值本身是乘法
 * </pre>
 * 于是宿主求值输出恰好等于内核采样值，{@code CoreAnimationEquivalenceTest} 以 1e-4 容差锁住。
 *
 * <h2>关键帧时刻与插值模式从哪来</h2>
 * 内核公开面只给 {@code names/lengthSeconds/loop/sample}，没有「列出关键帧」的 API。
 * 为了让 step / catmullrom 的关键帧语义留在作者写的位置（而不是被重采样抹平），
 * 适配层只从 {@code document.metadata().animations} 读**时间轴与插值模式**（`lerp_mode` /
 * `interpolation`），数值一律由 {@code sample(...)} 产出：宿主不再解析任何动画数值。
 * 时间轴读不到时退化为固定 30Hz 重采样（线性），保证动画仍然可用。
 */
public final class CoreAnimationAdapter {

    /** 时间轴缺失时的退化重采样率。 */
    private static final double FALLBACK_SAMPLE_HZ = 30.0;
    /** 单个通道/动画的时间轴上限，防止病态项目把导入期拖死。 */
    private static final int MAX_KEY_TIMES = 4096;
    /**
     * 线性段里的 rotation 细分数：分解（XYZ→宿主 ZYX）是非线性的，而宿主按存储角线性插值，
     * 所以作者关键帧之间必须补采样点，否则中段姿态会偏离（实测：关闭细分时 0.25s 处矩阵元素误差 5.9e-4，
     * 4 段细分后压到 1e-5 量级）。STEP/CATMULLROM 段不细分。
     */
    private static final int SUBDIVISIONS_PER_SEGMENT = 4;
    /** 宿主动画文件名（{@code RawMainEntity.animationFiles} 的键），与 legacy 导入一致。 */
    public static final String ANIMATION_FILE_KEY = "animation-main";

    private static final String[] CHANNELS = {"rotation", "position", "scale"};

    private CoreAnimationAdapter() {
    }

    /**
     * 把内核动画库适配成宿主的 {@link AnimationClipSet}（键 = 动画名）。
     *
     * @param document 内核模型文档（提供骨骼名与 metadata 时间轴）
     * @param library  {@link CoreModelSource#animationLibrary()} 的产出
     */
    public static AnimationClipSet adapt(ModelDocument document, BbmodelAnimationLibrary library) {
        RawYsmModel.RawAnimationFile file = adaptToFile(document, library);
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        for (RawYsmModel.RawAnimation animation : file.animations.values()) {
            clips.put(animation.name, new ClipSpec(animation.name, animation, List.of(), ANIMATION_FILE_KEY,
                    false, false));
        }
        return new AnimationClipSet(clips);
    }

    /** 同一份适配结果的中间形态：直接进 {@code RawYsmModel.mainEntity.animationFiles}。 */
    public static RawYsmModel.RawAnimationFile adaptToFile(ModelDocument document, BbmodelAnimationLibrary library) {
        RawYsmModel.RawAnimationFile file = new RawYsmModel.RawAnimationFile();
        file.animType = 1; // main
        for (String clipName : library.names()) {
            RawYsmModel.RawAnimation animation = adaptClip(clipName, document, library);
            if (animation != null) {
                file.animations.put(clipName, animation);
            }
        }
        return file;
    }

    private static RawYsmModel.RawAnimation adaptClip(String clipName, ModelDocument document,
                                                      BbmodelAnimationLibrary library) {
        long startedAt = System.nanoTime();
        RawYsmModel.RawAnimation animation = new RawYsmModel.RawAnimation();
        animation.name = clipName;
        animation.length = (float) library.lengthSeconds(clipName);
        animation.loopMode = switch (library.loop(clipName)) {
            case LOOP -> 1;
            case HOLD -> 3;
            default -> 0;
        };
        BbmodelAnimationLibrary.Clip clip = library.clip(clipName);
        if (clip.blendWeight() != 1.0) {
            animation.blendWeight = (float) clip.blendWeight();
        }
        // anim_time_update 原文透传：内核 1.3.6 的 PoseAnimationLibrary 会按它改写键求值时间，
        // 宿主只是把作者写的东西送到求值器（不解释、不改写）。
        if (clip.animTimeUpdate() != null && !clip.animTimeUpdate().isBlank()) {
            animation.animTimeUpdate = clip.animTimeUpdate();
        }
        for (BbmodelAnimationLibrary.Cue cue : clip.soundEffects()) {
            RawYsmModel.RawSoundEffect sound = new RawYsmModel.RawSoundEffect();
            sound.effectName = cue.name();
            sound.timestamp = (float) cue.timeSeconds();
            animation.soundEffects.add(sound);
        }
        // 粒子 cue：内核把 bbmodel 的 particle_effects 作者的「时间 + 效果名」原样给出
        // （{@code Cue(timeSeconds, name)}，名字不做任何翻译），宿主用既有的 lowered-particle
        // 文本通道把它交给 {@code AnimationParticleQueue}：
        // {@code ysm.animation_particle('<base64 效果名>','<base64 locator>',{<pre_script>})}。
        // 这条文本不是 timeline 脚本，它由 {@code HostAnimationAssets.tryDecodeLoweredParticle}
        // 解成 {@code particle_effects} 事件；locator 与 pre_effect_script 内核不暴露，留空。
        for (BbmodelAnimationLibrary.Cue cue : library.particleCues(clipName, 0.0,
                Math.max(0.0, clip.lengthSeconds()))) {
            RawYsmModel.RawTimelineEvent event = new RawYsmModel.RawTimelineEvent();
            event.timestamp = (float) cue.timeSeconds();
            // locator / pre_effect_script 直接读内核 Cue（1.3.7 起 LOOP 跨圈也保留，含缺省 null）。
            event.events.add(loweredParticle(cue.name(), cue.locatorName().orElse(""),
                    cue.preEffectScriptText().orElse("")));
            animation.timelineEvents.add(event);
        }

        List<String> bones = document.skeleton().names();
        int boneCount = bones.size();
        int components = boneCount * 3;
        String[] boneNames = bones.toArray(new String[0]);

        // 每个骨骼、每个通道的作者关键帧时刻 + 插值模式（只读时间轴，数值由内核采样给出）。
        Map<String, Map<String, TreeMap<Double, Integer>>> authored =
                readChannelTimes(document, bones, clipName);
        Map<String, Map<String, TreeMap<Double, String[]>>> molangKeys =
                readMolangKeys(document, bones, clipName);
        boolean timedAxis = !authored.isEmpty();
        double length = library.lengthSeconds(clipName);

        float[] rotations = new float[components];
        float[] translations = new float[components];
        float[] scales = new float[components];

        if (timedAxis) {
            for (int boneIndex = 0; boneIndex < boneCount; boneIndex++) {
                Map<String, TreeMap<Double, Integer>> byChannel = authored.get(boneNames[boneIndex]);
                if (byChannel == null) {
                    continue;
                }
                RawYsmModel.RawBoneAnimation boneAnimation = new RawYsmModel.RawBoneAnimation();
                boneAnimation.boneName = boneNames[boneIndex];
                boolean wrote = false;
                for (int channel = 0; channel < CHANNELS.length; channel++) {
                    TreeMap<Double, Integer> times = byChannel.get(CHANNELS[channel]);
                    if (times == null || times.isEmpty()) {
                        continue;
                    }
                    List<RawYsmModel.RawKeyframe> target = switch (channel) {
                        case 0 -> boneAnimation.rotation;
                        case 1 -> boneAnimation.position;
                        default -> boneAnimation.scale;
                    };
                    // rotation 走的是「分解后才能给宿主」的路径，而分解是非线性的：作者关键帧之间
                    // 线性插值在存储空间里插会偏离真实姿态（实测 30° 多轴弧 ~6e-4 矩阵误差）。
                    // 因此在线性段里加 SUBDIVISIONS-1 个内核采样点，把误差压到 1e-4 以下；
                    // STEP（保持不变）与 CATMULLROM（曲率由关键帧模式表达）段不细分，否则会改语义。
                    for (Map.Entry<Double, Integer> entry : expandLinearSegments(times, channel == 0).entrySet()) {
                        sampleAt(library, clipName, entry.getKey(), rotations, translations, scales);
                        // 作者写的是 Molang 表达式时保留表达式（内核求值时按 anim_time_update 改写时间）：
                        // 烘成数字会丢掉「这一帧时间才确定」的语义。数值键仍然烘。
                        String[] expressions = molangFor(molangKeys, boneNames[boneIndex],
                                CHANNELS[channel], entry.getKey());
                        if (expressions != null) {
                            RawYsmModel.RawKeyframe raw = new RawYsmModel.RawKeyframe();
                            raw.timestamp = (float) roundTime(entry.getKey());
                            raw.interpolationMode = entry.getValue();
                            raw.postData = new Object[]{expressions[0], expressions[1], expressions[2]};
                            target.add(raw);
                        } else {
                            target.add(keyframe(entry.getKey(), entry.getValue(), boneIndex, channel,
                                    rotations, translations, scales));
                        }
                        wrote = true;
                    }
                }
                if (wrote) {
                    animation.boneAnimations.add(boneAnimation);
                }
            }
        } else {
            animation.boneAnimations.addAll(resampled(bones, library, clipName, Math.max(0.0, length),
                    rotations, translations, scales));
        }

        if (animation.boneAnimations.isEmpty() && animation.soundEffects.isEmpty()
                && animation.timelineEvents.isEmpty()) {
            YesSteveModel.LOGGER.debug("[SM] Core clip '{}' has no usable track; skipped", clipName);
            return null;
        }
        long elapsed = System.nanoTime() - startedAt;
        if (elapsed > 50_000_000L) {
            YesSteveModel.LOGGER.debug("[SM] Core clip '{}' adapted in {} ms", clipName, elapsed / 1_000_000L);
        }
        return animation;
    }

    /**
     * 读作者写在这条动画里的 Molang 关键帧（按 骨骼 → 通道 → 时刻 索引）。
     *
     * <p>只保留「三分量里至少有一个是不可解析为数字的字符串」的键：那种键的数值只能在运行时
     * 由内核求值（`anim_time_update` 生效时更是如此），烘成常数会丢语义。纯数值键不在这里出现，
     * 仍然走 {@link #sampleAt} 的烘焙路径。</p>
     */
    static Map<String, Map<String, TreeMap<Double, String[]>>> readMolangKeys(ModelDocument document,
                                                                             List<String> boneNames,
                                                                             String clipName) {
        Map<String, Map<String, TreeMap<Double, String[]>>> result = new LinkedHashMap<>();
        if (document.metadata() == null) {
            return result;
        }
        ModelDocument.JsonValue raw = document.metadata().get("animations");
        ModelDocument.JsonValue match = null;
        if (raw instanceof ModelDocument.JsonArray list) {
            for (ModelDocument.JsonValue element : list.values()) {
                if (element instanceof ModelDocument.JsonObject animation
                        && animation.get("name") instanceof ModelDocument.JsonString name
                        && name.value().equals(clipName)) {
                    match = animation;
                    break;
                }
            }
        }
        if (!(match instanceof ModelDocument.JsonObject animation)
                || !(animation.get("animators") instanceof ModelDocument.JsonObject animators)) {
            return result;
        }
        java.util.Set<String> known = new LinkedHashSet<>(boneNames);
        for (int index = 0; index < animators.size(); index++) {
            if (!(animators.value(index) instanceof ModelDocument.JsonObject animator)) {
                continue;
            }
            String boneName = animator.get("name") instanceof ModelDocument.JsonString name ? name.value() : null;
            if (boneName == null || !known.contains(boneName)) {
                continue;
            }
            for (String channel : CHANNELS) {
                if (!(animator.get(channel) instanceof ModelDocument.JsonObject keys)) {
                    continue;
                }
                for (int key = 0; key < keys.size(); key++) {
                    double time;
                    try {
                        time = Double.parseDouble(keys.key(key) == null ? "" : keys.key(key).trim());
                    } catch (NumberFormatException notATime) {
                        continue;
                    }
                    if (!Double.isFinite(time) || time < 0.0) {
                        continue;
                    }
                    String[] triple = expressionTriple(keys.value(key));
                    if (triple == null) {
                        continue;
                    }
                    result.computeIfAbsent(boneName, ignored -> new LinkedHashMap<>())
                            .computeIfAbsent(channel, ignored -> new TreeMap<>())
                            .putIfAbsent(roundTime(time), triple);
                }
            }
        }
        return result;
    }

    /** 一个键的值若含 Molang 表达式，返回三分量文本（数字分量原样转字符串）；否则 {@code null}。 */
    private static String[] expressionTriple(ModelDocument.JsonValue entry) {
        ModelDocument.JsonValue vector = entry;
        if (entry instanceof ModelDocument.JsonObject keyframe) {
            vector = keyframe.get("post");
            if (vector == null) vector = keyframe.get("pre");
            if (vector == null) vector = keyframe.get("vector");
        }
        if (!(vector instanceof ModelDocument.JsonArray array) || array.values().isEmpty()) {
            return null;
        }
        boolean anyExpression = false;
        String[] triple = new String[]{"0", "0", "0"};
        for (int axis = 0; axis < 3 && axis < array.values().size(); axis++) {
            ModelDocument.JsonValue component = array.values().get(axis);
            if (component instanceof ModelDocument.JsonNumber number) {
                triple[axis] = Double.toString(number.value());
            } else if (component instanceof ModelDocument.JsonString text) {
                try {
                    double value = Double.parseDouble(text.value().trim());
                    triple[axis] = Double.toString(value);
                } catch (NumberFormatException expression) {
                    triple[axis] = text.value();
                    anyExpression = true;
                }
            }
        }
        return anyExpression ? triple : null;
    }

    private static String[] molangFor(Map<String, Map<String, TreeMap<Double, String[]>>> molangKeys,
                                      String bone, String channel, double time) {
        Map<String, TreeMap<Double, String[]>> byChannel = molangKeys.get(bone);
        if (byChannel == null) {
            return null;
        }
        TreeMap<Double, String[]> times = byChannel.get(channel);
        return times == null ? null : times.get(roundTime(time));
    }

    /** 与 {@code HostAnimationAssets.tryDecodeLoweredParticle} 成对的编码：效果名/locator 走 base64。 */
    static String loweredParticle(String effect, String locator, String preScript) {
        String encodedEffect = java.util.Base64.getEncoder().encodeToString(
                (effect == null ? "" : effect).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String encodedLocator = java.util.Base64.getEncoder().encodeToString(
                (locator == null ? "" : locator).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return "ysm.animation_particle('" + encodedEffect + "','" + encodedLocator + "',{"
                + (preScript == null ? "" : preScript) + "})";
    }

    private static void sampleAt(BbmodelAnimationLibrary library, String clipName, double time,
                                 float[] rotations, float[] translations, float[] scales) {
        java.util.Arrays.fill(rotations, 0f);
        java.util.Arrays.fill(translations, 0f);
        java.util.Arrays.fill(scales, 1f);
        library.sample(clipName, time, rotations, translations, scales);
    }

    /**
     * 线性段细分：只有 rotation 需要（分解是非线性的），且只在线性段里做。
     *
     * <p>STEP 段的语义是「保持前一个值」——细分出的采样点读到的正是同一个值，但为了避免
     * 无意义的关键帧增长，还是不细分；CATMULLROM 段的曲率由关键帧插值模式表达，细分会把
     * 曲线拉直，所以也不碰。</p>
     */
    private static TreeMap<Double, Integer> expandLinearSegments(TreeMap<Double, Integer> times,
                                                                 boolean rotation) {
        if (!rotation || times.size() < 2) {
            return times;
        }
        TreeMap<Double, Integer> expanded = new TreeMap<>();
        Map.Entry<Double, Integer> previous = null;
        for (Map.Entry<Double, Integer> entry : times.entrySet()) {
            if (previous != null
                    && previous.getValue() == RawYsmModel.RawKeyframe.INTERPOLATION_LINEAR
                    && entry.getValue() != RawYsmModel.RawKeyframe.INTERPOLATION_STEP
                    && entry.getValue() != RawYsmModel.RawKeyframe.INTERPOLATION_CATMULLROM) {
                double span = entry.getKey() - previous.getKey();
                if (span > 1e-4 && expanded.size() + SUBDIVISIONS_PER_SEGMENT < MAX_KEY_TIMES) {
                    for (int step = 1; step < SUBDIVISIONS_PER_SEGMENT; step++) {
                        double time = roundTime(previous.getKey() + span * step / SUBDIVISIONS_PER_SEGMENT);
                        if (time > previous.getKey() && time < entry.getKey()) {
                            expanded.putIfAbsent(time, RawYsmModel.RawKeyframe.INTERPOLATION_LINEAR);
                        }
                    }
                }
            }
            expanded.putIfAbsent(entry.getKey(), entry.getValue());
            previous = entry;
        }
        return expanded;
    }

    private static RawYsmModel.RawKeyframe keyframe(double time, int interpolation, int boneIndex, int channel,
                                                    float[] rotations, float[] translations, float[] scales) {
        RawYsmModel.RawKeyframe keyframe = new RawYsmModel.RawKeyframe();
        keyframe.timestamp = (float) roundTime(time);
        keyframe.interpolationMode = interpolation;
        int offset = boneIndex * 3;
        Object[] values = switch (channel) {
            // 内核给的是 Blockbench XYZ 序的姿态（弧度）。宿主渲染端按 Rz*Ry*Rx 合成、并且 X/Y 取负，
            // 所以这里做一次等价分解，让 ClipSpec 在宿主单位里表达同一个姿态（见 CoreEulerCompat）。
            case 0 -> {
                float[] storage = CoreEulerCompat.xyzToHostStorage(
                        (float) Math.toDegrees(rotations[offset]),
                        (float) Math.toDegrees(rotations[offset + 1]),
                        (float) Math.toDegrees(rotations[offset + 2]));
                yield new Object[]{storage[0], storage[1], storage[2]};
            }
            case 1 -> new Object[]{
                    (float) (-translations[offset] * 16.0),
                    (float) (translations[offset + 1] * 16.0),
                    (float) (translations[offset + 2] * 16.0)};
            default -> new Object[]{
                    (float) scales[offset], (float) scales[offset + 1], (float) scales[offset + 2]};
        };
        keyframe.postData = values;
        return keyframe;
    }

    /** 时间轴读不到时的退化路径：固定频率重采样，只写真正被驱动的骨骼通道。 */
    private static List<RawYsmModel.RawBoneAnimation> resampled(List<String> bones, BbmodelAnimationLibrary library,
                                                                String clipName, double length,
                                                                float[] rotations, float[] translations,
                                                                float[] scales) {
        double step = 1.0 / FALLBACK_SAMPLE_HZ;
        List<Double> times = new java.util.ArrayList<>();
        for (double time = 0.0; time < Math.max(length, step); time += step) {
            times.add(roundTime(time));
            if (times.size() >= MAX_KEY_TIMES) {
                break;
            }
        }
        if (times.isEmpty() || times.get(0) != 0.0) {
            times.add(0, 0.0);
        }
        if (Double.isFinite(length) && length > 0 && !times.contains(roundTime(length))) {
            times.add(roundTime(length));
        }
        Map<String, RawYsmModel.RawBoneAnimation> animated = new LinkedHashMap<>();
        for (double time : times) {
            sampleAt(library, clipName, time, rotations, translations, scales);
            for (int boneIndex = 0; boneIndex < bones.size(); boneIndex++) {
                int offset = boneIndex * 3;
                boolean rotationDriven = rotations[offset] != 0f || rotations[offset + 1] != 0f
                        || rotations[offset + 2] != 0f;
                boolean positionDriven = translations[offset] != 0f || translations[offset + 1] != 0f
                        || translations[offset + 2] != 0f;
                boolean scaleDriven = scales[offset] != 1f || scales[offset + 1] != 1f || scales[offset + 2] != 1f;
                if (!rotationDriven && !positionDriven && !scaleDriven) {
                    continue;
                }
                RawYsmModel.RawBoneAnimation boneAnimation = animated.computeIfAbsent(bones.get(boneIndex), name -> {
                    RawYsmModel.RawBoneAnimation created = new RawYsmModel.RawBoneAnimation();
                    created.boneName = name;
                    return created;
                });
                boneAnimation.rotation.add(keyframe(time, RawYsmModel.RawKeyframe.INTERPOLATION_LINEAR,
                        boneIndex, 0, rotations, translations, scales));
                boneAnimation.position.add(keyframe(time, RawYsmModel.RawKeyframe.INTERPOLATION_LINEAR,
                        boneIndex, 1, rotations, translations, scales));
                boneAnimation.scale.add(keyframe(time, RawYsmModel.RawKeyframe.INTERPOLATION_LINEAR,
                        boneIndex, 2, rotations, translations, scales));
            }
        }
        return List.copyOf(animated.values());
    }

    private static double roundTime(double time) {
        // 宿主 keyframe 的时间键是秒的十进制文本，统一到微秒，避免浮点尾数生成重复键。
        return Math.round(time * 1_000_000.0) / 1_000_000.0;
    }

    /**
     * 读某个动画的作者时间轴与插值模式。
     *
     * <p>只读 {@code animators[].{name, rotation|position|scale 的时间键, keyframes[].time/channel/interpolation}}，
     * 不读任何数值分量——数值一律来自内核采样。</p>
     */
    static Map<String, Map<String, TreeMap<Double, Integer>>> readChannelTimes(ModelDocument document,
                                                                               List<String> boneNames,
                                                                               String clipName) {
        Map<String, Map<String, TreeMap<Double, Integer>>> result = new LinkedHashMap<>();
        if (document.metadata() == null) {
            return result;
        }
        ModelDocument.JsonValue raw = document.metadata().get("animations");
        ModelDocument.JsonValue match = null;
        if (raw instanceof ModelDocument.JsonObject keyed) {
            // Figura / YSM 形态：animations 是「动画名 → 定义」的对象。
            match = keyed.get(clipName);
            if (match == null && keyed.size() == 1) {
                match = keyed.value(0);
            }
        } else if (raw instanceof ModelDocument.JsonArray list) {
            // Blockbench 原生形态：animations 是数组，必须按 name 精确匹配（不猜第一个，否则多动画模型会拿到错的时间轴）。
            for (ModelDocument.JsonValue element : list.values()) {
                if (element instanceof ModelDocument.JsonObject animation
                        && animation.get("name") instanceof ModelDocument.JsonString name
                        && name.value().equals(clipName)) {
                    match = animation;
                    break;
                }
            }
        }
        if (!(match instanceof ModelDocument.JsonObject animation)) {
            return result;
        }
        if (!(animation.get("animators") instanceof ModelDocument.JsonObject animators)) {
            return result;
        }
        Set<String> known = new LinkedHashSet<>(boneNames);
        for (int index = 0; index < animators.size(); index++) {
            if (!(animators.value(index) instanceof ModelDocument.JsonObject animator)) {
                continue;
            }
            String boneName = animator.get("name") instanceof ModelDocument.JsonString name ? name.value() : null;
            if (boneName == null || !known.contains(boneName)) {
                continue;
            }
            Map<String, TreeMap<Double, Integer>> byChannel =
                    result.computeIfAbsent(boneName, ignored -> new LinkedHashMap<>());
            for (String channel : CHANNELS) {
                if (animator.get(channel) instanceof ModelDocument.JsonObject keys) {
                    TreeMap<Double, Integer> times = byChannel.computeIfAbsent(channel, ignored -> new TreeMap<>());
                    for (int key = 0; key < keys.size(); key++) {
                        String text = keys.key(key) == null ? "" : keys.key(key).trim();
                        double time;
                        try {
                            time = Double.parseDouble(text);
                        } catch (NumberFormatException notATime) {
                            continue;
                        }
                        if (!Double.isFinite(time) || time < 0.0) {
                            continue;
                        }
                        times.putIfAbsent(roundTime(time), interpolationOf(keys.value(key)));
                    }
                }
            }
            if (animator.get("keyframes") instanceof ModelDocument.JsonArray baked) {
                for (ModelDocument.JsonValue element : baked.values()) {
                    if (!(element instanceof ModelDocument.JsonObject keyframe)) {
                        continue;
                    }
                    String channel = keyframe.get("channel") instanceof ModelDocument.JsonString name
                            ? name.value() : "";
                    if (!(keyframe.get("time") instanceof ModelDocument.JsonNumber time)
                            || !Double.isFinite(time.value()) || time.value() < 0.0) {
                        continue;
                    }
                    Map.Entry<String, Integer> mode = channelEntry(channel, keyframe);
                    if (mode == null || !isChannel(mode.getKey())) {
                        continue;
                    }
                    byChannel.computeIfAbsent(mode.getKey(), ignored -> new TreeMap<>())
                            .putIfAbsent(roundTime(time.value()), mode.getValue());
                }
            }
        }
        result.values().removeIf(Map::isEmpty);
        return result;
    }

    private static Map.Entry<String, Integer> channelEntry(String channel, ModelDocument.JsonObject keyframe) {
        if (!isChannel(channel)) {
            return null;
        }
        String raw = keyframe.get("interpolation") instanceof ModelDocument.JsonString text ? text.value() : null;
        if (raw == null && keyframe.get("lerp_mode") instanceof ModelDocument.JsonString lerp) {
            raw = lerp.value();
        }
        return Map.entry(channel, interpolationCode(raw));
    }

    private static boolean isChannel(String channel) {
        return "rotation".equals(channel) || "position".equals(channel) || "scale".equals(channel);
    }

    /** 单个通道键的插值模式（原生形态里在 `lerp_mode`，烘焙形态里在 `interpolation`）。 */
    private static int interpolationOf(ModelDocument.JsonValue entry) {
        String raw = null;
        if (entry instanceof ModelDocument.JsonObject keyframe) {
            if (keyframe.get("lerp_mode") instanceof ModelDocument.JsonString lerp) {
                raw = lerp.value();
            } else if (keyframe.get("interpolation") instanceof ModelDocument.JsonString interp) {
                raw = interp.value();
            }
        }
        return interpolationCode(raw);
    }

    private static int interpolationCode(String raw) {
        if (raw == null) {
            return RawYsmModel.RawKeyframe.INTERPOLATION_LINEAR;
        }
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "step" -> RawYsmModel.RawKeyframe.INTERPOLATION_STEP;
            case "catmullrom", "catmull-rom" -> RawYsmModel.RawKeyframe.INTERPOLATION_CATMULLROM;
            default -> RawYsmModel.RawKeyframe.INTERPOLATION_LINEAR;
        };
    }
}
