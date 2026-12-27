package com.micaftic.morpher.client.core;

import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.Skeleton;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/**
 * Engine-owned basic actions, used to fill a standard action a pack left empty.
 *
 * <p>Upstream YSM repairs a <em>missing</em> standard animation by borrowing the default model's
 * clip ({@code AnimationStore.ReadBatch.fallback}); it does nothing when the clip exists but all of
 * its channels point at bones the geometry does not define — which is exactly 莉奈娅's {@code walk}
 * (2 channels, both on {@code LeftForeArmXiuziA}/{@code RightArmXiuziA}). Borrowing the default
 * model would also graft a stranger's body proportions onto the pack, so SPM answers the same
 * question from its own side: generate the motion against the pack's own skeleton.</p>
 *
 * <p>Every generated channel is Molang, gated on the entity's own state, so a substituted clip can
 * never invent motion that the situation does not call for:</p>
 * <ul>
 *   <li>walk / run amplitude is multiplied by {@code math.clamp(query.ground_speed * k, 0, 1)}, so
 *       standing on one of these clips stays still (莉奈娅's {@code pre_parallel_1} default state is
 *       the author's rest state and plays {@code walk});</li>
 *   <li>jump amplitude follows {@code query.vertical_speed};</li>
 *   <li>sneak/sit/swim/fly/climb are pose gates that only show while that state is the active one.</li>
 * </ul>
 *
 * <p>Only bone names the pack actually owns are touched; a skeleton without the limb keeps whatever
 * the author wrote. Nothing here reads or writes {@code v.*}, so a substituted clip cannot disturb an
 * author's variable space.</p>
 */
final class EngineBasicActionClips {
    /** Clip names this generator knows how to synthesize. */
    static final Set<String> ACTIONS = Set.of("idle", "walk", "run", "jump", "sneak", "sneaking",
            "sit", "sleep", "swim", "fly", "climb", "climbing");

    /**
     * The actions whose generated channels are a function of a <b>rest-zero physics query</b>
     * ({@code query.ground_speed} / {@code query.vertical_speed}) and nothing else.
     *
     * <p>Only these may replace a clip that <em>exists</em> but cannot move. The reason is a posing
     * fact, not a taste: SPM composites JSON controller layers <b>per bone</b> — a later layer
     * overwrites the channel of an earlier one — so a substituted pose is not "extra motion", it
     * <em>replaces</em> whatever the winning slot wrote. 火花 v1.0 plays its {@code fly} clip from
     * {@code player.pre_parallel_2}'s always-on {@code default} state as a one-channel placeholder
     * (the state machine only leaves it on {@code ctrl.fly} / {@code ctrl.elytra_fly}); substituting a
     * plausible-looking fly pose there silently overwrote the walk cycle that
     * {@code player.pre_parallel_1} was playing and pinned the legs at a constant angle — the model
     * "walked" without moving. A physics-gated channel cannot do that: at {@code ground_speed = 0}
     * (standing, or a state the host did not select) it evaluates to exactly 0.</p>
     */
    static final Set<String> PHYSICS_GATED_ACTIONS = Set.of("walk", "run", "jump");

    private EngineBasicActionClips() { }

    /**
     * True when {@code name} is a standard action and the pack's own clip for it cannot show the
     * motion that action exists for.
     *
     * <p>Two different questions, on purpose:</p>
     * <ul>
     *   <li>a <b>missing</b> clip is always filled (upstream YSM repairs missing standard animations
     *       too, and nothing plays what does not exist);</li>
     *   <li>an <b>existing</b> clip is only replaced for {@link #PHYSICS_GATED_ACTIONS} — a pose-only
     *       action that exists is left exactly as authored, because substituting a pose for it
     *       replaces the pose of whichever slot plays it (see {@link #PHYSICS_GATED_ACTIONS}).</li>
     * </ul>
     */
    static boolean shouldFill(@Nullable ClipSpec clip, String name, Set<String> bones) {
        if (name == null || !ACTIONS.contains(name) || bones.isEmpty() || clip == null) {
            return false;
        }
        if (clip.isCoreBacked()) {
            return false;
        }
        if (!PHYSICS_GATED_ACTIONS.contains(name)) {
            return false;
        }
        return HostAnimationAssets.isDeadPoseClip(clip, bones)
                || HostAnimationAssets.isDegenerateLocomotionClip(clip, name, bones);
    }

