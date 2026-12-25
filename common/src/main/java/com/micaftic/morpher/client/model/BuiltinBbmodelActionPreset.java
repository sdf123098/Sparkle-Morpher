package com.micaftic.morpher.client.model;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.resource.bundle.AnimationMapper;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.action.ActionBindingTable;
import dev.spm.core.api.action.ActionCatalog;
import dev.spm.core.api.action.ActionDescriptor;
import dev.spm.core.api.action.ActionId;
import dev.spm.core.api.action.ActionPerspective;
import dev.spm.core.api.action.EngineActionLibrary;
import dev.spm.core.api.action.ModelClipInventory;
import dev.spm.core.api.action.YsmBinder;
import it.unimi.dsi.fastutil.objects.Object2ReferenceLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMaps;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * bbmodel / figura 导入模型专用的内建动作动画预设。
 *
 * <p>这套预设与 YSM 原生的 {@link BuiltinDefaultActionPreset} <b>完全隔离</b>：
 * 独立的资源目录、独立的清单、独立的缓存。动画针对 vanilla 玩家骨骼
 * （{@code Head/Body/LeftArm/RightArm/LeftLeg/RightLeg} 等）作者化，
 * 不复用、不依赖 YSM 的骨骼层级与动作内容。</p>
 *
 * <p>2.4.0 起额外提供 {@link #mainActionsById()} / {@link #armActionsById()} /
 * {@link #engineActionLibrary()}，将 {@code extra0..extra3} 映射为语义表情目录项
 * （{@code action.wave} / {@code action.sit_emote} / {@code action.cheer} / {@code action.point}），
 * 原方法保留供 {@code LEGACY} 逃生阀与既有测试使用。</p>
 */
public final class BuiltinBbmodelActionPreset {

    private static final String BASE_PATH = "/assets/sparkle_morpher/builtin/bbmodel/animations/";

    private static final Map<String, String> PLAYER_ANIMATION_FILES = createPlayerAnimationFiles();

    private static volatile Map<String, AnimationClipSet> playerAnimations;
    private static volatile Map<ActionId, ClipSpec> cachedMainActionsById;
    private static volatile Map<ActionId, ClipSpec> cachedArmActionsById;
    private static volatile EngineActionLibrary cachedEngineLibrary;

    private BuiltinBbmodelActionPreset() {
    }

    public static Map<String, AnimationClipSet> playerAnimations() {
        Map<String, AnimationClipSet> cached = playerAnimations;
        if (cached == null) {
            synchronized (BuiltinBbmodelActionPreset.class) {
                cached = playerAnimations;
                if (cached == null) {
                    cached = loadPlayerAnimations();
                    playerAnimations = cached;
                }
            }
        }
        return cached;
    }

    public static Object2ReferenceMap<String, ClipSpec> mainAnimations() {
        Object2ReferenceLinkedOpenHashMap<String, ClipSpec> animations = new Object2ReferenceLinkedOpenHashMap<>();
        for (Map.Entry<String, AnimationClipSet> entry : playerAnimations().entrySet()) {
            if (!"fp_arm".equals(entry.getKey())) {
                animations.putAll(entry.getValue().getAnimations());
            }
        }
        return Object2ReferenceMaps.unmodifiable(animations);
    }

    public static Object2ReferenceMap<String, ClipSpec> armAnimations() {
        AnimationClipSet armFile = playerAnimations().get("fp_arm");
        if (armFile == null) {
            return Object2ReferenceMaps.emptyMap();
        }
        return Object2ReferenceMaps.unmodifiable(new Object2ReferenceLinkedOpenHashMap<>(armFile.getAnimations()));
    }

    /** 2.4.0 语义动作映射：bbmodel 内置第三人称预设按 {@link ActionId} 索引。 */
    public static Map<ActionId, ClipSpec> mainActionsById() {
        Map<ActionId, ClipSpec> cached = cachedMainActionsById;
        if (cached == null) {
            synchronized (BuiltinBbmodelActionPreset.class) {
                cached = cachedMainActionsById;
                if (cached == null) {
                    ensureActionIndexLoaded();
                    cached = cachedMainActionsById;
                }
            }
        }
        return cached;
    }

    /** 2.4.0 语义动作映射：bbmodel 内置第一人称手臂预设按 {@link ActionId} 索引。 */
    public static Map<ActionId, ClipSpec> armActionsById() {
        Map<ActionId, ClipSpec> cached = cachedArmActionsById;
        if (cached == null) {
            synchronized (BuiltinBbmodelActionPreset.class) {
                cached = cachedArmActionsById;
                if (cached == null) {
                    ensureActionIndexLoaded();
                    cached = cachedArmActionsById;
                }
            }
        }
        return cached;
    }

    /** 2.4.0 内核 {@link EngineActionLibrary} 适配视图，供 {@code ActionResolver} 二级回落使用。 */
    public static EngineActionLibrary engineActionLibrary() {
        EngineActionLibrary cached = cachedEngineLibrary;
        if (cached == null) {
            synchronized (BuiltinBbmodelActionPreset.class) {
                cached = cachedEngineLibrary;
                if (cached == null) {
                    ensureActionIndexLoaded();
                    cached = cachedEngineLibrary;
                }
            }
        }
        return cached;
    }

    private static void ensureActionIndexLoaded() {
        Object2ReferenceMap<String, ClipSpec> main = mainAnimations();
        Object2ReferenceMap<String, ClipSpec> arm = armAnimations();
        ActionCatalog catalog = ActionCatalog.defaultCatalog();

        LinkedHashMap<ActionId, String> explicitTp = new LinkedHashMap<>();
        putIfPresent(explicitTp, main, "action.wave", "extra0");
        putIfPresent(explicitTp, main, "action.sit_emote", "extra1");
        putIfPresent(explicitTp, main, "action.cheer", "extra2");
        putIfPresent(explicitTp, main, "action.point", "extra3");
        putIfPresent(explicitTp, main, "action.item_hold:fishing", "hold_mainhand:fishing_rod");
        putIfPresent(explicitTp, main, "action.lance_hold", "hold_mainhand:lance");
        putIfPresent(explicitTp, main, "action.lance_charge", "use_mainhand:lance");
        putIfPresent(explicitTp, main, "action.lance_thrust", "swing:lance");
        putIfPresent(explicitTp, main, "action.lance_jab", "swing:lance");
        putIfPresent(explicitTp, main, "action.lance_lunge", "swing:lance");
        putIfPresent(explicitTp, main, "action.lance_ride_hold", "hold_mainhand:lance");
        putIfPresent(explicitTp, main, "action.lance_ride_charge", "use_mainhand:lance");
        putIfPresent(explicitTp, main, "action.lance_fall_flying_charge", "use_mainhand:lance");

        LinkedHashMap<ActionId, String> explicitFp = new LinkedHashMap<>();
        putIfPresent(explicitFp, arm, "action.item_hold:fishing", "hold_mainhand:fishing_rod");
        putIfPresent(explicitFp, arm, "action.lance_hold", "hold_mainhand:lance");
        putIfPresent(explicitFp, arm, "action.lance_charge", "use_mainhand:lance");
        putIfPresent(explicitFp, arm, "action.lance_thrust", "swing:lance");
        putIfPresent(explicitFp, arm, "action.lance_jab", "swing:lance");
        putIfPresent(explicitFp, arm, "action.lance_lunge", "swing:lance");
        putIfPresent(explicitFp, arm, "action.lance_ride_hold", "hold_mainhand:lance");
        putIfPresent(explicitFp, arm, "action.lance_ride_charge", "use_mainhand:lance");
        putIfPresent(explicitFp, arm, "action.lance_fall_flying_charge", "use_mainhand:lance");
        for (int i = 0; i < 8; i++) {
            putIfPresent(explicitFp, arm, "action.parallel_slot:" + i, "parallel" + i);
        }

        ActionBindingTable bound = YsmBinder.INSTANCE.bind(
                catalog,
                ModelClipInventory.of(main.keySet(), arm.keySet()),
                explicitTp,
                explicitFp);

        LinkedHashMap<ActionId, ClipSpec> mainById = new LinkedHashMap<>();
        LinkedHashMap<ActionId, ClipSpec> armById = new LinkedHashMap<>();
        EngineActionLibrary.Builder libBuilder = EngineActionLibrary.builder();

        for (ActionDescriptor descriptor : catalog.descriptors()) {
            ActionId id = descriptor.id();
            bound.resolveClip(id, ActionPerspective.THIRD_PERSON).ifPresent(clipName -> {
                ClipSpec spec = main.get(clipName);
                if (spec != null) {
                    mainById.put(id, spec);
                    libBuilder.thirdPerson(id, clipName);
                }
            });
            bound.resolveClip(id, ActionPerspective.FIRST_PERSON).ifPresent(clipName -> {
                ClipSpec spec = arm.get(clipName);
                if (spec != null) {
                    armById.put(id, spec);
                    libBuilder.firstPerson(id, clipName);
                }
            });
        }

        cachedMainActionsById = Collections.unmodifiableMap(mainById);
        cachedArmActionsById = Collections.unmodifiableMap(armById);
        cachedEngineLibrary = libBuilder.build();
    }

    private static void putIfPresent(
            Map<ActionId, String> target,
            Object2ReferenceMap<String, ClipSpec> clips,
            String actionKey,
            String clipName) {
        if (clips.containsKey(clipName)) {
            target.put(ActionId.of(actionKey), clipName);
        }
    }

    private static Map<String, AnimationClipSet> loadPlayerAnimations() {
        LinkedHashMap<String, AnimationClipSet> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : PLAYER_ANIMATION_FILES.entrySet()) {
            byte[] data = readResource(BASE_PATH + entry.getValue());
            if (data == null) {
                YesSteveModel.LOGGER.warn("[SM] Missing builtin bbmodel action preset file {}", entry.getValue());
                continue;
            }
            try {
                RawYsmModel.RawAnimationFile rawFile = com.micaftic.morpher.resource.YsmAnimationParsing.parseAnimationFile(data);
                // 内置预设的作者角按 Java 模型的俯仰语义书写（手臂前举 = 负 X），而宿主/内核这条链
                // 用的是 Bedrock 侧约定，差一个 X 符号：不翻的话挥手抬到身后、挥剑从背后起手。
                // 必须在 XYZ→ZYX 欧拉重排之前翻转作者角：如果在重排之后只翻 X，会破坏多轴旋转的
                // Y/Z 耦合（|x| 越过 90° 后外展变内收，导致 jump/ladder/swing_offhand 等手臂内缩）。
                // 这一翻放在这里而不是 CoreEulerCompat —— 后者是「宿主 clip 采样 == 内核采样」
                // 等价测试的换算常数，动它会同时改掉模型自带动画。
                flipPresetPitch(rawFile);
                // 预设动画的 rotation keyframe 是 Blockbench 原始欧拉角(THREE 'XYZ' 序)，
                // 必须转换为 YSM 渲染端语义，否则多轴旋转动画镜像。
                com.micaftic.morpher.client.model.core.CoreEulerCompat.convertRawAnimationFile(rawFile);
                Map<String, ClipSpec> animations = AnimationMapper.buildAnimations(rawFile, false);
                animations.values().forEach(animation -> {
                    if (animation.sourceKey() == null) {
                        animation.setSourceKey(entry.getKey());
                    }
                });
                result.put(entry.getKey(), new AnimationClipSet(animations));
            } catch (Exception e) {
                YesSteveModel.LOGGER.warn("[SM] Failed to load builtin bbmodel action preset file {}", entry.getValue(), e);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, String> createPlayerAnimationFiles() {
        LinkedHashMap<String, String> files = new LinkedHashMap<>();
        // 基础游戏动作（状态驱动：idle/walk/run/fly/elytra/swim/sneak/jump/...）
        files.put("main", "main.animation.json");
        // 通用轮盘表情（extra0/extra1/...）
        files.put("extra", "extra.animation.json");
        // 第一人称手臂动画（fp_arm 条目全部进 arm 表：并行槽 + 武器兜底）
        files.put("fp_arm", "fp.arm.animation.json");
        return Collections.unmodifiableMap(files);
    }

    /**
     * 内置预设的俯仰符号修正：把每个 rotation 关键帧的 X 取负（pre/post 都取）。
     *
     * <p>预设文件按 Java 模型的俯仰语义作者化（手臂前举 = 负 X），而宿主存储/内核这条链是
     * Bedrock 侧约定。差一个 X 符号的后果是整条动作链前后颠倒：挥手的右手抬到身后、
     * 挥剑从背后起手、持盾手臂背在身后（2026-12-02 录屏实测）。</p>
     *
     * <p>只动 X：Y/Z 与位置/缩放按原样进宿主，多轴姿态由 {@code CoreEulerCompat} 的欧拉重排负责。</p>
     */
    private static void flipPresetPitch(RawYsmModel.RawAnimationFile file) {
        if (file == null || file.animations == null) {
            return;
        }
        for (RawYsmModel.RawAnimation animation : file.animations.values()) {
            if (animation == null || animation.boneAnimations == null) {
                continue;
            }
            for (RawYsmModel.RawBoneAnimation boneAnimation : animation.boneAnimations) {
                if (boneAnimation == null || boneAnimation.rotation == null) {
                    continue;
                }
                for (RawYsmModel.RawKeyframe keyframe : boneAnimation.rotation) {
                    negatePitch(keyframe, keyframe == null ? null : keyframe.postData);
                    if (keyframe != null && keyframe.hasPreData) {
                        negatePitch(keyframe, keyframe.preData);
                    }
                }
            }
        }
    }

    /** 数值分量才取负；Molang 字符串保持原样。 */
    private static void negatePitch(RawYsmModel.RawKeyframe keyframe, Object[] data) {
        if (keyframe == null || data == null || data.length < 3 || !(data[0] instanceof Number value)) {
            return;
        }
        data[0] = -value.floatValue();
    }

    private static byte[] readResource(String path) {
        try (InputStream in = BuiltinBbmodelActionPreset.class.getResourceAsStream(path)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            YesSteveModel.LOGGER.warn("[SM] Failed to read builtin bbmodel action preset resource {}", path, e);
            return null;
        }
    }
}
