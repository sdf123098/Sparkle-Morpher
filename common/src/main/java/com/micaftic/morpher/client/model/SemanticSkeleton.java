package com.micaftic.morpher.client.model;

import com.micaftic.morpher.resource.bundle.GeometryBaker;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 语义骨骼表：语义部位（{@code HEAD} / {@code RIGHT_UPPER_ARM} / …）→ 当前模型的实际骨骼名。
 *
 * <p>除了“叫什么”，还记“在哪一侧”：{@link #sideOf(String)} 返回目标骨骼枢轴 X 的符号。
 * 这一项是动作预设能否正确落地的前提——预设以 vanilla 人形参照系作者化
 * （右肢在 <b>−X</b>），而导入的 bbmodel / figura 常常左右相反（作者按自己视角命名，
 * 或直接镜像复制）。只按名字绑定而不看侧向，就会让所有带 Y/Z 分量的旋转整体镜像：
 * 挥手朝反方向摆、腾空时双腿由“张开”变“内收”。</p>
 *
 * <p>侧向 0（正中骨骼或无信息）必须由调用方当作“不镜像”处理——宁可保持现状，
 * 也不要对未知骨骼做猜测性镜像。</p>
 */
public class SemanticSkeleton {

    public static final SemanticSkeleton EMPTY = new SemanticSkeleton(Collections.emptyMap());

    /** 预设参照系的左符号：vanilla 人形里 {@code Left*} 在 +X。 */
    private static final float PRESET_LEFT_SIDE = 1.0f;
    /** 预设参照系的右符号：vanilla 人形里 {@code Right*} 在 −X。 */
    private static final float PRESET_RIGHT_SIDE = -1.0f;

    private final Map<String, String> boneTargets;

    /** 实际骨骼名 → 侧向（+1 / -1 / 0）。与 {@link #boneTargets} 分开建索引：调用方拿到的是实际名。 */
    private final Map<String, Float> boneSides;

    public SemanticSkeleton(Map<String, String> boneTargets) {
        this(boneTargets, Collections.emptyMap());
    }

    public SemanticSkeleton(Map<String, String> boneTargets, Map<String, Float> boneSides) {
        this.boneTargets = Collections.unmodifiableMap(new LinkedHashMap<>(boneTargets));
        this.boneSides = Collections.unmodifiableMap(new LinkedHashMap<>(boneSides));
    }

    public Map<String, String> getBoneTargets() {
        return this.boneTargets;
    }

    public String getTarget(String semanticBone) {
        return this.boneTargets.get(semanticBone);
    }

    /**
     * 实际骨骼的侧向：{@code +1} = 枢轴在 +X 侧，{@code -1} = 在 −X 侧，{@code 0} = 正中或未知。
     *
     * <p>未知一律返回 0，调用方必须按“不镜像”处理。</p>
     */
    public float sideOf(String actualBone) {
        if (actualBone == null || this.boneSides.isEmpty()) {
            return 0.0f;
        }
        Float side = this.boneSides.get(actualBone);
        return side == null ? 0.0f : side;
    }

    /**
     * 预设参照系里这个名字属于哪一侧：{@code Right*} / {@code ArmRight*} / {@code LegRight*} → −1，
     * {@code Left*} / {@code ArmLeft*} / {@code LegLeft*} → +1，中轴（Body/Head/Waist…）→ 0。
     */
    public static float presetSideOf(String presetBoneName) {
        String normalized = GeometryBaker.normalizeBoneName(presetBoneName);
        if (normalized.isEmpty()) {
            return 0.0f;
        }
        if (normalized.startsWith("right") || normalized.startsWith("armright") || normalized.startsWith("legright")) {
            return PRESET_RIGHT_SIDE;
        }
        if (normalized.startsWith("left") || normalized.startsWith("armleft") || normalized.startsWith("legleft")) {
            return PRESET_LEFT_SIDE;
        }
        return 0.0f;
    }

    /**
     * 预设骨名落到本模型的 {@code targetBoneName} 上时，是否需要镜像符号。
     *
     * <p>判据是“侧向相反”。任一侧未知（0）时返回 {@code false}：宁可保持现状，不做猜测性改写。</p>
     */
    public boolean mirrorsPresetBone(String presetBoneName, String targetBoneName) {
        float presetSide = presetSideOf(presetBoneName);
        if (presetSide == 0.0f) {
            return false;
        }
        float targetSide = sideOf(targetBoneName);
        return targetSide != 0.0f && presetSide * targetSide < 0.0f;
    }
}
