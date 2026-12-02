package com.micaftic.morpher.client.core;

import dev.spm.core.api.AnimationCapabilities;
import dev.spm.core.api.ModelSummary;
import org.jetbrains.annotations.Nullable;

/**
 * 宿主侧「这个模型的动画能力到底生效了什么」的唯一真相来源。
 *
 * <p>数据来自内核 {@code ImportResult.summary()}（{@link ModelSummary#animation()}）：
 * 每一个布尔都是产出文档的那个导入器**实测**出来的，不是「文件里有这个字段」。宿主凡是需要回答
 * 「有没有 timeline / 有没有 sound cue / 这套动画到底会不会动」的地方，都读这里，不再自己
 * 翻 {@code RawAnimation} 的字段猜。</p>
 *
 * <h2>三种状态</h2>
 * <ul>
 *   <li>{@link Coverage#MEASURED} —— 内核实测（bbmodel 工程/包、Figura 包）；</li>
 *   <li>{@link Coverage#NOT_PROBED} —— 内核明确说「本 build 对该格式不做能力测量」，
 *       此时所有布尔只能当「未断言」，宿主不得据此判定缺失；</li>
 *   <li>{@link Coverage#UNAVAILABLE} —— 走得不是内核导入（YSM 原生、空模型、老测试夹具），
 *       宿主只能沿用自己那份数据。</li>
 * </ul>
 *
 * <p>因此 {@link #hasTimeline()} 的语义是「能断言有」；{@code false} 并不等于「一定没有」，
 * 只有 {@link #authoritative()} 为真时才是否定证据。</p>
 */
public record AnimationCapabilityProfile(Coverage coverage, boolean rotation, boolean position, boolean scale,
                                         boolean override, boolean blendWeight, boolean startDelay,
                                         boolean timeline, boolean soundCues, boolean particleCues,
                                         boolean controllers, boolean molangKeyframes, boolean animTimeUpdate) {

    /** 能力记录的来源强度。 */
    public enum Coverage {
        /** 内核实测：布尔可信，{@code false} 就是「不生效」。 */
        MEASURED,
        /** 内核声明该格式不测量：布尔一律「未断言」。 */
        NOT_PROBED,
        /** 没有内核摘要（非内核导入或老夹具）：宿主只能沿用自身数据。 */
        UNAVAILABLE
    }

    public AnimationCapabilityProfile {
        if (coverage == null) {
            throw new IllegalArgumentException("Missing capability coverage");
        }
    }

    /** 没有摘要时的占位：一切「未断言」。 */
    public static AnimationCapabilityProfile unavailable() {
        return new AnimationCapabilityProfile(Coverage.UNAVAILABLE, false, false, false, false, false, false,
                false, false, false, false, false, false);
    }

    /** 从内核导入摘要取能力；摘要缺失时返回 {@link #unavailable()}。 */
    public static AnimationCapabilityProfile fromSummary(@Nullable ModelSummary summary) {
        return summary == null ? unavailable() : of(summary.animation());
    }

    /** 从内核能力记录转换。 */
    public static AnimationCapabilityProfile of(AnimationCapabilities capabilities) {
        if (capabilities == null) {
            return unavailable();
        }
        Coverage coverage = capabilities.coverage() == AnimationCapabilities.Coverage.MEASURED
                ? Coverage.MEASURED : Coverage.NOT_PROBED;
        return new AnimationCapabilityProfile(coverage, capabilities.rotation(), capabilities.position(),
                capabilities.scale(), capabilities.override(), capabilities.blendWeight(),
                capabilities.startDelay(), capabilities.timeline(), capabilities.soundCues(),
                capabilities.particleCues(), capabilities.controllers(), capabilities.molangKeyframes(),
                capabilities.animTimeUpdate());
    }

    /** 布尔是否可作否定证据。 */
    public boolean authoritative() {
        return this.coverage == Coverage.MEASURED;
    }

    /** 内核实测「有 timeline」——「有没有 timeline」在宿主侧只有这一个判断入口。 */
    public boolean hasTimeline() {
        return this.timeline;
    }

    /** 内核实测「有 sound cue」。 */
    public boolean hasSoundCues() {
        return this.soundCues;
    }

    /** 内核实测「有 particle cue」。 */
    public boolean hasParticleCues() {
        return this.particleCues;
    }

    /** 内核实测「有可执行的 animation controller」。 */
    public boolean hasControllers() {
        return this.controllers;
    }

    /** 任意一项生效（实测为真的集合非空）。 */
    public boolean hasAny() {
        return this.rotation || this.position || this.scale || this.override || this.blendWeight
                || this.startDelay || this.timeline || this.soundCues || this.particleCues
                || this.controllers || this.molangKeyframes || this.animTimeUpdate;
    }

    /** 日志/诊断用的一行摘要。 */
    public String describe() {
        if (this.coverage == Coverage.UNAVAILABLE) {
            return "capabilities unavailable (no kernel summary)";
        }
        if (this.coverage == Coverage.NOT_PROBED) {
            return "capabilities not probed by the kernel for this format";
        }
        return "capabilities measured: rotation=" + this.rotation + " position=" + this.position
                + " scale=" + this.scale + " override=" + this.override + " blendWeight=" + this.blendWeight
                + " startDelay=" + this.startDelay + " timeline=" + this.timeline
                + " soundCues=" + this.soundCues + " particleCues=" + this.particleCues
                + " controllers=" + this.controllers + " molangKeyframes=" + this.molangKeyframes
                + " animTimeUpdate=" + this.animTimeUpdate;
    }
}
