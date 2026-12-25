package com.micaftic.morpher.client.entity;

import com.micaftic.morpher.client.core.HostPlayState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards wheel-action stop semantics on high-FPS zero-step frames.
 *
 * <p>On frames above 60 Hz, {@code PlayerBaseAnimationPredicate} enables the model on the very
 * first zero-step render frame while {@code player.cap} has not stepped yet and is still
 * {@link HostPlayState.State#IDLE}. Stopping must wait until {@code player.cap} has actually been
 * observed leaving {@code IDLE} for the requested action and then returned to {@code IDLE}.</p>
 */
class WheelActionStopGuardTest {

    @Test
    void doesNotStopBeforeCapControllerHasBeenObservedRunning() {
        assertFalse(CustomPlayerEntity.shouldStopCompletedModelSwitch(
                true, true, false, false, HostPlayState.State.IDLE));
    }

    @Test
    void doesNotStopWhileDisabledOrStillPlaying() {
        assertFalse(CustomPlayerEntity.shouldStopCompletedModelSwitch(
                true, true, true, true, HostPlayState.State.IDLE));
        assertFalse(CustomPlayerEntity.shouldStopCompletedModelSwitch(
                true, true, false, true, HostPlayState.State.RUNNING));
        assertFalse(CustomPlayerEntity.shouldStopCompletedModelSwitch(
                true, true, false, true, HostPlayState.State.BEGINNING_TRANSITION));
        assertFalse(CustomPlayerEntity.shouldStopCompletedModelSwitch(
                true, true, false, true, HostPlayState.State.ENDING_TRANSITION));
    }

    @Test
    void stopsOnceObservedRunningActionReturnsToIdleForLocalPlayer() {
        assertTrue(CustomPlayerEntity.shouldStopCompletedModelSwitch(
                true, true, false, true, HostPlayState.State.IDLE));
        assertFalse(CustomPlayerEntity.shouldStopCompletedModelSwitch(
                false, true, false, true, HostPlayState.State.IDLE));
        assertFalse(CustomPlayerEntity.shouldStopCompletedModelSwitch(
                true, false, false, true, HostPlayState.State.IDLE));
    }

    @Test
    void bothLoadersMaintainStopGuardAndRouletteUsesClientMotionSources() throws IOException {
        for (String loader : new String[]{"fabric", "neoforge"}) {
            String src = readRepoFile(loader + "/src/main/java/com/micaftic/morpher/client/entity/CustomPlayerEntity.java");
            assertTrue(src.contains("private boolean capActionObservedRunning;"),
                    loader + " CustomPlayerEntity must track capActionObservedRunning");
            assertTrue(src.contains("public void setAnimationState(String name, HostPlayState.State state)"),
                    loader + " CustomPlayerEntity must latch running state in setAnimationState");
            assertTrue(src.contains("shouldStopCompletedModelSwitch("),
                    loader + " CustomPlayerEntity.afterSetupAnim must guard completion with shouldStopCompletedModelSwitch");
            assertTrue(src.split("this\\.capActionObservedRunning = false;", -1).length - 1 >= 5,
                    loader + " CustomPlayerEntity must clear capActionObservedRunning in ctor, reset, requestModelSwitch (both branches), and clearModelSwitch");
            String roulette = readRepoFile(loader + "/src/main/java/com/micaftic/morpher/core/gui/UnifiedRouletteScreen.java");
            assertTrue(roulette.contains("ClientMotionSources.play(animatableModel, key);"),
                    loader + " UnifiedRouletteScreen.playAnimation must dispatch through ClientMotionSources.play");
        }
    }

    private static String readRepoFile(String relativePath) throws IOException {
        for (Path base = Path.of("").toAbsolutePath(); base != null; base = base.getParent()) {
            Path candidate = base.resolve(relativePath).normalize();
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate, StandardCharsets.UTF_8);
            }
        }
        throw new IOException("Could not find " + relativePath);
    }
}
