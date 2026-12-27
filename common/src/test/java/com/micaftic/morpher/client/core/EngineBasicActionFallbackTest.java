package com.micaftic.morpher.client.core;

import com.micaftic.morpher.client.core.HostAnimationAssets.BlendEntry;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerStateSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.TransitionEntry;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.Skeleton;
import dev.spm.core.scene.AnimationDecodeLimits;
import dev.spm.core.scene.MolangContext;
import dev.spm.core.scene.PoseAnimationLibrary;
import dev.spm.core.scene.ScriptBudget;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Detection half of the engine basic-action fallback: a locomotion slot that holds a constant pose
 * has to be recognised as empty <b>even though every channel names a real bone</b>.
 *
 * <p>Measured trigger: 火花 v1.0's {@code walk} is 2 rotation channels on {@code LeftLeg} /
 * {@code RightLeg}, 2 keyframes, one fixed 0.83 rad — real bones, real keys, no movement. The
 * controller plays it while walking and the model stands still. {@code idle} in the same pack is
 * 16 channels of one constant pose, which is legitimate and must be left alone.</p>
 */
class EngineBasicActionFallbackTest {

    private static final Set<String> BONES = new LinkedHashSet<>(
            java.util.List.of("LeftLeg", "RightLeg", "Head", "AllBody", "LeftArm", "RightArm"));

    private static ClipSpec clip(String name, RawYsmModel.RawBoneAnimation... bones) {
        RawYsmModel.RawAnimation animation = new RawYsmModel.RawAnimation();
        animation.name = name;
        animation.length = 1.0f;
        animation.boneAnimations = new java.util.ArrayList<>(java.util.List.of(bones));
        return new ClipSpec(name, animation, java.util.List.of(), name, true, false);
    }

    private static RawYsmModel.RawBoneAnimation channel(String bone, double... rotations) {
        RawYsmModel.RawBoneAnimation animation = new RawYsmModel.RawBoneAnimation();
        animation.boneName = bone;
        for (int i = 0; i + 2 < rotations.length + 1 && i < rotations.length; i += 3) {
            RawYsmModel.RawKeyframe key = new RawYsmModel.RawKeyframe();
            key.timestamp = i / 3 * 0.1f;
            key.postData = new Object[]{rotations[i], rotations[i + 1], rotations[i + 2]};
            key.hasPreData = false;
            animation.rotation.add(key);
        }
        return animation;
    }

    private static RawYsmModel.RawBoneAnimation constantChannel(String bone, double x) {
        RawYsmModel.RawBoneAnimation animation = channel(bone, x, 0, 0);
        RawYsmModel.RawKeyframe second = new RawYsmModel.RawKeyframe();
        second.timestamp = 0.2f;
        second.postData = new Object[]{x, 0, 0};
        second.hasPreData = false;
        animation.rotation.add(second);
        return animation;
    }

    @Test
    void aConstantTwoChannelWalkIsDegenerate() {
        ClipSpec walk = clip("walk", constantChannel("LeftLeg", 0.83), constantChannel("RightLeg", -0.83));
        assertFalse(HostAnimationAssets.isDeadPoseClip(walk, BONES), "both bones exist: nothing is dead");
        assertTrue(HostAnimationAssets.isDegenerateLocomotionClip(walk, "walk", BONES),
                "a constant pose in walk cannot show walking");
        assertTrue(EngineBasicActionClips.shouldFill(walk, "walk", BONES));
    }

    @Test
    void aShortWalkWithChangingKeyframesIsKept() {
        ClipSpec walk = clip("walk", channel("LeftLeg", 0, 0, 0, 0.5, 0, 0), channel("RightLeg", 0, 0, 0, -0.5, 0, 0));
        assertFalse(HostAnimationAssets.isDegenerateLocomotionClip(walk, "walk", BONES),
                "two channels that change are a real (if minimal) cycle");
        assertFalse(EngineBasicActionClips.shouldFill(walk, "walk", BONES));
    }

