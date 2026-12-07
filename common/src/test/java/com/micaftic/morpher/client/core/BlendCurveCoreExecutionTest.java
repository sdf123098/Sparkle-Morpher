package com.micaftic.morpher.client.core;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.ModelDocument.JsonArray;
import dev.spm.core.api.ModelDocument.JsonBoolean;
import dev.spm.core.api.ModelDocument.JsonNumber;
import dev.spm.core.api.ModelDocument.JsonObject;
import dev.spm.core.api.ModelDocument.JsonString;
import dev.spm.core.api.ModelDocument.JsonValue;
import dev.spm.core.api.Skeleton;
import dev.spm.core.scene.PoseAnimationController;
import dev.spm.core.scene.PoseAnimationLibrary;
import dev.spm.core.scene.PoseControllerDefinition;
import dev.spm.core.scene.ScriptBudget;
import dev.spm.core.scene.SceneInputs;
import dev.spm.core.api.BonePose;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A package's {@code blend_transitions} curve must survive the host projection and actually steer the
 * kernel transition, without a running client.
 *
 * <p>Real packages rely on this: 临战爱丽丝 (format 31) carries ten-point smoothstep ramps on its
 * guard/rocket states. Before the host emitted the curve those states degraded to a linear fade of the
 * last key's duration, so every authored ease was silently lost. This test walks the whole path —
 * {@link RawYsmModel.RawControllerState} → {@link HostAnimationAssets#controllerToCoreJson} →
 * {@link PoseControllerDefinition} → {@link PoseAnimationController} — and pins the sampled weights.</p>
 */
class BlendCurveCoreExecutionTest {
    private static final long STEP_NANOS = 16_666_667L;

    private static ScriptBudget budget() {
        return new ScriptBudget(1_000_000, 128, new CancellationToken());
    }

    private static JsonObject obj(Object... pairs) {
        Map<String, JsonValue> map = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            map.put((String) pairs[index], json(pairs[index + 1]));
        }
        return new JsonObject(map);
    }

    private static JsonValue json(Object value) {
        if (value instanceof JsonValue json) return json;
        if (value instanceof String text) return new JsonString(text);
        if (value instanceof Boolean bool) return new JsonBoolean(bool);
        if (value instanceof Number number) return new JsonNumber(number.doubleValue());
        if (value instanceof List<?> list) return new JsonArray(list.stream().map(BlendCurveCoreExecutionTest::json).toList());
        throw new IllegalArgumentException("Unsupported fixture value: " + value);
    }

    /** Two clips whose bone translations are distinguishable in the blended pose. */
    private static PoseAnimationLibrary library() {
        JsonObject source = obj("animations", obj(
                "a", obj("animation_length", 1, "loop", true,
                        "bones", obj("root", obj("position", List.of(16, 0, 0)))),
                "b", obj("animation_length", 1, "loop", true,
                        "bones", obj("root", obj("position", List.of(0, 16, 0))))));
        return PoseAnimationLibrary.decode(source, new Skeleton(List.of("root"), new int[]{-1}, new float[3]), budget());
    }

    private static RawYsmModel.RawControllerState state(String name, String clip) {
        var state = new RawYsmModel.RawControllerState();
        state.name = name;
        state.animations.add(Map.entry(clip, ""));
        return state;
    }

    /** default(a) --"1"--> guard(b), where b authors a 0.4 s ramp that peaks and returns. */
    private static RawYsmModel.RawAnimationController curvedController() {
        var controller = new RawYsmModel.RawAnimationController();
        controller.animationName = "controller.animation.test.curve";
        controller.initialState = "default";
        var start = state("default", "a");
        start.transitions.add(Map.entry("guard", "1"));
        var guard = state("guard", "b");
        guard.blendTransitions.put(0.0f, 1.0f);
        guard.blendTransitions.put(0.1f, 0.0f);
        guard.blendTransitions.put(0.4f, 1.0f);
        controller.states.add(start);
        controller.states.add(guard);
        return controller;
    }

    @Test
    void authoredCurveReachesTheKernelAndBlendsNonLinearly() {
        var controller = curvedController();
        JsonObject coreJson = HostAnimationAssets.controllerToCoreJson(controller, false, false);
        var controllerJson = (JsonObject) ((JsonObject) coreJson.values().get("animation_controllers"))
                .values().get("controller.animation.test.curve");
        var states = (JsonObject) controllerJson.values().get("states");
        var guardJson = ((JsonObject) states.values().get("guard")).values();
        assertTrue(guardJson.containsKey("blend_transitions"),
                "the authored curve must reach Core as blend_transitions");
        assertFalse(guardJson.containsKey("blend_transition"),
                "the curve must not be collapsed into a single linear duration");
        assertEquals(3, ((JsonObject) guardJson.get("blend_transitions")).values().size());

        var library = library();
        var definition = PoseControllerDefinition.decode(coreJson, "controller.animation.test.curve", library, budget());
        var animation = new PoseAnimationController(library, definition, BonePose.identity(1), 120);
        animation.evaluate(0, 0, new SceneInputs(Map.of()), budget());
        assertEquals(0.0, progressAt(animation, 1, STEP_NANOS), 1e-9, "the transition starts fully on the outgoing pose");
        assertEquals(0.5, progressAt(animation, 2, STEP_NANOS * 4), 1e-9, "0.05 s is halfway through the fast ease");
        assertEquals(1.0, progressAt(animation, 3, STEP_NANOS * 7), 1e-9, "0.1 s reaches the entering pose");
        // 0.2 s sits inside the authored return: a linear reader would keep climbing, the curve does not.
        assertEquals(2.0 / 3.0, progressAt(animation, 4, STEP_NANOS * 13), 1e-9);
        assertEquals(1.0, progressAt(animation, 5, STEP_NANOS * 25), 1e-9, "the transition ends at its last point");
    }

    private static double progressAt(PoseAnimationController animation, long frameId, long nanos) {
        animation.evaluate(frameId, nanos, new SceneInputs(Map.of()), budget());
        return animation.controllerSnapshot().blendProgress();
    }
}
