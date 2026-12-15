package com.micaftic.morpher.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第一人称布娃娃头部频闪契约：
 * <ul>
 *   <li>第一人称世界帧明确标记出来，HUD 决策据它每帧全量求值，不再 FULL→HOLD→FULL 锯齿；</li>
 *   <li>HOLD 帧先恢复采样姿态、再写头部追踪，快照里的隐藏位不被当前相机状态覆盖。</li>
 * </ul>
 */
class FirstPersonHudHeadVisibilityContractTest {

    @Test
    void firstPersonWorldFrameForcesFullHudEvaluation() throws IOException {
        String cache = RepoSourceLookup.readSource("com/micaftic/morpher/client/renderer/hud/HudPoseCache.java");
        assertTrue(cache.contains("if (CameraUtil.isFirstPerson(animatable)) {"),
                "HudPoseCache must branch on the first-person camera");
        assertTrue(cache.contains("firstPersonFrame = true;"),
                "the first-person branch must mark the frame for the HUD gate");
        assertTrue(cache.contains("public static boolean isFirstPersonFrame()"),
                "the marker needs a reader for HudAnimationGate");

        String gate = RepoSourceLookup.readSource("com/micaftic/morpher/client/renderer/hud/HudAnimationGate.java");
        int firstPerson = gate.indexOf("HudPoseCache.isFirstPersonFrame()");
        int reuse = gate.indexOf("HudPoseCache.canReuse(animatable, partialTick)");
        assertTrue(firstPerson > 0, "the gate must consult the first-person marker");
        assertTrue(firstPerson < reuse,
                "the first-person check must run before world-pose reuse is considered");
        assertTrue(gate.contains("return Decision.FULL_EVAL;"),
                "first-person HUD frames must evaluate fully instead of holding a sample");
    }

    @Test
    void heldHudFramesRestoreTheSampleBeforeHeadTrackingRewritesIt() throws IOException {
        String animatable = RepoSourceLookup.readSource("com/micaftic/morpher/client/core/HostAnimatable.java");
        int reset = animatable.indexOf("resetHeadTracking(this.wasEvaluatedLastFrame);");
        int restore = animatable.indexOf("HudAnimationGate.restoreSample(this)");
        assertTrue(reset > 0 && restore > 0, "both the reset and the sample restore must stay in the HOLD path");
        assertTrue(reset < restore,
                "resetting head tracking after the sample restore overwrites the sampled hidden flags and flickers the head");
        assertFalse(animatable.contains("HudAnimationGate.restoreSample(this);\n                resetHeadTracking(this.wasEvaluatedLastFrame);"),
                "the sample must not be restored before head tracking is reset");
    }
}
