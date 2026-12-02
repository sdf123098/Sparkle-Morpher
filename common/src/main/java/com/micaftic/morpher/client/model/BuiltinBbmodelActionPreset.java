package com.micaftic.morpher.client.model;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.resource.bundle.AnimationMapper;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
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
 * <p>缺失的资源文件会被安全跳过（记 warn 后继续），因此在动作内容尚未
 * 完整补齐前，本类也能正常加载已存在的部分。</p>
 */
public final class BuiltinBbmodelActionPreset {

    private static final String BASE_PATH = "/assets/sparkle_morpher/builtin/bbmodel/animations/";

    private static final Map<String, String> PLAYER_ANIMATION_FILES = createPlayerAnimationFiles();

    private static volatile Map<String, AnimationClipSet> playerAnimations;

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
                // 预设动画的 rotation keyframe 是 Blockbench 原始欧拉角(THREE 'XYZ' 序)，
                // 必须转换为 YSM 渲染端语义，否则多轴旋转动画镜像。
                com.micaftic.morpher.client.model.core.CoreEulerCompat.convertRawAnimationFile(rawFile);
                // 内置预设的作者角按 Java 模型的俯仰语义书写（手臂前举 = 负 X），而宿主/内核这条链
                // 用的是 Bedrock 侧约定，差一个 X 符号：不翻的话挥手抬到身后、挥剑从背后起手。
                // 这一翻放在这里而不是 CoreEulerCompat —— 后者是「宿主 clip 采样 == 内核采样」
                // 等价测试的换算常数，动它会同时改掉模型自带动画。
                flipPresetPitch(rawFile);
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
