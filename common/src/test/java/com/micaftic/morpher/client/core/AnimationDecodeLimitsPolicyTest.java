package com.micaftic.morpher.client.core;

import dev.spm.core.scene.AnimationDecodeLimits;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 解码上限来源策略：本机模型用 {@code localYsm()}，网络/P2P 用 {@code peer()}，并带一个可关的开关。
 *
 * <p>两条分支都要覆盖：开关打开时两类来源上限不同（证明 peer 真的生效），开关关闭时一律本机上限
 * （证明回退路径可用）。上限对象是 record，直接按值比较即可证明选中的是哪一套。</p>
 */
class AnimationDecodeLimitsPolicyTest {

    @AfterEach
    void restoreDefault() {
        AnimationDecodeLimitsPolicy.setPeerLimitsEnforced(true);
    }

    @Test
    void peerOriginUsesPeerLimitsWhileLocalStaysLocalYsm() {
        AnimationDecodeLimitsPolicy.setPeerLimitsEnforced(true);

        assertEquals(AnimationDecodeLimits.localYsm(),
                AnimationDecodeLimitsPolicy.limitsFor(AnimationDecodeLimitsPolicy.Origin.LOCAL),
                "本机来源必须仍是 localYsm()");
        assertEquals(AnimationDecodeLimits.peer(),
                AnimationDecodeLimitsPolicy.limitsFor(AnimationDecodeLimitsPolicy.Origin.PEER),
                "网络来源在开关打开时必须用 peer()");
        assertNotEquals(AnimationDecodeLimits.localYsm(), AnimationDecodeLimits.peer(),
                "两套上限本来就不同，这条保证上面的等式不是空转");
    }

    @Test
    void switchOffFallsBackToLocalLimitsForEveryOrigin() {
        AnimationDecodeLimitsPolicy.setPeerLimitsEnforced(false);
        assertEquals(AnimationDecodeLimits.localYsm(),
                AnimationDecodeLimitsPolicy.limitsFor(AnimationDecodeLimitsPolicy.Origin.PEER),
                "开关关闭时网络来源退回 localYsm()");
        assertEquals(AnimationDecodeLimits.localYsm(),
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
        assertEquals(AnimationDecodeLimits.localYsm(), AnimationDecodeLimitsPolicy.limitsForModelId("xyz"));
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
            assertEquals(AnimationDecodeLimits.localYsm(),
                    AnimationDecodeLimitsPolicy.limitsForModelId(localId), "limits " + localId);
        }
    }
}
