package com.micaftic.morpher.client.model.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

final class CpmModernInputsProjectionTest {
    private static final Set<String> FIXED_KEYS = Set.of(
            "sleeping", "dying", "elytraFlying", "tridentSpin", "falling", "riding",
            "creativeFlying", "swimming", "sneaking", "sprinting", "hurtTime", "isBurning",
            "isFreezing", "inGui", "firstPersonMod", "voiceMuted", "invisible", "moveAmountX",
            "moveAmountZ", "layerTimeMillis");

    @Test void defaultsContainEveryCoreFixedKeyAtNeutralValues() {
        var map = CpmModernInputs.defaults().toInputMap();
        assertEquals(FIXED_KEYS, map.keySet());
        for (String key : FIXED_KEYS) {
            if (key.equals("layerTimeMillis")) {
                assertEquals(Double.POSITIVE_INFINITY, map.get(key), key);
            } else {
                assertEquals(0.0, map.get(key), key);
            }
        }
        // Core checks containsKey("gesture"), so neutral inputs must omit it instead of sending 0.
        assertFalse(map.containsKey("gesture"));
        assertTrue(map.keySet().stream().noneMatch(k -> k.startsWith("layer.")
                || k.startsWith("prevLayer.")
                || (k.startsWith("layerTime") && !k.equals("layerTimeMillis"))));
    }

    @Test void builderProjectsAllFlagsScalarsGestureLayersAndReservedKeys() {
        var inputs = CpmModernInputs.builder()
                .sleeping(true).dying(true).elytraFlying(true).tridentSpin(true).falling(4.5)
                .riding(true).creativeFlying(true).swimming(true).sneaking(true).sprinting(true)
                .hurtTime(7.0).burning(true).freezing(true).inGui(true).firstPersonMod(true)
                .voiceMuted(true).invisible(true).moveAmountX(-0.75).moveAmountZ(1.25)
                .gesture(2.0)
                .layer(0, 200).layer(17, 1).layer(255, 255)
                .previousLayer(0, 64).previousLayer(17, 0)
                .layerTimeMillis(25.0)
                .extension(CpmModernInputs.Reserved.ON_LADDER, 1.0)
                .extension(CpmModernInputs.Reserved.HEALTH, 19.5)
                .build();
        var map = inputs.toInputMap();
        for (String key : java.util.List.of("sleeping", "dying", "elytraFlying", "tridentSpin",
                "riding", "creativeFlying", "swimming", "sneaking", "sprinting", "isBurning",
                "isFreezing", "inGui", "firstPersonMod", "voiceMuted", "invisible")) {
            assertEquals(1.0, map.get(key), key);
        }
        assertEquals(4.5, map.get("falling"));
        assertEquals(7.0, map.get("hurtTime"));
        assertEquals(-0.75, map.get("moveAmountX"));
        assertEquals(1.25, map.get("moveAmountZ"));
        assertEquals(2.0, map.get("gesture"));
        assertEquals(200.0, map.get("layer.0"));
        assertEquals(1.0, map.get("layer.17"));
        assertEquals(255.0, map.get("layer.255"));
        assertEquals(64.0, map.get("prevLayer.0"));
        assertEquals(0.0, map.get("prevLayer.17"));
        assertEquals(25.0, map.get("layerTimeMillis"));
        assertEquals(1.0, map.get("onLadder"));
        assertEquals(19.5, map.get("health"));
        assertEquals(FIXED_KEYS.size() + 1 + 3 + 2 + 2, map.size());
        // Core rounds gesture in canPlay; the projector passes the numeric value unrounded.
        var fractional = CpmModernInputs.builder().gesture(1.6).build().toInputMap();
        assertEquals(1.6, fractional.get("gesture"));
        // An explicitly present zero gesture differs from an absent gesture key.
        var zero = CpmModernInputs.builder().gesture(0.0).clearGesture().build().toInputMap();
        assertFalse(zero.containsKey("gesture"));
    }