    @Test
    void aConstantIdleIsLeftAlone() {
        RawYsmModel.RawBoneAnimation head = constantChannel("Head", 0.17);
        ClipSpec idle = clip("idle", head, constantChannel("AllBody", 0.02), constantChannel("LeftArm", 0.1));
        assertFalse(HostAnimationAssets.isDegenerateLocomotionClip(idle, "idle", BONES),
                "idle is a pose, not a locomotion cycle");
        assertFalse(EngineBasicActionClips.shouldFill(idle, "idle", BONES));
    }

    @Test
    void aConstantBodyChannelWithoutLocomotionNameIsNotJudged() {
        ClipSpec custom = clip("slashblade:standby", constantChannel("LeftLeg", 0.5));
        assertFalse(HostAnimationAssets.isDegenerateLocomotionClip(custom, "slashblade:standby", BONES));
        assertFalse(EngineBasicActionClips.shouldFill(custom, "slashblade:standby", BONES));
    }

    @Test
    void anEmptyWalkIsStillFilledByTheDeadChannelPath() {
        RawYsmModel.RawBoneAnimation unknown = constantChannel("NotABone", 0.4);
        ClipSpec walk = clip("walk", unknown);
        assertTrue(HostAnimationAssets.isDeadPoseClip(walk, BONES));
        assertTrue(EngineBasicActionClips.shouldFill(walk, "walk", BONES));
    }

    /**
     * 火花 v1.0 的 {@code fly} 只有 1 条常量通道（{@code RightShawl}），被
     * {@code player.pre_parallel_2} 的常驻 {@code default} 状态当占位符播。给它换一个「像样」的
     * 飞行姿势，等于用一层恒定姿态盖掉真正在播的 walk（层是按骨覆盖的）——腿就被钉住了。
     */
    @Test
    void aPoseOnlyActionThatExistsIsNeverReplaced() {
        // 退化（1 条常量通道，骨是真的）与死通道（骨根本不存在）两种形态都必须原样留下。
        ClipSpec degenerateFly = clip("fly", constantChannel("Head", 0.1));
        assertTrue(HostAnimationAssets.isDegenerateLocomotionClip(degenerateFly, "fly", BONES),
                "a one-channel constant fly is degenerate by definition");
        assertFalse(EngineBasicActionClips.shouldFill(degenerateFly, "fly", BONES),
                "but it is a placeholder the pack plays unconditionally: replacing it overrides walk");
        ClipSpec deadFly = clip("fly", constantChannel("RightShawl", 0.1));
        assertTrue(HostAnimationAssets.isDeadPoseClip(deadFly, BONES));
        assertFalse(EngineBasicActionClips.shouldFill(deadFly, "fly", BONES));
        assertFalse(EngineBasicActionClips.shouldFill(clip("swim", constantChannel("Head", 0.1)),
                "swim", BONES));
        assertFalse(EngineBasicActionClips.shouldFill(clip("sneak", constantChannel("Head", 0.1)),
                "sneak", BONES));
    }

    /** A clip the pack does not have at all is still filled for every action (nothing can play it). */
    @Test
    void aMissingPoseOnlyActionIsStillFilled() {
        assertTrue(EngineBasicActionClips.ACTIONS.contains("fly"));
        assertTrue(EngineBasicActionClips.build("fly", skeleton()) != null,
                "the generator still knows how to build a missing pose clip");
    }

    // ---------------------------------------------------------------- rendering: does it move?

    private static Skeleton skeleton() {
        List<String> names = new java.util.ArrayList<>(java.util.List.of(
                "LeftLeg", "RightLeg", "LeftArm", "RightArm", "Head", "AllBody", "LeftLowerLeg"));
        int count = names.size();
        int[] parents = new int[count];
        for (int i = 0; i < count; i++) {
            parents[i] = -1;
        }
        return new Skeleton(names, parents, new float[count * 3]);
    }

