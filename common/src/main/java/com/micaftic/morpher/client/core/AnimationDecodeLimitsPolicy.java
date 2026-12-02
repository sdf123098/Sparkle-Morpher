package com.micaftic.morpher.client.core;

import dev.spm.core.scene.AnimationDecodeLimits;

/**
 * 解码上限的来源策略：本机模型用 {@link AnimationDecodeLimits#localYsm()}，网络/P2P 来源用
 * {@link AnimationDecodeLimits#peer()}。
 *
 * <p>为什么需要区分：{@code localYsm()} 的上限按「用户自己选的模型、可以慢一点也要能跑」设定，
 * 而 {@code peer()} 按「陌生来源、必须假设上限被恶意撑满」设定。宿主过去对所有来源都用
 * {@code localYsm()}，等于把对等网来的动画载荷当作本机可信数据解码。</p>
 *
 * <h2>开关</h2>
 * {@link #setPeerLimitsEnforced(boolean)} 默认 {@code true}：网络来源按 {@code peer()} 上限；
 * 关掉它则退回「一律 {@code localYsm()}」，用于排查「某个对等网模型在本机好、在别人那被拒」
 * 这类问题时对照实验。开关只影响**上限选择**，不改变判定来源（来源来自模型 id 的 {@code peer:}
 * 前缀，与 {@code PeerMotionSync}/{@code OuterFileTexture} 用的是同一个约定）。
 */
public final class AnimationDecodeLimitsPolicy {

    /** 模型来源。 */
    public enum Origin {
        /** 本地磁盘 / 云盘下载后由用户明确选择：按本机上限。 */
        LOCAL,
        /** 对等网 / 网络来源：按 peer 上限（除非开关关闭）。 */
        PEER
    }

    /** 模型 id 的对等网前缀，与 {@code PeerMotionSync.handles} 的判定保持一致。 */
    public static final String PEER_ID_PREFIX = "peer:";

    private static volatile boolean peerLimitsEnforced = true;

    private AnimationDecodeLimitsPolicy() {
    }

    /** 网络来源是否按 peer 上限解码（默认 {@code true}）。 */
    public static boolean peerLimitsEnforced() {
        return peerLimitsEnforced;
    }

    /** 开关：{@code true} = 网络来源按 {@code peer()}，{@code false} = 一律 {@code localYsm()}。 */
    public static void setPeerLimitsEnforced(boolean enforced) {
        peerLimitsEnforced = enforced;
    }

    /** 来源 → 上限。 */
    public static AnimationDecodeLimits limitsFor(Origin origin) {
        if (origin == Origin.PEER && peerLimitsEnforced) {
            return AnimationDecodeLimits.peer();
        }
        return AnimationDecodeLimits.localYsm();
    }

    /** 模型 id → 来源（{@code peer:} 前缀 = 网络来源；{@code null}/其它 = 本机）。 */
    public static Origin classify(String modelId) {
        return modelId != null && modelId.startsWith(PEER_ID_PREFIX) ? Origin.PEER : Origin.LOCAL;
    }

    /** 便捷：模型 id → 上限。 */
    public static AnimationDecodeLimits limitsForModelId(String modelId) {
        return limitsFor(classify(modelId));
    }

    /**
     * 模型 id → 「是否按对等网信任档处理」这一个布尔。
     *
     * <p>凡是需要「网络来源要不要更严」的入口（动画解码上限、函数/脚本加载的 peer 档、
     * 贴图的 peer 上传通道、批量解码的字节计量）都必须调用这里，而不是各自再写一次
     * {@code modelId.startsWith("peer:")}：同一个模型从哪条入口进来，判定的来源必须一致。</p>
     */
    public static boolean peerScope(String modelId) {
        return classify(modelId) == Origin.PEER;
    }
}
