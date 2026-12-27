package com.micaftic.morpher.client.model;

import dev.spm.core.api.skeleton.BoneAliasTable;
import dev.spm.core.api.skeleton.BoneSemantic;
import dev.spm.core.api.skeleton.SkeletonBinding;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 语义骨骼表（2.4.0 起薄壳转调 {@code spm-core} 1.3.8 {@link SkeletonBinding} / {@link BoneAliasTable}）。
 *
 * <p>保留全部既有公共方法与 {@link #mirrorsPresetBone(String, String)} 语义不变：
 * 侧向 0（正中骨骼或无信息）一律按“不镜像”处理。</p>
 */
public class SemanticSkeleton {

    public static final SemanticSkeleton EMPTY = new SemanticSkeleton(Collections.emptyMap(), Collections.emptyMap(), SkeletonBinding.EMPTY);

    private final Map<String, String> boneTargets;
    private final Map<String, Float> boneSides;
    private final @Nullable SkeletonBinding coreBinding;

    public SemanticSkeleton(Map<String, String> boneTargets) {
        this(boneTargets, Collections.emptyMap(), null);
    }

    public SemanticSkeleton(Map<String, String> boneTargets, Map<String, Float> boneSides) {
        this(boneTargets, boneSides, null);
    }

    private SemanticSkeleton(Map<String, String> boneTargets, Map<String, Float> boneSides, @Nullable SkeletonBinding coreBinding) {
        this.boneTargets = Collections.unmodifiableMap(new LinkedHashMap<>(boneTargets));
        this.boneSides = Collections.unmodifiableMap(new LinkedHashMap<>(boneSides));
        this.coreBinding = coreBinding;
    }

    /**
     * 从内核 {@link SkeletonBinding} 构造宿主薄壳视图。
     *
     * <p>兼容历史语义键：{@code BODY} 缺席时回退 {@code WAIST}，
     * {@code LEFT_HAND_LOCATOR}/{@code RIGHT_HAND_LOCATOR} 缺席时回退 {@code LEFT_ITEM}/{@code RIGHT_ITEM}。</p>
     */
    public static SemanticSkeleton fromBinding(@Nullable SkeletonBinding binding) {
        if (binding == null || binding.isEmpty()) {
            return EMPTY;
        }
        LinkedHashMap<String, String> targets = new LinkedHashMap<>();
        for (Map.Entry<BoneSemantic, String> entry : binding.targets().entrySet()) {
            targets.put(entry.getKey().name(), entry.getValue());
        }
        if (!targets.containsKey(BoneSemantic.BODY.name())) {
            String waist = binding.targetOf(BoneSemantic.WAIST);
            if (waist != null) {
                targets.put(BoneSemantic.BODY.name(), waist);
            }
        }
        if (!targets.containsKey(BoneSemantic.LEFT_HAND_LOCATOR.name())) {
            String leftItem = binding.targetOf(BoneSemantic.LEFT_ITEM);
            if (leftItem != null) {
                targets.put(BoneSemantic.LEFT_HAND_LOCATOR.name(), leftItem);
            }
        }
        if (!targets.containsKey(BoneSemantic.RIGHT_HAND_LOCATOR.name())) {
            String rightItem = binding.targetOf(BoneSemantic.RIGHT_ITEM);
            if (rightItem != null) {
                targets.put(BoneSemantic.RIGHT_HAND_LOCATOR.name(), rightItem);
            }
        }
        return targets.isEmpty() ? EMPTY : new SemanticSkeleton(targets, binding.boneSides(), binding);
    }

    public Map<String, String> getBoneTargets() {
        return this.boneTargets;
    }

    public @Nullable String getTarget(String semanticBone) {
        return this.boneTargets.get(semanticBone);
    }

    public @Nullable String getTarget(@Nullable BoneSemantic semantic) {
        if (semantic == null) {
            return null;
        }
        if (this.coreBinding != null) {
            String direct = this.coreBinding.targetOf(semantic);
            if (direct != null) {
                return direct;
            }
            if (semantic == BoneSemantic.BODY) {
                return this.coreBinding.targetOf(BoneSemantic.WAIST);
            }
            if (semantic == BoneSemantic.WAIST) {
                return this.coreBinding.targetOf(BoneSemantic.BODY);
            }
            if (semantic == BoneSemantic.LEFT_HAND_LOCATOR || semantic == BoneSemantic.LEFT_ITEM) {
                String locator = this.coreBinding.targetOf(BoneSemantic.LEFT_HAND_LOCATOR);
                return locator != null ? locator : this.coreBinding.targetOf(BoneSemantic.LEFT_ITEM);
            }
            if (semantic == BoneSemantic.RIGHT_HAND_LOCATOR || semantic == BoneSemantic.RIGHT_ITEM) {
                String locator = this.coreBinding.targetOf(BoneSemantic.RIGHT_HAND_LOCATOR);
                return locator != null ? locator : this.coreBinding.targetOf(BoneSemantic.RIGHT_ITEM);
            }
        }
        String direct = this.boneTargets.get(semantic.name());
        if (direct != null) {
            return direct;
        }
        if (semantic == BoneSemantic.WAIST) {
            return this.boneTargets.get(BoneSemantic.BODY.name());
        }
        if (semantic == BoneSemantic.LEFT_ITEM) {
            return this.boneTargets.get(BoneSemantic.LEFT_HAND_LOCATOR.name());
        }
        if (semantic == BoneSemantic.RIGHT_ITEM) {
            return this.boneTargets.get(BoneSemantic.RIGHT_HAND_LOCATOR.name());
        }
        return null;
    }

    public @Nullable SkeletonBinding getCoreBinding() {
        return this.coreBinding;
    }

    /** 实际骨骼的侧向：{@code +1} = +X，{@code -1} = −X，{@code 0} = 正中或未知。 */
    public float sideOf(String actualBone) {
        if (this.coreBinding != null) {
            return this.coreBinding.sideOf(actualBone);
        }
        if (actualBone == null || this.boneSides.isEmpty()) {
            return 0.0f;
        }
        Float side = this.boneSides.get(actualBone);
        return side == null ? 0.0f : side;
    }

    /** 预设参照系侧向：薄壳转调 {@link BoneAliasTable#presetSideOf(String)}。 */
    public static float presetSideOf(String presetBoneName) {
        return BoneAliasTable.presetSideOf(presetBoneName);
    }

    /** 预设骨名落到目标骨骼上时是否需要镜像符号：转调内核侧向判据。 */
    public boolean mirrorsPresetBone(String presetBoneName, String targetBoneName) {
        if (this.coreBinding != null) {
            return this.coreBinding.mirrorsPresetBone(presetBoneName, targetBoneName);
        }
        float presetSide = BoneAliasTable.presetSideOf(presetBoneName);
        if (presetSide == 0.0f) {
            return false;
        }
        float targetSide = sideOf(targetBoneName);
        return targetSide != 0.0f && presetSide * targetSide < 0.0f;
    }
}
