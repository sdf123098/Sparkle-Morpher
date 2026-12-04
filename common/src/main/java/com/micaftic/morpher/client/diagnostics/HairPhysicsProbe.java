package com.micaftic.morpher.client.diagnostics;

import com.micaftic.morpher.YesSteveModel;
import dev.spm.core.scene.MolangValue;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Opt-in, read-only dump of the Molang physical accumulators that models like
 * {@code Trissy_特莉丝} drive by hand instead of through {@code ysm.first_order} /
 * {@code ysm.second_order}.
 *
 * <p><b>Why this exists.</b> Those models write their own spring integrator into plain
 * {@code v.*} variables, e.g. (payload offset 749123 of {@code Trissy_特莉丝.ysm}):</p>
 *
 * <pre>
 * v.L1_P1dot = v.L1_P0dot + 0.01*(v.L1_K3*math.clamp(q.vertical_speed+v.hv,-30,1)
 *                                - v.L1_P1 - v.L1_K1*v.L1_P0dot)/v.L1_K2;
 * </pre>
 *
 * <p>{@code AnimationProgramAnalyzer} never collects them into {@code physicsNodes}, so
 * {@code [SM-PROGRAM] ... nodes=[]} even though the model is entirely physics-driven. When some
 * of those assignments get replaced with {@code 0} the accumulators stop advancing, and the three
 * possible outcomes below look identical from a screenshot — only the raw values separate them:</p>
 *
 * <ul>
 *   <li><b>frozen</b> — {@code |value|} stays put and velocity is 0 → nothing is driving it;</li>
 *   <li><b>diverged</b> — {@code NaN} / {@code Inf} / {@code |value| > 1e3} → the integrator blew up;</li>
 *   <li><b>jitter</b> — values keep changing but the second difference is large → damping / timestep.</li>
 * </ul>
 *
 * <p><b>Enable</b> with {@code -Dsm.hair.debug=true}. Default off; when off every entry point
 * returns after one static boolean read. This class only reads the variable snapshot produced by
 * the animation step — it never writes, never alters the pose, and never changes control flow.</p>
 */
public final class HairPhysicsProbe {

    private static final boolean ENABLED = Boolean.getBoolean("sm.hair.debug");

    /** One line per this many evaluations; 60 keeps it to ~1 Hz at the 60 Hz fixed step. */
    private static final int REPORT_EVERY = 60;

    /** Values above this magnitude are reported as divergence, not as motion. */
    private static final double EXPLOSION = 1.0e3;

    /** Model families this probe knows how to read. Matched case-insensitively on the model id. */
    private static final String[] FAMILY_MARKERS = {"trissy", "特莉丝"};

    /**
     * Variable-name prefixes that identify a hand-written integrator. Ordered so the dense
     * per-segment chains come first; the report shows the first {@link #MAX_NAMES} hits.
     */
    private static final String[] CHAIN_PREFIXES = {
            "l1_", "l2_", "l3_", "l4_", "l5_", "l6_", "l7_", "l8_", "l9_", "l10_", "l11_", "l12_", "l13_",
            "mhair_", "newhairsimulator_", "hairdelt", "skirt_", "tail"
    };

    private static final int MAX_NAMES = 40;

    private static long evaluations;

    private HairPhysicsProbe() {
    }

    public static boolean enabled() {
        return ENABLED;
    }

    /**
     * Model-agnostic gate: true when the id looks like one of the hand-written-integrator families.
     * Kept a plain string test so this stays usable from hosts that have no model metadata handy.
     */
    public static boolean matchesFamily(@Nullable String modelId) {
        if (modelId == null || modelId.isBlank()) {
            return false;
        }
        String lower = modelId.toLowerCase(Locale.ROOT);
        for (String marker : FAMILY_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Called once per animation step with the already-evaluated variable snapshot.
     *
     * <p>Read-only: the map is inspected, never modified. Callers may pass an immutable view.</p>
     *
     * @param modelId   model identity, used only to label the line and to gate by family
     * @param variables the {@code v.*} snapshot produced by this step (may be empty or null)
     */
    public static void sample(@Nullable String modelId, @Nullable Map<String, ?> variables) {
        if (!ENABLED || variables == null || variables.isEmpty() || !matchesFamily(modelId)) {
            return;
        }
        long step = ++evaluations;
        if (step % REPORT_EVERY != 0) {
            return;
        }
        Map<String, Double> picked = new LinkedHashMap<>();
        int anomalies = 0;
        for (Map.Entry<String, ?> entry : variables.entrySet()) {
            String name = entry.getKey();
            if (name == null || !hasChainPrefix(name)) {
                continue;
            }
            Double value = asDouble(entry.getValue());
            if (value == null) {
                continue;
            }
            if (anomalies < MAX_NAMES && (picked.size() < MAX_NAMES || isAnomalous(value))) {
                picked.put(name, value);
            }
            if (isAnomalous(value)) {
                anomalies++;
            }
        }
        if (picked.isEmpty()) {
            return;
        }
        StringBuilder values = new StringBuilder(picked.size() * 16);
        picked.forEach((name, value) -> {
            if (!values.isEmpty()) {
                values.append(' ');
            }
            values.append(name).append('=').append(format(value));
        });
        YesSteveModel.LOGGER.info(
                "[SM-HAIR] model={} step={} variables={} anomalies={} values={}",
                modelId, step, picked.size(), anomalies, values);
    }

    private static boolean hasChainPrefix(String name) {
        for (String prefix : CHAIN_PREFIXES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAnomalous(double value) {
        return !Double.isFinite(value) || Math.abs(value) > EXPLOSION;
    }

    private static String format(double value) {
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "Inf" : "-Inf";
        }
        if (Math.abs(value) > EXPLOSION) {
            return String.format(Locale.ROOT, "%.3e!", value);
        }
        return String.format(Locale.ROOT, "%.4f", value);
    }

    /**
     * Accepts the value shapes the animation pipeline actually produces: a boxed number, or a
     * core {@link MolangValue}. Anything else (text, struct, missing) is skipped rather than
     * coerced to 0, so a non-numeric slot cannot masquerade as a frozen accumulator.
     *
     * <p>{@link MolangValue#number()} coerces text and structures to non-zero, and coerces
     * {@code Missing} to 0 — neither is a measurement, so only genuine numerics are accepted.</p>
     */
    private static @Nullable Double asDouble(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof MolangValue.NumberValue number) {
            return number.value();
        }
        if (value instanceof MolangValue.BooleanValue bool) {
            return bool.value() ? 1.0 : 0.0;
        }
        return null;
    }
}
