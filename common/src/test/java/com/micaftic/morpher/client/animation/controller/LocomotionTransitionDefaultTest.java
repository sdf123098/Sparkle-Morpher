package com.micaftic.morpher.client.animation.controller;

import com.micaftic.morpher.client.model.ModelActionProfile;
import com.micaftic.morpher.client.model.ModelSourceFormat;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pins the default cross-fade length of the {@code player.main} / {@code player.parallel} locomotion
 * slots: authored sources cross-fade for 2 ticks (0.1 s), every other source keeps the historical hard
 * cut, and {@code -Dsm.anim.locomotionTransitionTicks} still overrides both directions.
 *
 * <p>The value is resolved once per assembled model, so it is a pure function of
 * {@code (sourceFormat, actionProfile, property)} — that is what this test exercises without having to
 * assemble a {@code PlayerModelBundle} (which needs a live client).</p>
 */
class LocomotionTransitionDefaultTest {

    private static final ModelSourceFormat[] AUTHORED_SOURCES = {
            ModelSourceFormat.YSM_NATIVE,
            ModelSourceFormat.BBMODEL,
            ModelSourceFormat.FIGURA_BBMODEL
    };

    private static final ModelActionProfile[] AUTHORED_PROFILES = {
            ModelActionProfile.YSM_AUTHORED,
            ModelActionProfile.HYBRID_AUTHORED_WITH_VANILLA_FALLBACK,
            ModelActionProfile.CUSTOM_PROVIDER
    };

    @Test
    void authoredSourcesDefaultToTwoTicks() {
        for (ModelSourceFormat format : AUTHORED_SOURCES) {
            for (ModelActionProfile profile : AUTHORED_PROFILES) {
                assertEquals(
                        PlayerAnimationController.AUTHORED_LOCOMOTION_TRANSITION_TICKS,
                        PlayerAnimationController.resolveLocomotionTransitionTicks(format, profile, null),
                        0.0f,
                        "authored source " + format + "/" + profile + " must cross-fade by default");
            }
        }
        assertEquals(2.0f, PlayerAnimationController.AUTHORED_LOCOMOTION_TRANSITION_TICKS, 0.0f,
                "0.1 s at 20 ticks/s");
    }

    @Test
    void vanillaHumanoidProfileAlwaysKeepsTheHardCut() {
        for (ModelSourceFormat format : AUTHORED_SOURCES) {
            assertEquals(0.0f,
                    PlayerAnimationController.resolveLocomotionTransitionTicks(
                            format, ModelActionProfile.VANILLA_HUMANOID, null),
                    0.0f,
                    "VANILLA_HUMANOID has no authored state pair to fade between (" + format + ")");
            assertEquals(0.0f,
                    PlayerAnimationController.resolveLocomotionTransitionTicks(
                            ModelSourceFormat.UNKNOWN, ModelActionProfile.VANILLA_HUMANOID, null),
                    0.0f);
        }
    }

    @Test
    void nonAuthoredSourcesKeepTheHardCut() {
        for (ModelSourceFormat format : new ModelSourceFormat[]{
                ModelSourceFormat.BUILTIN_SAMPLE, ModelSourceFormat.UNKNOWN}) {
            assertEquals(0.0f,
                    PlayerAnimationController.resolveLocomotionTransitionTicks(
                            format, ModelActionProfile.YSM_AUTHORED, null),
                    0.0f,
                    format + " must not cross-fade unless the property asks for it");
        }
        assertEquals(0.0f,
                PlayerAnimationController.resolveLocomotionTransitionTicks(null, null, null),
                0.0f,
                "no assembled model behaves like the pre-change default");
    }

    @Test
    void propertyOverridesInBothDirections() {
        // 0 forces the hard cut back on, even for authored sources.
        assertEquals(0.0f, PlayerAnimationController.resolveLocomotionTransitionTicks(
                ModelSourceFormat.YSM_NATIVE, ModelActionProfile.YSM_AUTHORED, "0"), 0.0f);
        assertEquals(0.0f, PlayerAnimationController.resolveLocomotionTransitionTicks(
                ModelSourceFormat.BBMODEL, ModelActionProfile.YSM_AUTHORED, " 0 "), 0.0f);
        // Any non-negative value wins, including for sources that default to 0.
        assertEquals(5.0f, PlayerAnimationController.resolveLocomotionTransitionTicks(
                ModelSourceFormat.UNKNOWN, ModelActionProfile.VANILLA_HUMANOID, "5"), 0.0f);
        assertEquals(1.5f, PlayerAnimationController.resolveLocomotionTransitionTicks(
                ModelSourceFormat.FIGURA_BBMODEL, ModelActionProfile.YSM_AUTHORED, "1.5"), 0.0f);
        // Junk / negative / non-finite values fall back to the per-source default instead of hard-cutting
        // an authored model by accident.
        assertEquals(2.0f, PlayerAnimationController.resolveLocomotionTransitionTicks(
                ModelSourceFormat.YSM_NATIVE, ModelActionProfile.YSM_AUTHORED, "not-a-number"), 0.0f);
        assertEquals(2.0f, PlayerAnimationController.resolveLocomotionTransitionTicks(
                ModelSourceFormat.YSM_NATIVE, ModelActionProfile.YSM_AUTHORED, "-3"), 0.0f);
        assertEquals(2.0f, PlayerAnimationController.resolveLocomotionTransitionTicks(
                ModelSourceFormat.YSM_NATIVE, ModelActionProfile.YSM_AUTHORED, "NaN"), 0.0f);
        assertEquals(2.0f, PlayerAnimationController.resolveLocomotionTransitionTicks(
                ModelSourceFormat.YSM_NATIVE, ModelActionProfile.YSM_AUTHORED, "  "), 0.0f);
        assertEquals(0.0f, PlayerAnimationController.resolveLocomotionTransitionTicks(
                ModelSourceFormat.UNKNOWN, ModelActionProfile.YSM_AUTHORED, "-3"), 0.0f);
    }
}