    /** The generated clip, or {@code null} when the skeleton has no usable limb to drive. */
    static @Nullable ModelDocument.JsonObject build(String action, Skeleton skeleton) {
        if (skeleton == null || skeleton.boneCount() == 0) {
            return null;
        }
        Set<String> names = new java.util.HashSet<>(skeleton.names());
        String leftArm = pick(names, "LeftArm", "LeftUpperArm", "LeftArmA");
        String rightArm = pick(names, "RightArm", "RightUpperArm", "RightArmA");
        String leftLeg = pick(names, "LeftLeg", "LeftThigh", "LeftUpperLeg");
        String rightLeg = pick(names, "RightLeg", "RightThigh", "RightUpperLeg");
        String head = pick(names, "Head");
        String body = pick(names, "AllBody", "Body", "Root", "UpBody");

        Map<String, ModelDocument.JsonValue> bones = new LinkedHashMap<>();
        switch (action) {
            case "walk" -> stride(bones, leftLeg, rightLeg, leftArm, rightArm, head, body, 1.0, 30.0, 1.0);
            case "run" -> stride(bones, leftLeg, rightLeg, leftArm, rightArm, head, body, 1.0, 46.0, 2.0);
            case "jump" -> jump(bones, leftLeg, rightLeg, leftArm, rightArm, body);
            case "sneak", "sneaking" -> crouch(bones, body, head, leftArm, rightArm);
            case "sit", "sleep" -> seat(bones, leftLeg, rightLeg, body);
            case "swim", "fly", "climb", "climbing" -> spread(bones, leftArm, rightArm, leftLeg, rightLeg, body, head);
            default -> breathe(bones, body, head, leftArm, rightArm);
        }
        if (bones.isEmpty()) {
            return null;
        }
        // Keep (length * hz) an exact integer for every looping action so the wrap seam closes at 0.
        double length = switch (action) {
            case "walk" -> 1.0;
            case "run" -> 1.0;
            case "jump" -> 0.75;
            case "sneak", "sneaking" -> 3.0;
            case "sit", "sleep" -> 3.0;
            case "swim", "fly", "climb", "climbing" -> 2.0;
            default -> 4.0;
        };
        Map<String, ModelDocument.JsonValue> clip = new LinkedHashMap<>();
        clip.put("animation_length", new ModelDocument.JsonNumber(length));
        clip.put("loop", new ModelDocument.JsonString("loop"));
        clip.put("bones", new ModelDocument.JsonObject(bones));
        return new ModelDocument.JsonObject(clip);
    }

    private static void stride(Map<String, ModelDocument.JsonValue> out, @Nullable String leftLeg,
            @Nullable String rightLeg, @Nullable String leftArm, @Nullable String rightArm,
            @Nullable String head, @Nullable String body, double amp, double degrees, double hz) {
        String speed = "math.clamp(query.ground_speed*4,0,1)";
        String gate = "(" + trimNumber(degrees * amp) + "*" + speed + ")";
        String phase = "math.sin(query.anim_time*360*" + trimNumber(hz) + ")";
        String opposite = "math.sin(query.anim_time*360*" + trimNumber(hz) + "+180)";
        String armGate = "(" + trimNumber(degrees * 0.6 * amp) + "*" + speed + ")";
        // 骨骼旋转是通道值的取反（内核 sample: rotation = -YSM x/y），所以左右要「相反」只需两个
        // 通道同号配相反的相位。写成 "(-gate*opposite)" 会把已经反过来的相位再取反，两条腿回到同
        // 相位——那不是走路，是原地一起前后蹬。左右腿反相、每条手臂与同侧腿反相即正常的对侧摆动。
        rotate(out, leftLeg, axis(0, "(" + gate + "*" + phase + ")", null));
        rotate(out, rightLeg, axis(0, "(" + gate + "*" + opposite + ")", null));
        rotate(out, leftArm, axis(0, "(" + armGate + "*" + opposite + ")", null));
        rotate(out, rightArm, axis(0, "(" + armGate + "*" + phase + ")", null));
        rotate(out, head, axis(1, "(3*" + speed + ")", null));
        rotate(out, body, axis(1, "(-2*" + speed + ")", null));
    }

    private static void jump(Map<String, ModelDocument.JsonValue> out, @Nullable String leftLeg,
            @Nullable String rightLeg, @Nullable String leftArm, @Nullable String rightArm,
            @Nullable String body) {
        String lift = "math.clamp(math.abs(query.vertical_speed)*2,0,1)";
        rotate(out, leftLeg, axis(0, mul(-25.0, lift), "1"));
        rotate(out, rightLeg, axis(0, mul(-18.0, lift), "1"));
        rotate(out, leftArm, axis(0, mul(20.0, lift), "1"));
        rotate(out, rightArm, axis(0, mul(20.0, lift), "1"));
        rotate(out, body, axis(0, mul(-6.0, lift), "1"));
    }

