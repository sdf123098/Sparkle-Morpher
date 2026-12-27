package com.micaftic.morpher.client.core;

import com.micaftic.morpher.YesSteveModel;
import dev.spm.core.scene.AnimationDecodeLimits;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 解码上限的来源策略：本机模型用 {@link #localProfile()}（{@code localYsm()} 之上再放宽表达式体量），
 * 网络/P2P 来源用 {@link AnimationDecodeLimits#peer()}。
 *
 * <p>为什么需要区分：{@code localYsm()} 的上限按「用户自己选的模型、可以慢一点也要能跑」设定，
 * 而 {@code peer()} 按「陌生来源、必须假设上限被恶意撑满」设定。宿主过去对所有来源都用
 * {@code localYsm()}，等于把对等网来的动画载荷当作本机可信数据解码。</p>
 *
 * <h2>开关</h2>
 * {@link #setPeerLimitsEnforced(boolean)} 默认 {@code true}：网络来源按 {@code peer()} 上限；
 * 关掉它则退回「一律本机档」，用于排查「某个对等网模型在本机好、在别人那被拒」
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

    /**
     * 本机模型期望的单表达式源码上限：2 MiB（= spm-core 1.3.9 {@code localTrusted()} 的档位）。
     *
     * <p>Aly-Deepseek v1.1.0 的 5 个物理（yyhq）片段各有 104 条骨骼通道，<b>单个</b>表达式的源码
     * 就有 340–362 KB（实测 344683 / 344683 / 357681 / 361561 / 362048 字符），
     * {@code localYsm()} 的 131072 不够，核心会抛
     * {@code MolangException: Animation expression source limit exceeded} 并把片段丢弃。</p>
     */
    public static final int LOCAL_SINGLE_EXPRESSION_CHARS = 2 * 1024 * 1024;

    /** 本机模型期望的全会话累计表达式上限：128 MiB（= {@code localTrusted()} 的总量档）。 */
    public static final int LOCAL_TOTAL_EXPRESSION_CHARS = 128 * 1024 * 1024;

    /** 一次性探测的目标方法名：spm-core 1.3.9 新增的可信本机档。 */
    private static final String TRUSTED_PROFILE_METHOD = "localTrusted";

    private static volatile boolean peerLimitsEnforced = true;
    private static volatile AnimationDecodeLimits localProfile;
    private static volatile boolean localProfileResolved;
    /** 每个 JVM 只播报一次探测结果（命中或退回都只播一次），避免每个模型刷一行。 */
    private static final Set<String> REPORTED_PROFILE_LOGS = ConcurrentHashMap.newKeySet();

    private AnimationDecodeLimitsPolicy() {
    }

    /**
     * 本机模型的解码档：能拿到 {@code AnimationDecodeLimits.localTrusted()}（spm-core 1.3.9+）就用它
     * （单表达式 2 MiB / 累计 128 MiB）；拿不到（更早的核心钉版）就退回 {@link AnimationDecodeLimits#localYsm()}。
     * 网络 / peer 来源仍走 {@code peer()}，不受这个档位影响。
     *
     * <p><b>为什么是反射而不是直接调用：</b>四仓现在钉的是 1.3.9，{@code localTrusted()} 就在编译类路径上，
     * 直接调用能过编译；但钉版不是只上不下 —— 排障时回退到 1.3.8 那条 artifact（以及 1.21.1 仓的旧钉版）
     * 会让直接调用连编译都过不了，而探测路径只是安静地退回 {@code localYsm()}。代价只有一次性查找
     * （失败也缓存，且只播报一次日志），换来同一份宿主源码在 1.3.8 / 1.3.9 两个钉版上都能构建并正确降级。
     * 「1.3.9 真的钉上去了」这件事由 {@code AnimationDecodeLimitsPolicyTest#coreTrustedTierMustExist} 硬断言。</p>
     */
    public static AnimationDecodeLimits localProfile() {
        if (localProfileResolved) {
            return localProfile;
        }
        synchronized (AnimationDecodeLimitsPolicy.class) {
            if (!localProfileResolved) {
                localProfile = resolveLocalProfile(AnimationDecodeLimits.class, TRUSTED_PROFILE_METHOD);
                localProfileResolved = true;
            }
        }
        return localProfile;
    }

    /**
     * 探测并选定本机档。{@code owner}/{@code method} 参数化是为了让测试用桩类走同一段逻辑。
     *
     * <ul>
     *   <li>找到 {@code localTrusted()}：原样使用，INFO 一次；</li>
     *   <li>找不到：退回 {@code localYsm()}，WARN 一次，说明「超过 131072 字符的物理片段仍会被拒，
     *       该核心钉版没有可信本机档」。</li>
     * </ul>
     */
    static AnimationDecodeLimits resolveLocalProfile(Class<?> owner, String method) {
        AnimationDecodeLimits trusted = lookupTrustedProfile(owner, method);
        if (trusted != null) {
            logProfileDecisionOnce("local-trusted", () -> YesSteveModel.LOGGER.info(
                    "[SM-ANIM] Local animation decode limits use spm-core localTrusted(): single={} total={} characters "
                            + "(localYsm() would cap a single expression at {}).",
                    trusted.maximumExpressionCharacters(), trusted.maximumTotalExpressionCharacters(),
                    AnimationDecodeLimits.localYsm().maximumExpressionCharacters()));
            return trusted;
        }
        AnimationDecodeLimits fallback = AnimationDecodeLimits.localYsm();
        logProfileDecisionOnce("local-ysm-fallback", () -> YesSteveModel.LOGGER.warn(
                "[SM-ANIM] This spm-core pin has no localTrusted() profile; physics clips above {} chars stay rejected "
                        + "(localYsm(): single={} total={}).",
                fallback.maximumExpressionCharacters(),
                fallback.maximumExpressionCharacters(), fallback.maximumTotalExpressionCharacters()));
        return fallback;
    }

    /**
     * 只接受「静态、无参、返回 {@link AnimationDecodeLimits}」的公共方法；缺失或签名不符都返回
     * {@code null}（= 这个核心版本没有可信本机档）。
     */
    private static AnimationDecodeLimits lookupTrustedProfile(Class<?> owner, String method) {
        if (owner == null || method == null || method.isBlank()) {
            return null;
        }
        try {
            java.lang.reflect.Method candidate = owner.getMethod(method);
            if (!java.lang.reflect.Modifier.isStatic(candidate.getModifiers())
                    || !AnimationDecodeLimits.class.isAssignableFrom(candidate.getReturnType())) {
                return null;
            }
            Object value = candidate.invoke(null);
            return value instanceof AnimationDecodeLimits limits ? limits : null;
        } catch (NoSuchMethodException | IllegalAccessException
                 | java.lang.reflect.InvocationTargetException missing) {
            return null;
        } catch (RuntimeException missing) {
            return null;
        }
    }

    private static void logProfileDecisionOnce(String key, Runnable announcement) {
        if (!REPORTED_PROFILE_LOGS.add(key)) {
            return;
        }
        try {
            announcement.run();
        } catch (RuntimeException ignored) {
            // Logging must never take the model-load path down.
        }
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
        return localProfile();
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
