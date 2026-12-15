package com.micaftic.morpher.client.core;

import dev.spm.core.scene.AnimationDecodeLimits;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 解码上限来源策略：本机模型用 {@code localTrusted()}（钉 spm-core 1.3.9），网络/P2P 用 {@code peer()}，
 * 并带一个可关的开关。
 *
 * <p>两条分支都要覆盖：开关打开时两类来源上限不同（证明 peer 真的生效），开关关闭时一律本机档
 * （证明回退路径可用）。上限对象是 record，直接按值比较即可证明选中的是哪一套。</p>
 *
 * <p>本机档的期望值不写死数字，而是从核心反射取「核心能提供的最好那一档」再比：策略本身是反射探测，
 * 测试也用反射，两边才不会因为钉版从 1.3.8 换成 1.3.9 而互相漂移。额外一条
 * {@link #coreTrustedTierMustExist()} 把「当前钉的 1.3.9 必须有 localTrusted()」变成硬断言 ——
 * 万一有人把 pin 退回 1.3.8，这里会直接红，而不是悄悄退回 localYsm()。</p>
 */
class AnimationDecodeLimitsPolicyTest {

    @AfterEach
    void restoreDefault() {
        AnimationDecodeLimitsPolicy.setPeerLimitsEnforced(true);
    }

    /** 核心当前能提供的最好本机档：有 {@code localTrusted()} 就用它，没有就 {@code localYsm()}。 */
    private static AnimationDecodeLimits expectedLocalTier() {
        try {
            Method trusted = AnimationDecodeLimits.class.getMethod("localTrusted");
            return (AnimationDecodeLimits) trusted.invoke(null);
        } catch (ReflectiveOperationException | RuntimeException missing) {
            return AnimationDecodeLimits.localYsm();
        }
    }

    /**
     * 钉版守卫：四仓钉的是 spm-core 1.3.9，{@code AnimationDecodeLimits.localTrusted()} 必须存在。
     *
     * <p>1.3.8 没有这个档位，本机模型只能拿到 {@code localYsm()} 的 131 072 字符，
     * Aly-Deepseek 那 5 个 340–362 KB 的物理片段会被核心拒掉（头发/裙摆死板）。这条断言把
     * 「1.3.9 真的钉上去了」变成可验证的事实，而不是靠文档记忆。</p>
     */
    @Test
    void coreTrustedTierMustExist() {
        boolean present;
        try {
            AnimationDecodeLimits.class.getMethod("localTrusted");
            present = true;
        } catch (NoSuchMethodException | RuntimeException missing) {
            present = false;
        }
        assertTrue(present, "钉的是 spm-core 1.3.9，AnimationDecodeLimits.localTrusted() 必须存在");

        AnimationDecodeLimits trusted = AnimationDecodeLimits.localTrusted();
        assertEquals(AnimationDecodeLimitsPolicy.LOCAL_SINGLE_EXPRESSION_CHARS,
                trusted.maximumExpressionCharacters(),
                "本机档的单表达式上限必须与宿主记录的 2 MiB 对齐");
        assertEquals(AnimationDecodeLimitsPolicy.LOCAL_TOTAL_EXPRESSION_CHARS,
                trusted.maximumTotalExpressionCharacters(),
                "本机档的累计上限必须与宿主记录的 128 MiB 对齐");
        assertTrue(trusted.maximumExpressionCharacters()
                        > AnimationDecodeLimits.localYsm().maximumExpressionCharacters(),
                "可信本机档必须宽于 localYsm()，否则那个档位没有意义");
    }

    /**
     * 本机档 = 核心能提供的最好档（当前 1.3.9 = {@code localTrusted()}），且探测函数与缓存入口一致；
     * 方法缺失或参数为空仍要安全退回 {@code localYsm()}，不能把模型装配打崩。
     */
    @Test
    void localProfileUsesTheCoreTrustedTier() {
        AnimationDecodeLimits expected = expectedLocalTier();
        assertEquals(expected, AnimationDecodeLimitsPolicy.localProfile(),
                "本机档必须等于核心能提供的最好档（1.3.9 = localTrusted()）");
        // 探针本身也要能独立复现这个结论（不走缓存）。
        assertEquals(expected,
                AnimationDecodeLimitsPolicy.resolveLocalProfile(AnimationDecodeLimits.class, "localTrusted"),
                "反射找到 localTrusted() 时必须原样采用它");
        // 方法不存在 / 参数为空都要安全返回 fallback，不能把模型装配打崩。
        assertEquals(AnimationDecodeLimits.localYsm(),
                AnimationDecodeLimitsPolicy.resolveLocalProfile(AnimationDecodeLimits.class, "localTrusted2"));
        assertEquals(AnimationDecodeLimits.localYsm(),
                AnimationDecodeLimitsPolicy.resolveLocalProfile(null, null));
        // 记录的期望值仍是 2 MiB / 128 MiB（与 1.3.9 localTrusted() 对齐）。
        assertEquals(2 * 1024 * 1024, AnimationDecodeLimitsPolicy.LOCAL_SINGLE_EXPRESSION_CHARS);
        assertEquals(128 * 1024 * 1024, AnimationDecodeLimitsPolicy.LOCAL_TOTAL_EXPRESSION_CHARS);
    }

    /**
     * 「存在 localTrusted()」这一支用桩类验证：桩返回一个合法 profile，只验证「命中即原样采用、
     * 不再走阈值探测」。
     */
    @Test
    void localProfileUsesTheTrustedProfileWhenTheCoreProvidesIt() {
        assertEquals(AnimationDecodeLimits.peer(),
                AnimationDecodeLimitsPolicy.resolveLocalProfile(TrustedProfileStub.class, "localTrusted"),
                "找到 localTrusted() 时必须原样采用它");
        // 签名不符（非静态、返回值不对、方法缺失）都要回落。
        assertEquals(AnimationDecodeLimits.localYsm(),
                AnimationDecodeLimitsPolicy.resolveLocalProfile(TrustedProfileStub.class, "instanceMethod"));
        assertEquals(AnimationDecodeLimits.localYsm(),
                AnimationDecodeLimitsPolicy.resolveLocalProfile(TrustedProfileStub.class, "wrongReturnType"));
    }

    /** 模拟 spm-core 的 {@code AnimationDecodeLimits.localTrusted()}。 */
    public static final class TrustedProfileStub {
        public static AnimationDecodeLimits localTrusted() {
            return AnimationDecodeLimits.peer();
        }

        public AnimationDecodeLimits instanceMethod() {
            return AnimationDecodeLimits.peer();
        }

        public static String wrongReturnType() {
            return "not a profile";
        }
    }

    @Test
    void peerOriginUsesPeerLimitsWhileLocalStaysOnTheLocalTier() {
        AnimationDecodeLimitsPolicy.setPeerLimitsEnforced(true);

        assertEquals(expectedLocalTier(),
                AnimationDecodeLimitsPolicy.limitsFor(AnimationDecodeLimitsPolicy.Origin.LOCAL),
                "本机来源必须用本机档（1.3.9 = localTrusted()）");
        assertEquals(AnimationDecodeLimits.peer(),
                AnimationDecodeLimitsPolicy.limitsFor(AnimationDecodeLimitsPolicy.Origin.PEER),
                "网络来源在开关打开时必须用 peer()");
        assertNotEquals(AnimationDecodeLimits.peer(), expectedLocalTier(),
                "两套上限本来就不同，这条保证上面的等式不是空转");
    }

    @Test
    void switchOffFallsBackToLocalTierForEveryOrigin() {
        AnimationDecodeLimitsPolicy.setPeerLimitsEnforced(false);
        assertEquals(expectedLocalTier(),
                AnimationDecodeLimitsPolicy.limitsFor(AnimationDecodeLimitsPolicy.Origin.PEER),
                "开关关闭时网络来源退回本机档");
        assertEquals(expectedLocalTier(),
                AnimationDecodeLimitsPolicy.limitsFor(AnimationDecodeLimitsPolicy.Origin.LOCAL));
    }

    @Test
    void modelIdPrefixDecidesTheOrigin() {
        assertTrue(AnimationDecodeLimitsPolicy.classify("peer:abc") == AnimationDecodeLimitsPolicy.Origin.PEER,
                "peer: 前缀 = 网络来源（与 PeerMotionSync 的约定一致）");
        assertEquals(AnimationDecodeLimitsPolicy.Origin.LOCAL,
                AnimationDecodeLimitsPolicy.classify("furina.ysm"));
        assertEquals(AnimationDecodeLimitsPolicy.Origin.LOCAL, AnimationDecodeLimitsPolicy.classify(null));

        AnimationDecodeLimitsPolicy.setPeerLimitsEnforced(true);
        assertEquals(AnimationDecodeLimits.peer(), AnimationDecodeLimitsPolicy.limitsForModelId("peer:xyz"));
        assertEquals(expectedLocalTier(), AnimationDecodeLimitsPolicy.limitsForModelId("xyz"));
    }

    /**
     * 「同一个模型从哪条入口进来，来源判定必须一致」：
     * 动画上限、脚本/函数 peer 档、贴图 peer 通道（{@code OuterFileTexture} 现在也调这个方法）
     * 三条入口都只读 {@link AnimationDecodeLimitsPolicy#classify(String)}，因此一次断言覆盖三条。
     */
    @Test
    void everyEntryPointAgreesOnTheOriginOfOneModel() {
        AnimationDecodeLimitsPolicy.setPeerLimitsEnforced(true);
        for (String peerId : new String[]{"peer:alice", "peer:furina.ysm", "peer:"}) {
            assertEquals(AnimationDecodeLimitsPolicy.Origin.PEER,
                    AnimationDecodeLimitsPolicy.classify(peerId), "classify " + peerId);
            assertTrue(AnimationDecodeLimitsPolicy.peerScope(peerId), "peerScope " + peerId);
            assertEquals(AnimationDecodeLimits.peer(),
                    AnimationDecodeLimitsPolicy.limitsForModelId(peerId), "limits " + peerId);
        }
        for (String localId : new String[]{"furina", "peer", "local/furina.ysm", null}) {
            assertEquals(AnimationDecodeLimitsPolicy.Origin.LOCAL,
                    AnimationDecodeLimitsPolicy.classify(localId), "classify " + localId);
            assertFalse(AnimationDecodeLimitsPolicy.peerScope(localId), "peerScope " + localId);
            assertEquals(expectedLocalTier(),
                    AnimationDecodeLimitsPolicy.limitsForModelId(localId), "limits " + localId);
        }
    }
}
