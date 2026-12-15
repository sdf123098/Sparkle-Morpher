package com.micaftic.morpher.client.model.core;

import dev.spm.core.api.BonePose;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.format.bbmodel.BbmodelAnimationLibrary;

import java.util.List;
/**
 * 内核动画库的**运行时采样通道**：按宿主帧时钟给出的 {@code deltaSeconds} 调用
 * {@code BbmodelAnimationLibrary.sample(name, elapsed, delta, ...)}。
 *
 * <h2>为什么需要它</h2>
 * 宿主常规播放路径是「{@code ClipSpec}（作者单位关键帧）→ {@code PoseAnimationLibrary}"
 * （内核 scene）按 60Hz 固定步求值。那条路径有两个已确认的边界：
 * <ul>
 *   <li>{@code PoseAnimationLibrary} 的解码器不接受 {@code anim_time_update} 字段
 *       （1.3.5 的允许字段表里没有它），所以写成 {@code ClipSpec} 的动画无法表达
 *       「Molang 关键帧按 anim_time_update 推进」的语义；</li>
 *   <li>{@code CodedAnimationCollection}/{@code PoseAnimationPlayer} 内部固定
 *       {@code delta_time = 1/60}，宿主拿不到「把这一帧的真实 delta 交给求值器」的接缝
 *       （{@code PoseAnimationLibrary} 是 final，构造器私有）。</li>
 * </ul>
 * 于是内核在 1.3.5 提供的 {@code sample(..., deltaSeconds, ...)} 只有库能用到。
 * 本类就是宿主持有的那一条通道：{@link #sample} 把帧 delta 原样交给内核，
 * 让 {@code anim_time_update} / {@code blend_weight} 的 Molang 求值真正按这一帧推进。
 *
 * <p>它输出的是内核通道值（弧度 / block / 倍率），与 {@code ModelScenePose.writeBonePose}
 * 这类既有的「内核 → 宿主」桥接口径一致，因此不需要再做一次轴换算。</p>
 *
 * <h2>生效范围</h2>
 * 只有「写了 {@code anim_time_update} 或者是 Molang {@code blend_weight}」的 clip 才需要走这里
 * （{@link #handles(String)}）；其它 clip 走固定步的 {@code ClipSpec} 路径即可，两条路径对它们
 * 的输出本来就一致（见 {@code CoreAnimationEquivalenceTest}）。
 */
public final class CoreClipRuntime {

    private final BbmodelAnimationLibrary library;
    private final ModelDocument document;
    private final int boneCount;

    private CoreClipRuntime(BbmodelAnimationLibrary library, ModelDocument document) {
        this.library = library;
        this.document = document;
        this.boneCount = document.skeleton().boneCount();
    }

    /** 无动画时返回 {@code null}（调用方据此完全跳过运行时通道）。 */
    public static CoreClipRuntime of(ModelDocument document, BbmodelAnimationLibrary library) {
        if (document == null || library == null || library.clipCount() == 0) {
            return null;
        }
        return new CoreClipRuntime(library, document);
    }

    /** 这条 clip 是否需要运行时通道（只有它能表达 anim_time_update / Molang blend_weight）。 */
    public boolean handles(String clipName) {
        if (clipName == null || !this.library.contains(clipName)) {
            return false;
        }
        BbmodelAnimationLibrary.Clip clip = this.library.clip(clipName);
        return clip.animTimeUpdate() != null && !clip.animTimeUpdate().isBlank();
    }

    /** 作者写的 {@code anim_time_update} 原文（诊断用）；没写返回 {@code null}。 */
    public String animTimeUpdate(String clipName) {
        return this.library.contains(clipName) ? this.library.clip(clipName).animTimeUpdate() : null;
    }

    public List<String> clipNames() {
        return this.library.names();
    }

    public int boneCount() {
        return this.boneCount;
    }

    /**
     * 按「本帧已播放时长 + 本帧 delta」采样一条 clip。
     *
     * @param elapsedSeconds 宿主时钟给出的动画局部时间（秒）
     * @param deltaSeconds   本帧真实 delta（秒）；{@code anim_time_update} 以 {@code query.delta_time} 读它
     */
    public BonePose sample(String clipName, double elapsedSeconds, double deltaSeconds) {
        int components = this.boneCount * 3;
        float[] rotations = new float[components];
        float[] translations = new float[components];
        float[] scales = new float[components];
        java.util.Arrays.fill(scales, 1f);
        this.library.sample(clipName, elapsedSeconds, deltaSeconds, rotations, translations, scales);
        // 内核通道值 + 「不隐藏、发光默认」的通道模板：与 PoseAnimationPlayer 产出的形状一致。
        boolean[] hidden = new boolean[this.boneCount];
        int[] glow = new int[this.boneCount];
        java.util.Arrays.fill(glow, 255);
        return new BonePose(rotations, translations, scales, hidden, hidden.clone(), glow);
    }

    /** 文档（诊断/调试用）。 */
    public ModelDocument document() {
        return this.document;
    }
}
