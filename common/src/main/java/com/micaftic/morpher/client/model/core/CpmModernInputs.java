package com.micaftic.morpher.client.model.core;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.TreeMap;

/**
 * Host-neutral immutable per-entity snapshot for a Modern (CPM) animation sample.
 *
 * <p>Field names and value ranges mirror Core's {@code ModernSession} input dictionary:
 * boolean-like flags are sent as {@code 0.0}/{@code 1.0}; {@code falling} is compared with
 * {@code > 4} by Core and otherwise passed through; {@code moveAmountX/Z} activate WALKING when
 * non-zero; {@code hurtTime} is forwarded as-is (non-zero selects the HURT pose);
 * {@code gesture} is optional because Core requires key presence, then {@code Math.round}.
 * Layer parameters are unsigned bytes 0..255. {@code layerTimeMillis} is elapsed time since the
 * last layer receive (Core interpolates only within the inclusive 50 ms window). Its default
 * {@link Double#POSITIVE_INFINITY} means "no recent receive", matching a missing Core key.</p>
 *
 * <p>{@link Reserved} keys are available for the host to populate future inputs; the current
 * Core {@code ModernSession} does not read them. They cannot replace or collide with core keys.</p>
 */
public record CpmModernInputs(
        boolean sleeping,
        boolean dying,
        boolean elytraFlying,
        boolean tridentSpin,
        double falling,
        boolean riding,
        boolean creativeFlying,
        boolean swimming,
        boolean sneaking,
        boolean sprinting,
        double hurtTime,
        boolean isBurning,
        boolean isFreezing,
        boolean inGui,
        boolean firstPersonMod,
        boolean voiceMuted,
        boolean invisible,
        double moveAmountX,
        double moveAmountZ,
        OptionalDouble gesture,
        Map<Integer, Integer> layers,
        Map<Integer, Integer> previousLayers,
        double layerTimeMillis,
        Map<String, Double> extensions) {

    private static final double FLAG_ON = 1.0;
    private static final double FLAG_OFF = 0.0;
    private static final Set<String> RESERVED_KEYS = Set.of(
            "onLadder", "jumping", "crawling", "retroSwimming", "speakLevel",
            "hasSkullOnHead", "wearingHelm", "wearingBody", "wearingLegs", "wearingBoots",
            "wearingElytra", "swingingHand", "attackTime", "inMenu", "health", "hunger", "air");

    /** Optional future host inputs; reserved names are forwarded, never consumed by current Core. */
    public enum Reserved {
        ON_LADDER("onLadder"),
        JUMPING("jumping"),
        CRAWLING("crawling"),
        RETRO_SWIMMING("retroSwimming"),
        SPEAK_LEVEL("speakLevel"),
        HAS_SKULL_ON_HEAD("hasSkullOnHead"),
        WEARING_HELM("wearingHelm"),
        WEARING_BODY("wearingBody"),
        WEARING_LEGS("wearingLegs"),
        WEARING_BOOTS("wearingBoots"),
        WEARING_ELYTRA("wearingElytra"),
        SWINGING_HAND("swingingHand"),
        ATTACK_TIME("attackTime"),
        IN_MENU("inMenu"),
        HEALTH("health"),
        HUNGER("hunger"),
        AIR("air");

        private final String key;

        Reserved(String key) {
            this.key = key;
        }

        /** Exact scalar key placed in the Core inputs map. */
        public String key() {
            return key;
        }
    }

    public CpmModernInputs {
        Objects.requireNonNull(gesture, "gesture");
        Objects.requireNonNull(layers, "layers");
        Objects.requireNonNull(previousLayers, "previousLayers");
        Objects.requireNonNull(extensions, "extensions");
        requireFinite(falling, "falling");
        requireFinite(hurtTime, "hurtTime");
        requireFinite(moveAmountX, "moveAmountX");
        requireFinite(moveAmountZ, "moveAmountZ");
        if (gesture.isPresent() && !Double.isFinite(gesture.getAsDouble())) {
            throw new IllegalArgumentException("gesture must be finite");
        }
        if (Double.isNaN(layerTimeMillis) || layerTimeMillis < 0.0
                || layerTimeMillis == Double.NEGATIVE_INFINITY) {
            throw new IllegalArgumentException("layerTimeMillis must be non-negative or +Infinity");
        }
        layers = checkedLayers(layers, "layers");
        previousLayers = checkedLayers(previousLayers, "previousLayers");
        for (Map.Entry<String, Double> entry : extensions.entrySet()) {
            checkExtension(entry.getKey(), entry.getValue());
        }
        extensions = immutableSorted(extensions);
    }

    /** Defensive unmodifiable projection understood by {@code ModernSession.sample}. */
    public Map<String, Double> toInputMap() {
        return CpmModernInputProjector.project(this);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** All flags off, all numeric channels zero, no gesture/layers/extensions. */
    public static CpmModernInputs defaults() {
        return builder().build();
    }

    /** Copy of this snapshot for targeted overrides without mutating this value. */
    public Builder toBuilder() {
        Builder builder = new Builder();
        builder.sleeping = sleeping;
        builder.dying = dying;
        builder.elytraFlying = elytraFlying;
        builder.tridentSpin = tridentSpin;
        builder.falling = falling;
        builder.riding = riding;
        builder.creativeFlying = creativeFlying;
        builder.swimming = swimming;
        builder.sneaking = sneaking;
        builder.sprinting = sprinting;
        builder.hurtTime = hurtTime;
        builder.isBurning = isBurning;
        builder.isFreezing = isFreezing;
        builder.inGui = inGui;
        builder.firstPersonMod = firstPersonMod;
        builder.voiceMuted = voiceMuted;
        builder.invisible = invisible;
        builder.moveAmountX = moveAmountX;
        builder.moveAmountZ = moveAmountZ;
        builder.gesture = gesture;
        builder.layers.putAll(layers);
        builder.previousLayers.putAll(previousLayers);
        builder.layerTimeMillis = layerTimeMillis;
        for (Reserved key : Reserved.values()) {
            Double value = extensions.get(key.key());
            if (value != null) builder.extensions.put(key, value);
        }
        return builder;
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
    }

    private static Map<Integer, Integer> checkedLayers(Map<Integer, Integer> source, String name) {
        TreeMap<Integer, Integer> checked = new TreeMap<>();
        for (Map.Entry<Integer, Integer> entry : source.entrySet()) {
            Integer parameter = Objects.requireNonNull(entry.getKey(), name + " parameter");
            Integer value = Objects.requireNonNull(entry.getValue(), name + " value");
            if (parameter < 0 || parameter > 255) {
                throw new IllegalArgumentException(name + " parameter out of 0..255: " + parameter);
            }
            if (value < 0 || value > 255) {
                throw new IllegalArgumentException(name + " value is not an unsigned byte: " + value);
            }
            checked.put(parameter, value);
        }
        return Collections.unmodifiableMap(checked);
    }

    private static Map<String, Double> immutableSorted(Map<String, Double> source) {
        TreeMap<String, Double> sorted = new TreeMap<>();
        for (Map.Entry<String, Double> entry : source.entrySet()) {
            sorted.put(Objects.requireNonNull(entry.getKey(), "extension key"),
                    Objects.requireNonNull(entry.getValue(), "extension value"));
        }
        return Collections.unmodifiableMap(sorted);
    }

    private static void checkExtension(String key, Double value) {
        Objects.requireNonNull(key, "extension key");
        Objects.requireNonNull(value, "extension value");
        if (!RESERVED_KEYS.contains(key)) {
            throw new IllegalArgumentException("Unknown reserved extension key: " + key);
        }
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("extension value must be finite: " + key);
        }
    }

    /** Mutable builder; each layer/previous-layer entry uses an unsigned parameter and byte. */
    public static final class Builder {
        private boolean sleeping;
        private boolean dying;
        private boolean elytraFlying;
        private boolean tridentSpin;
        private double falling;
        private boolean riding;
        private boolean creativeFlying;
        private boolean swimming;
        private boolean sneaking;
        private boolean sprinting;
        private double hurtTime;
        private boolean isBurning;
        private boolean isFreezing;
        private boolean inGui;
        private boolean firstPersonMod;
        private boolean voiceMuted;
        private boolean invisible;
        private double moveAmountX;
        private double moveAmountZ;
        private OptionalDouble gesture = OptionalDouble.empty();
        private final TreeMap<Integer, Integer> layers = new TreeMap<>();
        private final TreeMap<Integer, Integer> previousLayers = new TreeMap<>();
        private double layerTimeMillis = Double.POSITIVE_INFINITY;
        private final EnumMap<Reserved, Double> extensions = new EnumMap<>(Reserved.class);

        private Builder() {
        }

        public Builder sleeping(boolean value) { this.sleeping = value; return this; }
        public Builder dying(boolean value) { this.dying = value; return this; }
        public Builder elytraFlying(boolean value) { this.elytraFlying = value; return this; }
        public Builder tridentSpin(boolean value) { this.tridentSpin = value; return this; }
        public Builder falling(double value) { this.falling = value; return this; }
        public Builder riding(boolean value) { this.riding = value; return this; }
        public Builder creativeFlying(boolean value) { this.creativeFlying = value; return this; }
        public Builder swimming(boolean value) { this.swimming = value; return this; }
        public Builder sneaking(boolean value) { this.sneaking = value; return this; }
        public Builder sprinting(boolean value) { this.sprinting = value; return this; }
        public Builder hurtTime(double value) { this.hurtTime = value; return this; }
        public Builder burning(boolean value) { this.isBurning = value; return this; }
        public Builder freezing(boolean value) { this.isFreezing = value; return this; }
        public Builder isBurning(boolean value) { return burning(value); }
        public Builder isFreezing(boolean value) { return freezing(value); }
        public Builder inGui(boolean value) { this.inGui = value; return this; }
        public Builder firstPersonMod(boolean value) { this.firstPersonMod = value; return this; }
        public Builder voiceMuted(boolean value) { this.voiceMuted = value; return this; }
        public Builder invisible(boolean value) { this.invisible = value; return this; }
        public Builder moveAmountX(double value) { this.moveAmountX = value; return this; }
        public Builder moveAmountZ(double value) { this.moveAmountZ = value; return this; }
        /** Explicitly present gesture, including gesture zero. */
        public Builder gesture(double value) { this.gesture = OptionalDouble.of(value); return this; }
        /** Omit the gesture key (Core will not start a GESTURE trigger). */
        public Builder clearGesture() { this.gesture = OptionalDouble.empty(); return this; }
        /** Current unsigned layer byte for parameter {@code parameter} (0..255). */
        public Builder layer(int parameter, int value) { this.layers.put(parameter, value); return this; }
        /** Previous unsigned layer byte receive-time buffer value for parameter (0..255). */
        public Builder previousLayer(int parameter, int value) {
            this.previousLayers.put(parameter, value);
            return this;
        }
        /** Clears all current layer inputs while retaining previous-layer values. */
        public Builder clearLayers() { this.layers.clear(); return this; }
        /** Clears all previous-layer inputs while retaining current-layer values. */
        public Builder clearPreviousLayers() { this.previousLayers.clear(); return this; }
        /** Milliseconds since last layer receive; must be non-negative or +Infinity. */
        public Builder layerTimeMillis(double value) { this.layerTimeMillis = value; return this; }
        /** Reserved future host input; values are finite and keys cannot shadow core inputs. */
        public Builder extension(Reserved key, double value) {
            this.extensions.put(Objects.requireNonNull(key, "key"), value);
            return this;
        }
        /** Clears all reserved extension inputs. */
        public Builder clearExtensions() { this.extensions.clear(); return this; }

        /** Validates and snapshots every field; this builder can be reused after returning. */
        public CpmModernInputs build() {
            EnumMap<Reserved, Double> ext = new EnumMap<>(Reserved.class);
            ext.putAll(extensions);
            TreeMap<String, Double> extra = new TreeMap<>();
            ext.forEach((key, value) -> extra.put(key.key(), value));
            return new CpmModernInputs(sleeping, dying, elytraFlying, tridentSpin, falling, riding,
                    creativeFlying, swimming, sneaking, sprinting, hurtTime, isBurning, isFreezing,
                    inGui, firstPersonMod, voiceMuted, invisible, moveAmountX, moveAmountZ, gesture,
                    layers, previousLayers, layerTimeMillis, extra);
        }
    }
}