    /** The generated clip sampled through the production library, on the bone named {@code bone}. */
    private static double[] sample(Skeleton skeleton, PoseAnimationLibrary library, BonePose bindPose,
                                   String clip, String bone, double groundSpeed, double seconds) {
        MolangContext context = new MolangContext(
                Map.of("ground_speed", groundSpeed, "anim_time", seconds, "life_time", seconds,
                        "delta_time", 1.0 / 60.0),
                Map.of(), Map.of(), new ScriptBudget(4_000_000, 128, new CancellationToken()));
        int index = skeleton.names().indexOf(bone);
        float[] rotations = library.sample(clip, seconds, context, bindPose).rotations();
        return new double[]{rotations[index * 3], rotations[index * 3 + 1], rotations[index * 3 + 2]};
    }

    /**
     * The whole point of the fallback: with {@code ground_speed > 0.3} the legs must visibly swing,
     * the two legs must be <b>in opposite phase</b> (a stride, not a hop), and each arm must swing
     * against its own leg. Measured through {@code compileLibrary}, i.e. the production decode path
     * that turns the generated JSON into Molang tracks.
     */
    @Test
    void theGeneratedWalkSwingsLegsAndArmsInOppositePhase() {
        Skeleton skeleton = skeleton();
        BonePose bindPose = BonePose.identity(skeleton.boneCount());
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        clips.put("walk", clip("walk", constantChannel("LeftLeg", 0.83), constantChannel("RightLeg", -0.83)));
        clips.put("idle", clip("idle", constantChannel("Head", 0.17)));
        PoseAnimationLibrary library = HostAnimationAssets.compileLibrary("test:walk", clips, skeleton, bindPose);
        assertTrue(library.hasClip("walk"));

        double diameter = 0.0;
        double legOpposition = 0.0;
        double armContralateral = 0.0;
        for (double seconds : new double[]{0.04, 0.08, 0.12, 0.16, 0.2, 0.24}) {
            double leftLeg = sample(skeleton, library, bindPose, "walk", "LeftLeg", 0.6, seconds)[0];
            double rightLeg = sample(skeleton, library, bindPose, "walk", "RightLeg", 0.6, seconds)[0];
            double leftArm = sample(skeleton, library, bindPose, "walk", "LeftArm", 0.6, seconds)[0];
            double rightArm = sample(skeleton, library, bindPose, "walk", "RightArm", 0.6, seconds)[0];
            // opposite phase on the same axis: magnitudes agree, signs do not
            assertEquals(Math.abs(leftLeg), Math.abs(rightLeg), 1e-3, "legs must mirror each other");
            assertEquals(Math.abs(leftArm), Math.abs(rightArm), 1e-3, "arms must mirror each other");
            legOpposition = Math.max(legOpposition, Math.abs(leftLeg + rightLeg));
            armContralateral = Math.max(armContralateral, Math.abs(leftArm - rightLeg * 0.6));
            diameter = Math.max(diameter, Math.abs(leftLeg));
        }
        assertTrue(legOpposition < 1e-3, "left and right leg must be in opposite phase, got sum "
                + legOpposition);
        assertTrue(diameter > 0.1, "ground_speed > 0.3 must swing the legs; measured " + diameter + " rad");
        assertTrue(armContralateral < 1e-3,
                "an arm must swing with the opposite leg (contralateral), off by " + armContralateral);
    }

    /** Standing (ground_speed ≈ 0) has to keep the author's pose perfectly still. */
    @Test
    void theGeneratedWalkIsStillWhileStanding() {
        Skeleton skeleton = skeleton();
        BonePose bindPose = BonePose.identity(skeleton.boneCount());
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        clips.put("walk", clip("walk", constantChannel("LeftLeg", 0.83), constantChannel("RightLeg", -0.83)));
        clips.put("idle", clip("idle", constantChannel("Head", 0.17)));
        PoseAnimationLibrary library = HostAnimationAssets.compileLibrary("test:still", clips, skeleton, bindPose);

        for (String bone : java.util.List.of("LeftLeg", "RightLeg", "LeftArm", "RightArm", "Head", "AllBody")) {
            for (double seconds : new double[]{0.0, 0.1, 0.2, 0.3, 0.5, 1.0}) {
                double[] rotation = sample(skeleton, library, bindPose, "walk", bone, 0.0, seconds);
                assertEquals(0.0, Math.abs(rotation[0]) + Math.abs(rotation[1]) + Math.abs(rotation[2]), 1e-4,
                        bone + " must not move at ground_speed=0 (t=" + seconds + ")");
            }
        }
    }

