package com.micaftic.morpher.client.model.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Maps {@link CpmModernInputs} onto the scalar input dictionary consumed by
 * {@code dev.spm.core.runtime.ModernSession.sample(long, double, Map, CancellationToken)}.
 *
 * <p>The key set follows the latest Core source (spm-core {@code f9d0f9e},
 * {@code runtime/src/main/java/dev/spm/core/runtime/ModernSession.java:166-349,442-479}):
 * {@code mainPose}/{@code collectPoses} read the nineteen fixed keys below, the gesture trigger
 * requires the {@code gesture} key to be <em>present</em>, and
 * {@code layer.<n>}/{@code prevLayer.<n>}/{@code layerTimeMillis} drive the layer and
 * value-layer triggers. The older preview jar does not read the latter three yet, but forwarding
 * them is safe: extra map entries are ignored by that runtime.</p>
 *
 * <p>Reserved extension keys are forwarded verbatim but are not consumed by this Core version.
 * The projector is pure data: no Minecraft types, no rendering and no Core calls.</p>
 */
public final class CpmModernInputProjector {
    private CpmModernInputProjector() {
    }

    /** Returns a fresh unmodifiable scalar snapshot for one ModernSession sample. */
    public static Map<String, Double> project(CpmModernInputs inputs) {
        Objects.requireNonNull(inputs, "inputs");
        Map<String, Double> out = new LinkedHashMap<>();
        putFlag(out, "sleeping", inputs.sleeping());
        putFlag(out, "dying", inputs.dying());
        putFlag(out, "elytraFlying", inputs.elytraFlying());
        putFlag(out, "tridentSpin", inputs.tridentSpin());
        out.put("falling", inputs.falling());
        putFlag(out, "riding", inputs.riding());
        putFlag(out, "creativeFlying", inputs.creativeFlying());
        putFlag(out, "swimming", inputs.swimming());
        putFlag(out, "sneaking", inputs.sneaking());
        putFlag(out, "sprinting", inputs.sprinting());
        out.put("hurtTime", inputs.hurtTime());
        putFlag(out, "isBurning", inputs.isBurning());
        putFlag(out, "isFreezing", inputs.isFreezing());
        putFlag(out, "inGui", inputs.inGui());
        putFlag(out, "firstPersonMod", inputs.firstPersonMod());
        putFlag(out, "voiceMuted", inputs.voiceMuted());
        putFlag(out, "invisible", inputs.invisible());
        out.put("moveAmountX", inputs.moveAmountX());
        out.put("moveAmountZ", inputs.moveAmountZ());
        // Core checks containsKey("gesture") before Math.round: absence is not gesture zero.
        inputs.gesture().ifPresent(value -> out.put("gesture", value));
        inputs.layers().forEach((parameter, value) -> out.put("layer." + parameter, (double) value));
        inputs.previousLayers().forEach((parameter, value) ->
                out.put("prevLayer." + parameter, (double) value));
        out.put("layerTimeMillis", inputs.layerTimeMillis());
        out.putAll(inputs.extensions());
        return Map.copyOf(out);
    }

    private static void putFlag(Map<String, Double> out, String key, boolean value) {
        out.put(key, value ? 1.0 : 0.0);
    }
}