    @Test void snapshotsAreDefensivelyCopiedAndMapsAreUnmodifiable() {
        var builder = CpmModernInputs.builder().layer(1, 50).gesture(3.0)
                .extension(CpmModernInputs.Reserved.AIR, 180.0);
        var snapshot = builder.build();
        builder.layer(1, 9).layer(2, 8).previousLayer(1, 4)
                .clearGesture().extension(CpmModernInputs.Reserved.AIR, 0.0);
        var map = snapshot.toInputMap();
        assertEquals(50.0, map.get("layer.1"));
        assertFalse(map.containsKey("layer.2"));
        assertFalse(map.containsKey("prevLayer.1"));
        assertEquals(3.0, map.get("gesture"));
        assertEquals(180.0, map.get("air"));
        assertThrows(UnsupportedOperationException.class, () -> map.put("sleeping", 1.0));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.layers().put(3, 4));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.previousLayers().clear());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.extensions().clear());
        var copy = snapshot.toBuilder().layer(1, 77).clearExtensions().build();
        assertEquals(50.0, snapshot.toInputMap().get("layer.1"));
        assertEquals(77.0, copy.toInputMap().get("layer.1"));
        assertFalse(copy.toInputMap().containsKey("air"));
    }

    @Test void validationRejectsBadLayerBytesExtensionsAndNonFiniteScalars() {
        assertThrows(IllegalArgumentException.class, () -> CpmModernInputs.builder().layer(-1, 0).build());
        assertThrows(IllegalArgumentException.class, () -> CpmModernInputs.builder().layer(0, 256).build());
        assertThrows(IllegalArgumentException.class, () -> CpmModernInputs.builder().previousLayer(256, 1).build());
        assertThrows(IllegalArgumentException.class, () -> CpmModernInputs.builder().falling(Double.NaN).build());
        assertThrows(IllegalArgumentException.class, () -> CpmModernInputs.builder().gesture(Double.POSITIVE_INFINITY).build());
        assertThrows(IllegalArgumentException.class, () -> CpmModernInputs.builder().layerTimeMillis(-0.1).build());
        assertThrows(IllegalArgumentException.class, () -> CpmModernInputs.builder().layerTimeMillis(Double.NaN).build());
        assertThrows(IllegalArgumentException.class, () -> CpmModernInputs.builder().hurtTime(Double.NaN).build());
        assertThrows(IllegalArgumentException.class,
                () -> CpmModernInputs.builder().extension(CpmModernInputs.Reserved.HEALTH, Double.NaN).build());
        assertEquals(0.0, CpmModernInputs.builder().layer(0, 0).previousLayer(0, 0).build()
                .toInputMap().get("layer.0")); // zero bytes are valid.

        var validLayers = new TreeMap<Integer, Integer>();
        validLayers.put(0, 1);
        var raw = new CpmModernInputs(false, false, false, false, 0, false, false, false,
                false, false, 0, false, false, false, false, false, false, 0, 0,
                OptionalDouble.empty(), validLayers, Map.of(), 0, Map.of("health", 20.0));
        assertEquals(20.0, raw.toInputMap().get("health"));

        // Reserved extension names cannot shadow a core key or accept arbitrary unmodelled keys.
        assertThrows(IllegalArgumentException.class, () -> new CpmModernInputs(false, false, false,
                false, 0, false, false, false, false, false, 0, false, false, false, false,
                false, false, 0, 0, OptionalDouble.empty(), Map.of(), Map.of(), 0,
                Map.of("sleeping", 1.0)));
        assertThrows(IllegalArgumentException.class, () -> new CpmModernInputs(false, false, false,
                false, 0, false, false, false, false, false, 0, false, false, false, false,
                false, false, 0, 0, OptionalDouble.empty(), Map.of(), Map.of(), 0,
                Map.of("onLadder", Double.NaN)));
        var mutable = new HashMap<String, Double>();
        mutable.put("health", 10.0);
        var copied = new CpmModernInputs(false, false, false, false, 0, false, false, false,
                false, false, 0, false, false, false, false, false, false, 0, 0,
                OptionalDouble.empty(), validLayers, Map.of(), 0, mutable);
        validLayers.put(0, 99);
        mutable.put("health", 1.0);
        assertEquals(1.0, copied.toInputMap().get("layer.0"));
        assertEquals(10.0, copied.toInputMap().get("health"));
    }
}