    private static ControllerSpec controller(String name, String initialState,
                                             Map<String, ControllerStateSpec> states) {
        return new ControllerSpec(name, initialState, states, new RawYsmModel.RawAnimationController());
    }

    private static ControllerStateSpec state(String name, List<BlendEntry> animations,
                                             List<TransitionEntry> transitions) {
        return new ControllerStateSpec(name, new RawYsmModel.RawControllerState(),
                animations, transitions, List.of(), List.of());
    }

    /**
     * Every generated looping action must close its cycle at {@code t = length} so wrapping back to
     * {@code t = 0} cannot snap a bone back to zero.
     */
    @Test
    void generatedLoopingActionsCloseSmoothlyAtWrapSeam() {
        Skeleton skeleton = skeleton();
        BonePose bindPose = BonePose.identity(skeleton.boneCount());
        // Supply only unrelated clips so every standard looping action is generated by the fallback.
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        clips.put("custom_a", clip("custom_a", constantChannel("Head", 0.1)));
        clips.put("custom_b", clip("custom_b", constantChannel("Head", 0.2)));
        PoseAnimationLibrary library = HostAnimationAssets.compileLibrary("test:loop-closure", clips, skeleton, bindPose);

        Map<String, Double> lengths = new LinkedHashMap<>();
        lengths.put("run", 1.0);
        lengths.put("walk", 1.0);
        lengths.put("swim", 2.0);
        lengths.put("fly", 2.0);
        lengths.put("climb", 2.0);
        lengths.put("climbing", 2.0);
        lengths.put("idle", 4.0);

        double eps = 1e-4;
        for (Map.Entry<String, Double> entry : lengths.entrySet()) {
            String action = entry.getKey();
            double length = entry.getValue();
            assertTrue(library.hasClip(action), "expected generated clip for " + action);
            for (String bone : List.of("LeftLeg", "RightLeg", "LeftArm", "RightArm", "Head", "AllBody")) {
                double[] atStart = sample(skeleton, library, bindPose, action, bone, 1.0, 0.0);
                double[] beforeEnd = sample(skeleton, library, bindPose, action, bone, 1.0, length - eps);
                double[] atEnd = sample(skeleton, library, bindPose, action, bone, 1.0, length);
                for (int axis = 0; axis < 3; axis++) {
                    assertEquals(atStart[axis], beforeEnd[axis], 1e-2,
                            action + "." + bone + "[" + axis + "] jumps right before wrap (t=" + (length - eps) + ")");
                    assertEquals(atStart[axis], atEnd[axis], 1e-3,
                            action + "." + bone + "[" + axis + "] does not close at wrap seam (t=" + length + ")");
                }
            }
        }
    }