    private static void crouch(Map<String, ModelDocument.JsonValue> out, @Nullable String body,
            @Nullable String head, @Nullable String leftArm, @Nullable String rightArm) {
        rotate(out, body, axis(0, "18", "1"));
        rotate(out, head, axis(0, "-10", "1"));
        rotate(out, leftArm, axis(0, "12", "1"));
        rotate(out, rightArm, axis(0, "12", "1"));
    }

    private static void seat(Map<String, ModelDocument.JsonValue> out, @Nullable String leftLeg,
            @Nullable String rightLeg, @Nullable String body) {
        rotate(out, body, axis(0, "-12", "1"));
        rotate(out, leftLeg, axis(0, "-28", "1"));
        rotate(out, rightLeg, axis(0, "-28", "1"));
    }

    private static void spread(Map<String, ModelDocument.JsonValue> out, @Nullable String leftArm,
            @Nullable String rightArm, @Nullable String leftLeg, @Nullable String rightLeg,
            @Nullable String body, @Nullable String head) {
        String wave = "math.sin(query.anim_time*360*0.5)";
        String back = "math.sin(query.anim_time*360*0.5+180)";
        rotate(out, leftArm, axis(0, mul(30.0, wave), "1"));
        rotate(out, rightArm, axis(0, mul(30.0, back), "1"));
        rotate(out, leftLeg, axis(0, mul(8.0, wave), "1"));
        rotate(out, rightLeg, axis(0, mul(8.0, back), "1"));
        rotate(out, body, axis(0, "-20", "1"));
        rotate(out, head, axis(0, "-12", "1"));
    }

    private static void breathe(Map<String, ModelDocument.JsonValue> out, @Nullable String body,
            @Nullable String head, @Nullable String leftArm, @Nullable String rightArm) {
        String breath = "math.sin(query.anim_time*360*0.25)";
        rotate(out, body, axis(0, mul(1.2, breath), "1"));
        rotate(out, head, axis(1, mul(1.5, breath), "1"));
        rotate(out, leftArm, axis(2, mul(1.8, breath), "1"));
        rotate(out, rightArm, axis(2, mul(-1.8, breath), "1"));
    }

    /** {@code axis}: one Molang expression per rotation component, inert components are literal 0. */
    private static ModelDocument.JsonArray axis(int index, String value, @Nullable String unused) {
        ModelDocument.JsonValue zero = new ModelDocument.JsonNumber(0.0);
        ModelDocument.JsonValue authored = new ModelDocument.JsonString(value);
        return new ModelDocument.JsonArray(switch (index) {
            case 1 -> List.of(zero, authored, zero);
            case 2 -> List.of(zero, zero, authored);
            default -> List.of(authored, zero, zero);
        });
    }

    private static void rotate(Map<String, ModelDocument.JsonValue> out, @Nullable String bone,
            ModelDocument.JsonValue rotation) {
        if (bone == null) {
            return;
        }
        out.put(bone, new ModelDocument.JsonObject(Map.of("rotation", rotation)));
    }

    /** {@code a*b}; keeps the expression readable in a log instead of collapsing constants. */
    private static String mul(double a, String b) {
        return "(" + trimNumber(a) + "*" + b + ")";
    }

    private static String mul(String a, String b) {
        return "(" + a + "*" + b + ")";
    }

    private static String trimNumber(double value) {
        if (value == Math.rint(value)) {
            return Long.toString((long) value);
        }
        return String.format(Locale.ROOT, "%.3f", value);
    }

    /** First skeleton bone matching one of {@code candidates}, exact match first, then by prefix. */
    private static @Nullable String pick(Set<String> names, String... candidates) {
        for (String candidate : candidates) {
            if (names.contains(candidate)) {
                return candidate;
            }
        }
        for (String candidate : candidates) {
            String lower = candidate.toLowerCase(Locale.ROOT);
            for (String name : names) {
                if (name.toLowerCase(Locale.ROOT).equals(lower)) {
                    return name;
                }
            }
        }
        for (String candidate : candidates) {
            String lower = candidate.toLowerCase(Locale.ROOT);
            for (String name : names) {
                if (name.toLowerCase(Locale.ROOT).startsWith(lower)) {
                    return name;
                }
            }
        }
        return null;
    }
}
