package com.micaftic.morpher.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第一人称头部遮挡的<b>渲染域作用域</b>契约。
 *
 * <p>本地玩家的 {@code ModelScenePose} 是<b>一份共享状态</b>：世界渲染、经典 HUD 纸娃娃、GUI 预览
 * 在同一帧里先后消费它。第一人称下「把相机包在头里面」的遮挡需求只属于<b>世界内身体</b>那条路径；
 * 一旦按相机直接 {@code setHidden(true)} 写进共享姿态，随后求值的 HUD 小人就会丢掉脑袋
 * （macOS + 实验性 GPU 渲染器上报告的「第一人称下 HUD 的头消失」）。</p>
 *
 * <p>本测试锁两件事：</p>
 * <ol>
 *   <li>头部遮挡只能由 {@code CameraUtil.shouldOccludeHeadForCamera} 决定，它必须同时要求
 *       「第一人称相机」<b>和</b>「世界内身体渲染域」；</li>
 *   <li>HUD / GUI 预览 pass 里，{@code FULL_EVAL} 决策必须真的触发求值，否则小人会原样显示世界帧
 *       那份带头部隐藏位的姿态。</li>
 * </ol>
 */
class HudHeadOcclusionScopeContractTest {

    @Test
    void headOcclusionRequiresTheInWorldBodyScope() throws IOException {
        String camera = RepoSourceLookup.readSource("com/micaftic/morpher/util/CameraUtil.java");
        assertTrue(camera.contains("public static boolean isWorldBodyPassScope()"),
                "CameraUtil must expose a world-body pass scope predicate");
        assertTrue(camera.contains("RenderContext.PhysicsDomain.WORLD")
                        && camera.contains("RenderContext.PhysicsDomain.FIRST_PERSON"),
                "the world-body scope must be derived from the physics domain (WORLD / FIRST_PERSON)");
        assertTrue(camera.contains("public static boolean shouldOccludeHeadForCamera("),
                "CameraUtil must expose the single head-occlusion entry point");
        assertTrue(camera.contains("isWorldBodyPassScope() && isFirstPerson(animatable)"),
                "head occlusion must require BOTH an in-world body pass and a first-person camera");
    }

    @Test
    void localPlayerHeadOcclusionNeverWritesFromHudOrPreviewPasses() throws IOException {
        String player = RepoSourceLookup.readSource("com/micaftic/morpher/capability/PlayerCapability.java");
        assertTrue(player.contains("CameraUtil.shouldOccludeHeadForCamera(this)"),
                "the local player model must derive head hiding from the scoped predicate");
        assertFalse(player.contains("boolean shouldHideHead = CameraUtil.isFirstPerson(this);"),
                "the camera alone must never hide the head of the shared model pose (it leaks into the HUD doll)");
    }

    @Test
    void hudPassesHonourFullEvalDecisions() throws IOException {
        String gate = RepoSourceLookup.readSource(
                "com/micaftic/morpher/client/renderer/hud/HudAnimationGate.java");
        assertTrue(gate.contains("return scheduled || (decision == Decision.FULL_EVAL && isHudRenderPass());"),
                "a FULL_EVAL decision must be honoured in every HUD-side pass");
        assertTrue(gate.contains("RenderContext.isOldHud() || RenderContext.isGuiPreview()"),
                "HUD render passes include the classic HUD and the GUI-preview pass");
        assertFalse(gate.contains("(RenderContext.isOldHud() && decision == Decision.FULL_EVAL)"),
                "gating evaluation on OLD_HUD alone leaves the doll on a stale world pose in other HUD passes");
    }
}