    /**
     * Alice-style placeholder {@code run} (empty bones, timeline script only) when a controller
     * transition on {@code ctrl.run} already plays an alternate clip ({@code custom_run}): the
     * host must skip fallback replacement so the placeholder and its timeline remain intact.
     */
    @Test
    void controllerManagedPlaceholderRunIsNotReplacedAndKeepsTimeline() {
        Skeleton skeleton = skeleton();
        BonePose bindPose = BonePose.identity(skeleton.boneCount());

        RawYsmModel.RawAnimation rawRun = new RawYsmModel.RawAnimation();
        rawRun.name = "run";
        rawRun.length = 0.0f;
        rawRun.boneAnimations = new java.util.ArrayList<>();
        RawYsmModel.RawTimelineEvent timeline = new RawYsmModel.RawTimelineEvent();
        timeline.timestamp = 0.0f;
        timeline.events = List.of("v.slashblade=0;v.ridehorse=0;");
        rawRun.timelineEvents.add(timeline);
        ClipSpec placeholderRun = new ClipSpec("run", rawRun, List.of(), "run", true, false);
        ClipSpec customRun = clip("custom_run", channel("LeftLeg", 0, 0, 0, 0.6, 0, 0));

        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        clips.put("run", placeholderRun);
        clips.put("custom_run", customRun);

        Map<String, ControllerStateSpec> states = new LinkedHashMap<>();
        states.put("default", state("default",
                List.of(new BlendEntry("empty", null)),
                List.of(new TransitionEntry("running", HostMolangScript.compile("ctrl.run")))));
        states.put("running", state("running",
                List.of(new BlendEntry("custom_run", null)),
                List.of(new TransitionEntry("default", HostMolangScript.compile("!ctrl.run")))));
        Map<String, ControllerSpec> controllers = Map.of("player.pre_parallel_7", controller("player.pre_parallel_7", "default", states));

        Set<String> managed = HostAnimationAssets.findControllerManagedActions(controllers, clips);
        assertTrue(managed.contains("run"), "ctrl.run targeting custom_run must mark run as managed");

        PoseAnimationLibrary library = HostAnimationAssets.compileLibrary(
                "test:alice-managed", clips, skeleton, bindPose,
                AnimationDecodeLimits.localYsm(), managed, "alice-test");
        assertTrue(library.hasClip("run"));
        // If fallback replaced run with stride(), LeftLeg/RightArm would swing at ground_speed=1.0.
        for (String bone : List.of("LeftLeg", "RightLeg", "LeftArm", "RightArm")) {
            double[] rot = sample(skeleton, library, bindPose, "run", bone, 1.0, 0.125);
            assertEquals(0.0, Math.abs(rot[0]) + Math.abs(rot[1]) + Math.abs(rot[2]), 1e-4,
                    "controller-managed placeholder run must not be replaced by synthetic stride on " + bone);
        }
        assertEquals(1, placeholderRun.raw().timelineEvents.size());
        assertEquals(List.of("v.slashblade=0;v.ridehorse=0;"), placeholderRun.raw().timelineEvents.get(0).events);
    }

    /**
     * If a controller checks {@code ctrl.walk} (and exits on {@code !ctrl.walk}) but the target
     * state only plays {@code walk} itself, {@code walk} is NOT managed by an alternate clip and
     * must still receive the engine fallback.
     */
    @Test
    void controllerReferencingWalkItselfStillGetsFallback() {
        Skeleton skeleton = skeleton();
        BonePose bindPose = BonePose.identity(skeleton.boneCount());

        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        clips.put("walk", clip("walk", constantChannel("LeftLeg", 0.83), constantChannel("RightLeg", -0.83)));
        clips.put("idle", clip("idle", constantChannel("Head", 0.17)));

        Map<String, ControllerStateSpec> states = new LinkedHashMap<>();
        states.put("default", state("default",
                List.of(new BlendEntry("idle", null)),
                List.of(new TransitionEntry("walking", HostMolangScript.compile("ctrl.walk")))));
        states.put("walking", state("walking",
                List.of(new BlendEntry("walk", null)),
                List.of(new TransitionEntry("default", HostMolangScript.compile("!ctrl.walk")))));
        Map<String, ControllerSpec> controllers = Map.of("player.pre_parallel_1", controller("player.pre_parallel_1", "default", states));

        Set<String> managed = HostAnimationAssets.findControllerManagedActions(controllers, clips);
        assertFalse(managed.contains("walk"), "ctrl.walk targeting walk itself must not skip fallback");

        PoseAnimationLibrary library = HostAnimationAssets.compileLibrary(
                "test:walk-self", clips, skeleton, bindPose,
                AnimationDecodeLimits.localYsm(), managed, "walk-self-test");
        double leftLeg = sample(skeleton, library, bindPose, "walk", "LeftLeg", 0.6, 0.25)[0];
        assertTrue(Math.abs(leftLeg) > 0.1, "walk must still swing under fallback, got " + leftLeg);
    }
}
