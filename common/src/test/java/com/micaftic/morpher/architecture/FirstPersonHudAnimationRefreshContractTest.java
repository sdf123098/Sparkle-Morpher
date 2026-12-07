package com.micaftic.morpher.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第一人称 HUD 刷新契约：
 * <ul>
 *   <li>第一人称由相机判定，而不是由「世界是否发布过第一人称姿态」判定 —— 原版第一人称根本不渲染
 *       身体，标记永远不置位，HUD 会一直停在采样/复用分支上；</li>
 *   <li>HUD 采样姿态不得跨刻持有，否则走路/使用/潜行等状态变化会晚一整刻才反映到小人上；</li>
 *   <li>第一人称动画抑制只属于世界/手臂 pass，HUD 与预览 pass 里必须正常求值，否则小人定格；</li>
 *   <li>{@code setFirstPersonMode} 的保存/恢复必须用真实 pass，不能用含 compat 状态的
 *       {@code isFirstPerson()}，否则（PBR / FirstPerson 模组）整个后续帧都留在 FIRST_PERSON。</li>
 * </ul>
 */
class FirstPersonHudAnimationRefreshContractTest {

    @Test
    void gateTreatsTheFirstPersonCameraAsFirstPerson() throws IOException {
        String gate = RepoSourceLookup.readSource("com/micaftic/morpher/client/renderer/hud/HudAnimationGate.java");
        int camera = gate.indexOf("boolean firstPersonCamera = isFirstPersonCamera();");
        assertTrue(camera > 0, "the gate must derive first person from the camera");
        int firstPersonBranch = gate.indexOf("if (firstPersonCamera || HudPoseCache.isFirstPersonFrame())");
        int reuse = gate.indexOf("HudPoseCache.canReuse(animatable, partialTick)");
        assertTrue(firstPersonBranch > 0, "first-person frames must skip world-pose reuse and sampling");
        assertTrue(firstPersonBranch < reuse, "the first-person check must run before reuse is considered");
        assertTrue(gate.contains("Minecraft.getInstance().options.getCameraType().isFirstPerson()"),
                "first person must be read from the camera type");
    }

    @Test
    void sampledPoseNeverOutlivesItsTick() throws IOException {
        String gate = RepoSourceLookup.readSource("com/micaftic/morpher/client/renderer/hud/HudAnimationGate.java");
        assertTrue(gate.contains("sampledTickCount = animatable.getEntity().tickCount;"),
                "capturing a HUD sample must record the tick it belongs to");
        assertTrue(gate.contains("sampledTickCount != owner.tickCount"),
                "a sample captured in an older tick must force a full evaluation");
    }

    @Test
    void hudAndPreviewPassesNeverSkipAnimation() throws IOException {
        String entity = RepoSourceLookup.readSource("com/micaftic/morpher/client/entity/SpmEntity.java");
        assertTrue(entity.contains("event.isFirstPerson() && !RenderContext.isOldHud() && !RenderContext.isAnyPreview()"),
                "SpmEntity first-person suppression must exclude the HUD and preview passes");

        String player = RepoSourceLookup.readSource("com/micaftic/morpher/client/entity/CustomPlayerEntity.java");
        assertTrue(player.contains("event.isFirstPerson() && !RenderContext.isOldHud() && !RenderContext.isAnyPreview()"),
                "CustomPlayerEntity first-person suppression must exclude the HUD and preview passes");
    }

    @Test
    void firstPersonPassIsSavedAsAPass() throws IOException {
        String renderer = RepoSourceLookup.readSource("com/micaftic/morpher/client/renderer/ModelPreviewRenderer.java");
        assertTrue(renderer.contains("public static boolean isFirstPersonPass()"),
                "the render context must expose a pass-only first-person query");

        String hand = RepoSourceLookup.readSource("com/micaftic/morpher/client/renderer/HandItemRenderer.java");
        assertTrue(hand.contains("ModelPreviewRenderer.isFirstPersonPass()"),
                "the hand pass must save the real pass before entering FIRST_PERSON");
        assertFalse(hand.contains("boolean previousFirstPersonMode = ModelPreviewRenderer.isFirstPerson();"),
                "saving the compat-inclusive query leaks FIRST_PERSON into the rest of the frame");

        String background = RepoSourceLookup.readSource("com/micaftic/morpher/client/event/RenderFirstPlayerBackground.java");
        assertTrue(background.contains("ModelPreviewRenderer.isFirstPersonPass()"),
                "the first-person background pass must save the real pass too");
        assertFalse(background.contains("boolean previousFirstPersonMode = ModelPreviewRenderer.isFirstPerson();"),
                "saving the compat-inclusive query leaks FIRST_PERSON into the rest of the frame");
    }
}
