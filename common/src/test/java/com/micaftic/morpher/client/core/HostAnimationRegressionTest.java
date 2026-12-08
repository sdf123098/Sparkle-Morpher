package com.micaftic.morpher.client.core;

import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;
import com.micaftic.morpher.client.entity.LivingAnimatable;
import com.micaftic.morpher.client.model.processor.ParallelProcessor;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.core.acceleration.AccelerationCapability;
import com.micaftic.morpher.core.gpu.SpmCoreBoneMatrixWriter;
import com.micaftic.morpher.resource.YSMFolderDeserializer;
import com.micaftic.morpher.resource.bundle.ClientModelBundleAssembler;
import com.micaftic.morpher.resource.models.GeometryDescription;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.Skeleton;
import dev.spm.core.scene.CodedAnimationCollection;
import dev.spm.core.scene.CodedControllerCommand;
import dev.spm.core.scene.CodedControllerDefinition;
import dev.spm.core.scene.CodedLoopMode;
import dev.spm.core.scene.CodedPlayDecision;
import dev.spm.core.scene.MolangBindings;
import dev.spm.core.scene.MolangHooks;
import dev.spm.core.scene.MolangValue;
import dev.spm.core.scene.PoseAnimationLibrary;
import dev.spm.core.scene.PoseControllerDefinition;
import dev.spm.core.scene.SceneInputs;
import dev.spm.core.scene.ScriptBudget;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class HostAnimationRegressionTest {

    private static BuiltModel simpleModel() {
        BuiltModel.BakedBone root = new BuiltModel.BakedBone();
        root.name = "root";
        root.parentIdx = -1;
        BuiltModel.BakedBone accessory = new BuiltModel.BakedBone();
        accessory.name = "accessory";
        accessory.parentIdx = 0;

        BuiltModel model = new BuiltModel(
                new ModelBone[0],
                new String[37][0],
                new boolean[3],
                new GeometryDescription("geometry.test", 64, 64, 1, 1, new double[]{0, 0, 0}),
                new boolean[1]
        );
        model.bakedBones = List.of(root, accessory);
        model.bakedBoneOrder = new int[]{0, 1};
        return model;
    }

    private static RawYsmModel.RawAnimation rawClip(String name, int loopMode) {
        RawYsmModel.RawAnimation anim = new RawYsmModel.RawAnimation();
        anim.name = name;
        anim.length = 1.0f;
        anim.loopMode = loopMode;
        return anim;
    }

    @Test
    void legacyMolangQuirksAndTimelineMarkersCompileAndIsolateUnrecoverableClips() {
        BuiltModel model = simpleModel();
        Skeleton skeleton = HostAnimationAssets.buildSkeleton(model);
        BonePose bind = HostAnimationAssets.buildBindPose(model);

        RawYsmModel.RawAnimation parallel = rawClip("parallel0", 1);
        RawYsmModel.RawTimelineEvent tl = new RawYsmModel.RawTimelineEvent();
        tl.timestamp = 0.0f;
        tl.events = List.of(
                "[;",
                "['group_name';",
                "'注释：ysm.bone_rot('M1').x内部引号注释';",
                "v.p=((1+2)/3;",
                "v.flag = ysm.head_yaw&lt0;",
                "];"
        );
        parallel.timelineEvents = List.of(tl);

        RawYsmModel.RawAnimation walk = rawClip("walk", 1);
        RawYsmModel.RawBoneAnimation walkBone = new RawYsmModel.RawBoneAnimation();
        walkBone.boneName = "root";
        RawYsmModel.RawKeyframe walkKf = new RawYsmModel.RawKeyframe();
        walkKf.timestamp = 0.0f;
        walkKf.postData = new Object[]{"({data3}) + NaN + 15", 0, 0};
        walkBone.rotation.add(walkKf);
        walk.boneAnimations.add(walkBone);

        RawYsmModel.RawAnimation preParallel4 = rawClip("pre_parallel4", 1);
        RawYsmModel.RawBoneAnimation pp4Bone = new RawYsmModel.RawBoneAnimation();
        pp4Bone.boneName = "accessory";
        RawYsmModel.RawKeyframe pp4Kf = new RawYsmModel.RawKeyframe();
        pp4Kf.timestamp = 0.0f;
        pp4Kf.postData = new Object[]{"v.t == 1", "v.t == 1", "v.t == 1"};
        pp4Bone.scale.add(pp4Kf);
        preParallel4.boneAnimations.add(pp4Bone);

        RawYsmModel.RawAnimation badTypo = rawClip("jump", 0);
        RawYsmModel.RawBoneAnimation badBone = new RawYsmModel.RawBoneAnimation();
        badBone.boneName = "root";
        RawYsmModel.RawKeyframe badKf = new RawYsmModel.RawKeyframe();
        badKf.timestamp = 0.0f;
        badKf.postData = new Object[]{"o", 0, 0};
        badBone.rotation.add(badKf);
        badTypo.boneAnimations.add(badBone);

        PoseAnimationLibrary lib = HostAnimationAssets.compileLibrary(
                "test:quirks",
                List.of(
                        new HostAnimationAssets.ClipSpec("parallel0", parallel, List.of(), "main", false, false),
                        new HostAnimationAssets.ClipSpec("walk", walk, List.of(), "main", false, false),
                        new HostAnimationAssets.ClipSpec("pre_parallel4", preParallel4, List.of(), "main", false, false),
                        new HostAnimationAssets.ClipSpec("jump", badTypo, List.of(), "main", false, false)
                ),
                skeleton,
                bind);

        assertTrue(lib.hasClip("parallel0"));
        assertTrue(lib.hasClip("walk"));
        assertTrue(lib.hasClip("pre_parallel4"));
        assertTrue(lib.hasClip("jump"));
        assertTrue(lib.hasClip("empty"));
    }

    @Test
    void controllerWithImplicitEmptyAndMissingClipRecoversCleanly() {
        BuiltModel model = simpleModel();
        Skeleton skeleton = HostAnimationAssets.buildSkeleton(model);
        BonePose bind = HostAnimationAssets.buildBindPose(model);

        PoseAnimationLibrary lib = HostAnimationAssets.compileLibrary(
                "test:ctrl",
                List.of(new HostAnimationAssets.ClipSpec("idle", rawClip("idle", 1), List.of(), "main", false, false)),
                skeleton,
                bind);

        RawYsmModel.RawAnimationController raw = new RawYsmModel.RawAnimationController();
        raw.animationName = "player.post_main";
        RawYsmModel.RawControllerState idleState = new RawYsmModel.RawControllerState();
        idleState.name = "default";
        idleState.animations.add(Map.entry("empty", ""));
        idleState.animations.add(Map.entry("nonexistent_clip", ""));
        idleState.transitions.add(Map.entry("idle_s", "ysm.head_yaw&lt0"));
        RawYsmModel.RawControllerState nextState = new RawYsmModel.RawControllerState();
        nextState.name = "idle_s";
        nextState.animations.add(Map.entry("idle", ""));
        raw.states.add(idleState);
        raw.states.add(nextState);

        var spec = new HostAnimationAssets.ControllerSpec(
                raw.animationName, "default", Map.of(), raw);
        PoseControllerDefinition compiled = spec.compile(lib, false);
        assertNotNull(compiled, "controller referencing 'empty' or missing clip must still compile");
    }

    @Test
    void builtinDefaultCompilesAllClipsAndCullsHiddenOutfitsByDefault() throws Exception {
        // Self-contained synthetic multi-outfit model (decoupled from bundled default model assets).
        List<ModelBone> bones = new ArrayList<>();
        List<BuiltModel.BakedBone> bakedBones = new ArrayList<>();
        String[] visibleNames = {"Root", "Body", "Head", "RightArm", "LeftArm", "RightLeg", "LeftLeg"};
        for (String name : visibleNames) {
            bones.add(new ModelBone(name, false, false, false, 0f, 0f, 0f, 0f, 0f, 0f));
            BuiltModel.BakedBone baked = new BuiltModel.BakedBone();
            baked.name = name;
            baked.parentIdx = -1;
            bakedBones.add(baked);
        }
        int hiddenOutfitCount = 260;
        StringBuilder preParallelBonesJson = new StringBuilder();
        for (int i = 0; i < hiddenOutfitCount; i++) {
            String outfitName = "HiddenOutfit_" + i;
            bones.add(new ModelBone(outfitName, false, false, false, 0f, 0f, 0f, 0f, 0f, 0f));
            BuiltModel.BakedBone baked = new BuiltModel.BakedBone();
            baked.name = outfitName;
            baked.parentIdx = -1;
            bakedBones.add(baked);
            if (i > 0) preParallelBonesJson.append(',');
            preParallelBonesJson.append('"').append(outfitName).append("\":{\"scale\":[0,0,0]}");
        }
        BuiltModel m = new BuiltModel(
                bones.toArray(new ModelBone[0]),
                new String[37][0],
                new boolean[3],
                new GeometryDescription("geometry.synthetic_outfit", 64, 64, 1, 1, new double[]{0, 0, 0}),
                new boolean[1]);
        m.bakedBones = bakedBones;

        String animJson = """
                {
                  "format_version": "1.8.0",
                  "animations": {
                    "idle": { "loop": true, "animation_length": 1.0, "bones": { "RightArm": { "rotation": [5, 0, 0] } } },
                    "walk": { "loop": true, "animation_length": 1.0, "bones": { "LeftLeg": { "rotation": [20, 0, 0] } } },
                    "parallel0": { "loop": true, "animation_length": 1.0, "bones": { "Head": { "rotation": [2, 0, 0] } } },
                    "pre_parallel4": { "loop": true, "animation_length": 1.0, "bones": { %s } }
                  }
                }
                """.formatted(preParallelBonesJson.toString());
        var parsed = com.micaftic.morpher.resource.YsmAnimationParsing.parseAnimationFile(
                animJson.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Map<String, HostAnimationAssets.ClipSpec> mainClips = new LinkedHashMap<>();
        parsed.animations.forEach((k, v) -> mainClips.put(k,
                new HostAnimationAssets.ClipSpec(k, v, List.of(), "main", true, false)));

        Skeleton skeleton = HostAnimationAssets.buildSkeleton(m);
        BonePose bind = HostAnimationAssets.buildBindPose(m);
        PoseAnimationLibrary lib = HostAnimationAssets.compileLibrary("test:synthetic_outfits", mainClips.values(), skeleton, bind);

        assertTrue(lib.hasClip("idle"), "idle clip must compile");
        assertTrue(lib.hasClip("walk"), "walk clip must compile");
        assertTrue(lib.hasClip("parallel0"), "parallel0 clip must compile");
        assertTrue(lib.hasClip("pre_parallel4"), "pre_parallel4 clip must compile");

        List<CodedControllerDefinition> defs = new ArrayList<>();
        Map<String, CodedControllerCommand> cmds = new LinkedHashMap<>();
        for (int i = 0; i < 8; i++) {
            String slot = "player.pre_parallel_" + i;
            String clip = "pre_parallel" + i;
            defs.add(CodedControllerDefinition.hostDriven(slot, 0, false));
            if (lib.hasClip(clip)) {
                cmds.put(slot, new CodedControllerCommand(CodedPlayDecision.CONTINUE, clip, CodedLoopMode.LOOP, 0, 1.0, false, false));
            }
        }
        defs.add(CodedControllerDefinition.hostDriven("player.main", 2, false));
        cmds.put("player.main", new CodedControllerCommand(CodedPlayDecision.CONTINUE, "idle", CodedLoopMode.LOOP, 2, 1.0, false, false));
        CodedAnimationCollection col = new CodedAnimationCollection(lib, bind, defs, 12, 42L, Map.of(), MolangHooks.empty());
        var inputs = new SceneInputs(Map.of(), new MolangBindings(Map.of(), Map.of()), true, SceneInputs.SyncMode.HOST, Map.of(), cmds);
        var frame = col.evaluate(1, 0L, inputs, new ScriptBudget(1_000_000, 64, new CancellationToken()));

        var pose = new ModelScenePose(m);
        pose.writeBonePose(frame.pose());
        var mats = AccelerationCapability.computeProvider().evaluateBones(
                m.ensureComputeCache().skeleton,
                SpmCoreBoneMatrixWriter.toBonePose(m.bakedBones, pose.getMatrixData()));
        int visibleBones = 0;
        for (boolean v : mats.visible()) {
            if (v) visibleBones++;
        }
        assertEquals(visibleNames.length, visibleBones,
                "pre_parallel0..7 must cull all hidden outfits, saw " + visibleBones + "/" + m.bakedBones.size());
    }

    @Test
    void parallelProcessorRegistersTimelineOnlyParallelSlots() {
        var timelineOnly = new HostAnimationAssets.ClipSpec("parallel0", rawClip("parallel0", 1), List.of(), "main", false, false);
        assertFalse(timelineOnly.hasKeyframes());
        var rawTl = new RawYsmModel.RawTimelineEvent();
        rawTl.timestamp = 0.0f;
        rawTl.events = List.of("v.x = 1;");
        timelineOnly.raw().timelineEvents = List.of(rawTl);
        assertTrue(timelineOnly.hasTimelineEvents());
        assertFalse(timelineOnly.isEmpty());
    }

    @Test
    void loopingTimelineEventsAtOrPastDurationClampAndCommitState() {
        BuiltModel model = simpleModel();
        Skeleton skeleton = HostAnimationAssets.buildSkeleton(model);
        BonePose bind = HostAnimationAssets.buildBindPose(model);

        RawYsmModel.RawAnimation p4 = new RawYsmModel.RawAnimation();
        p4.name = "parallel4";
        p4.length = 0.01f;
        p4.loopMode = 1;
        RawYsmModel.RawTimelineEvent step = new RawYsmModel.RawTimelineEvent();
        step.timestamp = 0.0f;
        step.events = List.of("v.p1 = v.p0 + 1;");
        RawYsmModel.RawTimelineEvent commit = new RawYsmModel.RawTimelineEvent();
        commit.timestamp = 0.0101f; // >= animation_length (0.01), as authored in 01_taisho_maid..11_salesperson
        commit.events = List.of("v.p0 = v.p1;");
        p4.timelineEvents = List.of(step, commit);

        PoseAnimationLibrary lib = HostAnimationAssets.compileLibrary(
                "test:loop_timeline_clamp",
                List.of(new HostAnimationAssets.ClipSpec("parallel4", p4, List.of(), "main", false, false)),
                skeleton,
                bind);
        List<CodedControllerDefinition> defs = List.of(CodedControllerDefinition.hostDriven("player.parallel_4", 0, true));
        Map<String, CodedControllerCommand> cmds = Map.of(
                "player.parallel_4", new CodedControllerCommand(CodedPlayDecision.CONTINUE, "parallel4", CodedLoopMode.CLIP_DEFAULT, 0, 1.0, false, false));
        CodedAnimationCollection col = new CodedAnimationCollection(lib, bind, defs, 12, 7L, Map.of(), MolangHooks.empty());
        var inputs = new SceneInputs(Map.of(), new MolangBindings(Map.of(), Map.of()), true, SceneInputs.SyncMode.HOST, Map.of(), cmds);
        for (int i = 0; i < 10; i++) {
            col.evaluate(i + 1, i * 16_666_667L, inputs, new ScriptBudget(1_000_000, 64, new CancellationToken()));
        }
        MolangValue p0 = col.typedVariables().get("p0");
        assertNotNull(p0, "clamped commit timeline event must write v.p0");
        assertTrue(p0.number() >= 5.0, "v.p0 must accumulate across cycles instead of staying 0, got " + p0.number());
    }

    @Test
    void dynamicBoneGlowOverridesPropagateThroughScenePoseAndWriter() {
        BuiltModel.BakedBone root = new BuiltModel.BakedBone();
        root.name = "root";
        root.parentIdx = -1;
        root.glow = true;   // static glow bone
        BuiltModel.BakedBone accessory = new BuiltModel.BakedBone();
        accessory.name = "accessory";
        accessory.parentIdx = 0;
        accessory.glow = false;  // static non-glow bone

        ModelBone rootMb = new ModelBone("root", false, false, false, 0, 0, 0, 0, 0, 0);
        rootMb.parentIdx = -1;
        ModelBone accMb = new ModelBone("accessory", false, false, false, 0, 0, 0, 0, 0, 0);
        accMb.parentIdx = 0;
        BuiltModel model = new BuiltModel(
                new ModelBone[]{rootMb, accMb},
                new String[37][0],
                new boolean[3],
                new GeometryDescription("geometry.test", 64, 64, 1, 1, new double[]{0, 0, 0}),
                new boolean[1]
        );
        model.bakedBones = List.of(root, accessory);
        model.bakedBoneOrder = new int[]{0, 1};

        ModelScenePose scenePose = new ModelScenePose(model);
        Skeleton skeleton = HostAnimationAssets.buildSkeleton(model);
        BonePose bind = HostAnimationAssets.buildBindPose(model);

        CoreBoneEffects effects = new CoreBoneEffects();
        BonePose updated = effects.apply(skeleton, bind, List.of(
                new dev.spm.core.scene.EffectCommand(1L, 1L, 1L, 1L, "style", "ysm.bone_glow", Map.of(), List.of(MolangValue.text("root"), MolangValue.number(-1.0))),
                new dev.spm.core.scene.EffectCommand(1L, 1L, 1L, 2L, "style", "ysm.bone_glow", Map.of(), List.of(MolangValue.text("accessory"), MolangValue.number(15.0)))
        ));
        scenePose.writeBonePose(updated);

        float[] state = scenePose.getAbsPivotData();
        int ambientLight = 0x00400040;
        assertFalse(SpmCoreBoneMatrixWriter.isBoneGlowing(model.bakedBones.get(0), 0, state),
                "ysm.bone_glow(root, -1) must turn off static glow");
        assertEquals(ambientLight,
                SpmCoreBoneMatrixWriter.resolveBonePackedLight(model.bakedBones.get(0), 0, state, ambientLight, false));
        assertTrue(SpmCoreBoneMatrixWriter.isBoneGlowing(model.bakedBones.get(1), 1, state),
                "ysm.bone_glow(accessory, 15) must enable dynamic glow");
        assertEquals(SpmCoreBoneMatrixWriter.FULL_BRIGHT_LIGHT,
                SpmCoreBoneMatrixWriter.resolveBonePackedLight(model.bakedBones.get(1), 1, state, ambientLight, false));
    }

    @Test
    void geometryBakerDisablesBackfaceCullForNegativeSizedAndZeroThicknessCubesWithoutLeaking() {
        RawYsmModel.RawGeometry geo = new RawYsmModel.RawGeometry();
        RawYsmModel.RawBone bone = new RawYsmModel.RawBone();
        bone.name = "head";

        // 1) Normal 6-face outward-wound cube (allCutout=true): cullable=true
        RawYsmModel.RawCube normalBefore = new RawYsmModel.RawCube();
        for (int i = 0; i < 6; i++) {
            RawYsmModel.RawFace f = new RawYsmModel.RawFace();
            f.normal[2] = 1.0f;
            float z = i * 0.5f;
            f.positions[0] = new float[]{0, 0, z};
            f.positions[1] = new float[]{1, 0, z};
            f.positions[2] = new float[]{1, 1, z};
            f.positions[3] = new float[]{0, 1, z};
            normalBefore.faces.add(f);
        }

        // 2) Negative-sized face (cross product opposes normal): cullable=false
        RawYsmModel.RawCube negativeCube = new RawYsmModel.RawCube();
        RawYsmModel.RawFace negFace = new RawYsmModel.RawFace();
        negFace.normal[2] = 1.0f;
        negFace.positions[0] = new float[]{0, 0, 0};
        negFace.positions[1] = new float[]{0, 1, 0};
        negFace.positions[2] = new float[]{1, 1, 0};
        negFace.positions[3] = new float[]{1, 0, 0};
        negativeCube.faces.add(negFace);

        // 3) Normal cube after negative cube: must NOT inherit cullable=false
        RawYsmModel.RawCube normalAfter = new RawYsmModel.RawCube();
        for (int i = 0; i < 6; i++) {
            RawYsmModel.RawFace f = new RawYsmModel.RawFace();
            f.normal[2] = 1.0f;
            float z = 2.0f + i * 0.5f;
            f.positions[0] = new float[]{0, 0, z};
            f.positions[1] = new float[]{1, 0, z};
            f.positions[2] = new float[]{1, 1, z};
            f.positions[3] = new float[]{0, 1, z};
            normalAfter.faces.add(f);
        }

        bone.cubes.add(normalBefore);
        bone.cubes.add(negativeCube);
        bone.cubes.add(normalAfter);
        geo.bones.add(bone);

        GeometryDescription desc = new GeometryDescription("geometry.test_cull", 64, 64, 1, 1, new double[]{0, 0, 0});
        BuiltModel baked = com.micaftic.morpher.resource.bundle.GeometryBaker.buildMesh(geo, desc, 1, null, true);
        assertEquals(1, baked.bakedBones.size());
        var cubes = baked.bakedBones.get(0).cubes;
        assertEquals(3, cubes.size());
        assertTrue(cubes.get(0).cullable, "normal opaque cube should remain cullable");
        assertFalse(cubes.get(1).cullable, "negative-sized cube must disable backface culling");
        assertTrue(cubes.get(2).cullable, "normal cube after negative-sized cube must still be cullable");
    }

    @Test
    void walkingFrameStatePreventsTwitchFromLeakedAirborneGravityAndLerpJitter() {
        // 1) Opposite-direction lerp/correction delta must fall back to real forward tickDelta so ysm.input_vertical stays > 0.
        net.minecraft.world.phys.Vec3 resolved = HostEntityFrameState.resolvePositionDelta(
                new net.minecraft.world.phys.Vec3(-0.005, 0.0, 0.0),
                new net.minecraft.world.phys.Vec3(0.215, 0.0, 0.0),
                new net.minecraft.world.phys.Vec3(0.118, 0.0, 0.0),
                0.02f,
                false);
        assertEquals(0.215, resolved.x, 1.0e-6, "opposite-direction lerp glitch must fall back to forward tickDelta");

        // 2) Active movement input bridges a single zero-delta hiccup while releasing keys stops immediately.
        assertTrue(HostEntityFrameState.resolveGroundSpeed(0.0f, 0.0f, 0.0f, 0.6f, 0.6f, false, true) > 0.05f,
                "active movement input must bridge a 1-tick speed drop while mid-stride");
        assertTrue(HostEntityFrameState.resolveGroundSpeed(0.0f, 0.0f, 0.0f, 0.6f, 0.6f, false, false) <= 0.05f,
                "releasing movement keys must stay <= 0.05 so WALK transitions cleanly to IDLE");

        // 3) Leaked onGround=false gravity accumulator (-0.1552) with zero actual vertical displacement must NOT fabricate a -3.1 b/s fall.
        assertEquals(0.0f, HostEntityFrameState.resolveVerticalSpeed(0.0, 0.02f, -0.1552, 0.0, false, 0.0), 1.0e-4f);
        // Genuine jump take-off (+0.42) and genuine fall (actual drop or fallDistance > 0.25) still report vertical speed.
        assertEquals(8.4f, HostEntityFrameState.resolveVerticalSpeed(0.0, 0.02f, 0.42, 0.0, false, 0.0), 1.0e-3f);
        assertEquals(-3.104f, HostEntityFrameState.resolveVerticalSpeed(0.0, 0.02f, -0.1552, -0.0784, false, 0.0), 1.0e-3f);
        assertEquals(-3.104f, HostEntityFrameState.resolveVerticalSpeed(0.0, 0.02f, -0.1552, 0.0, false, 0.4), 1.0e-3f);
    }

    // ---------------------------------------------------------------------------------------------
    // Locomotion cross-fade: the pose seen by a render frame must stay between the two clip poses.
    //
    // The main/parallel slots now cross-fade for 2 ticks on authored sources (PlayerAnimationController
    // .AUTHORED_LOCOMOTION_TRANSITION_TICKS). Two layers describe that fade: the core's BEGINNING blend
    // inside CodedPlayback, and the host's render-frame interpolation in
    // HostAnimationProcessor.interpolatedSubStepPose. This test walks the whole path — commands with a
    // 2-tick transition -> CodedAnimationCollection -> stepped poses -> host sub-step interpolation —
    // and asserts the arm never leaves the range spanned by the idle and walk poses at any render frame.
    // ---------------------------------------------------------------------------------------------

    private static final long STEP_NANOS = 16_666_667L;

    /** Euler triple of one bone out of a pose, in radians. */
    private static float[] boneRotation(BonePose pose, int boneIndex) {
        float[] rotations = pose.rotations();
        int offset = boneIndex * 3;
        return new float[]{rotations[offset], rotations[offset + 1], rotations[offset + 2]};
    }

    /** ZYX Euler (radians) -> quaternion {x, y, z, w}; mirrors HostAnimationProcessor.eulerToQuaternion. */
    private static double[] eulerToQuaternion(float[] euler) {
        double hx = euler[0] / 2.0;
        double hy = euler[1] / 2.0;
        double hz = euler[2] / 2.0;
        double cx = Math.cos(hx), sx = Math.sin(hx);
        double cy = Math.cos(hy), sy = Math.sin(hy);
        double cz = Math.cos(hz), sz = Math.sin(hz);
        return new double[]{
                cz * cy * sx - sz * sy * cx,
                cz * sy * cx + sz * cy * sx,
                sz * cy * cx - cz * sy * sx,
                cz * cy * cx + sz * sy * sx
        };
    }

    /** Quaternion -> ZYX Euler (radians); mirrors the extraction in HostAnimationProcessor.nlerpEuler. */
    private static float[] quaternionToEuler(double[] q) {
        double x = q[0], y = q[1], z = q[2], w = q[3];
        return new float[]{
                (float) Math.atan2(2.0 * (y * z + w * x), 1.0 - 2.0 * (x * x + y * y)),
                (float) Math.asin(Math.max(-1.0, Math.min(1.0, 2.0 * (w * y - x * z)))),
                (float) Math.atan2(2.0 * (x * y + w * z), 1.0 - 2.0 * (y * y + z * z))
        };
    }

    /** Normalised quaternion lerp of two Euler triples; mirrors HostAnimationProcessor.nlerpEuler. */
    private static float[] hostSubStepLerp(float[] start, float[] end, float alpha) {
        double[] a = eulerToQuaternion(start);
        double[] b = eulerToQuaternion(end);
        double dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3];
        double sign = dot < 0.0 ? -1.0 : 1.0;
        double x = a[0] * (1.0 - alpha) + b[0] * alpha * sign;
        double y = a[1] * (1.0 - alpha) + b[1] * alpha * sign;
        double z = a[2] * (1.0 - alpha) + b[2] * alpha * sign;
        double w = a[3] * (1.0 - alpha) + b[3] * alpha * sign;
        double norm = Math.sqrt(x * x + y * y + z * z + w * w);
        return quaternionToEuler(new double[]{x / norm, y / norm, z / norm, w / norm});
    }

    /** The pre-fix host path: straight line through the three Euler components. */
    private static float[] straightEulerLerp(float[] start, float[] end, float alpha) {
        return new float[]{
                start[0] + (end[0] - start[0]) * alpha,
                start[1] + (end[1] - start[1]) * alpha,
                start[2] + (end[2] - start[2]) * alpha
        };
    }

    /** Angle between two rotations given as Euler triples, in radians. */
    private static double rotationAngleBetween(float[] a, float[] b) {
        double[] qa = eulerToQuaternion(a);
        double[] qb = eulerToQuaternion(b);
        double dot = Math.abs(qa[0] * qb[0] + qa[1] * qb[1] + qa[2] * qb[2] + qa[3] * qb[3]);
        return 2.0 * Math.acos(Math.min(1.0, dot));
    }

    @Test
    void locomotionCrossFadeStaysInsideTheEndpointRangeAtEveryRenderFrame() {
        BuiltModel.BakedBone root = new BuiltModel.BakedBone();
        root.name = "root";
        root.parentIdx = -1;
        BuiltModel.BakedBone rightArm = new BuiltModel.BakedBone();
        rightArm.name = "RightArm";
        rightArm.parentIdx = 0;
        ModelBone rootBone = new ModelBone("root", false, false, false, 0, 0, 0, 0, 0, 0);
        rootBone.parentIdx = -1;
        ModelBone rightArmBone = new ModelBone("RightArm", false, false, false, 0, 0, 0, 0, 0, 0);
        rightArmBone.parentIdx = 0;
        BuiltModel model = new BuiltModel(
                new ModelBone[]{rootBone, rightArmBone},
                new String[37][0],
                new boolean[3],
                new GeometryDescription("geometry.locomotion", 64, 64, 1, 1, new double[]{0, 0, 0}),
                new boolean[1]);
        model.bakedBones = List.of(root, rightArm);
        model.bakedBoneOrder = new int[]{0, 1};

        // Idle and walk carry the measured steady-state arm pitches (0.7 / 0.6 rad) plus a coupled roll
        // and yaw, because a pure single-axis pair cannot show the difference between an Euler straight
        // line and a quaternion arc at all.
        String animJson = """
                {
                  "format_version": "1.8.0",
                  "animations": {
                    "idle": { "loop": true, "animation_length": 1.0,
                              "bones": { "RightArm": { "rotation": [40, 25, 10] } } },
                    "walk": { "loop": true, "animation_length": 1.0,
                              "bones": { "RightArm": { "rotation": [34, -20, -8] } } }
                  }
                }
                """;
        var parsed = com.micaftic.morpher.resource.YsmAnimationParsing.parseAnimationFile(
                animJson.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Map<String, HostAnimationAssets.ClipSpec> clips = new LinkedHashMap<>();
        parsed.animations.forEach((name, raw) -> clips.put(name,
                new HostAnimationAssets.ClipSpec(name, raw, List.of(), "main", true, false)));
        Skeleton skeleton = HostAnimationAssets.buildSkeleton(model);
        BonePose bind = HostAnimationAssets.buildBindPose(model);
        PoseAnimationLibrary lib = HostAnimationAssets.compileLibrary("test:locomotion", clips.values(), skeleton, bind);
        assertTrue(lib.hasClip("idle") && lib.hasClip("walk"), "fixture clips must compile");

        int armBone = skeleton.names().indexOf("RightArm");
        assertTrue(armBone >= 0, "RightArm must be in the compiled skeleton");

        double transitionTicks = com.micaftic.morpher.client.animation.controller.PlayerAnimationController
                .AUTHORED_LOCOMOTION_TRANSITION_TICKS;
        List<CodedControllerDefinition> defs = List.of(
                CodedControllerDefinition.hostDriven("player.main", transitionTicks, false));
        CodedAnimationCollection col = new CodedAnimationCollection(
                lib, bind, defs, 12, 42L, Map.of(), MolangHooks.empty());

        ScriptBudget budget = new ScriptBudget(1_000_000, 64, new CancellationToken());

        // 1) Settle on idle with the historical hard cut.
        BonePose idlePose = null;
        long frame = 0;
        for (int i = 0; i < 6; i++) {
            Map<String, CodedControllerCommand> cmds = Map.of("player.main", new CodedControllerCommand(
                    CodedPlayDecision.CONTINUE, "idle", CodedLoopMode.LOOP, 0.0, 1.0, false, false));
            SceneInputs inputs = new SceneInputs(Map.of(), new MolangBindings(Map.of(), Map.of()), true,
                    SceneInputs.SyncMode.HOST, Map.of(), cmds);
            var evaluated = col.evaluate(++frame, i * STEP_NANOS, inputs, budget);
            if (i == 5) {
                idlePose = evaluated.pose();
            }
        }
        assertNotNull(idlePose);
        float[] idle = boneRotation(idlePose, armBone);

        // 2) Switch to walk with the shipped 2-tick transition and collect every stepped pose.
        List<BonePose> stepped = new ArrayList<>();
        long baseFrame = frame;
        for (int i = 6; i < 6 + 14; i++) {
            Map<String, CodedControllerCommand> cmds = Map.of("player.main", new CodedControllerCommand(
                    CodedPlayDecision.CONTINUE, "walk", CodedLoopMode.LOOP, transitionTicks, 1.0, false, false));
            SceneInputs inputs = new SceneInputs(Map.of(), new MolangBindings(Map.of(), Map.of()), true,
                    SceneInputs.SyncMode.HOST, Map.of(), cmds);
            var evaluated = col.evaluate(baseFrame + (i - 5), i * STEP_NANOS, inputs, budget);
            if (i >= 6) {
                stepped.add(evaluated.pose());
            }
        }
        assertFalse(stepped.isEmpty());
        float[] walk = boneRotation(stepped.get(stepped.size() - 1), armBone);

        float[] low = new float[3];
        float[] high = new float[3];
        for (int axis = 0; axis < 3; axis++) {
            low[axis] = Math.min(idle[axis], walk[axis]);
            high[axis] = Math.max(idle[axis], walk[axis]);
        }
        float tolerance = 1.0e-3f;

        // 3) Every stepped pose, and every render frame the host can synthesize between two stepped
        //    poses, must stay inside that range.
        float[] worst = new float[3];
        BonePose previous = null;
        double maxStraightLineDeviation = 0.0;
        double endpointPairDeviation = 0.0;
        for (BonePose pose : stepped) {
            float[] steppedRotation = boneRotation(pose, armBone);
            for (int axis = 0; axis < 3; axis++) {
                float overshoot = steppedRotation[axis] - high[axis];
                float undershoot = low[axis] - steppedRotation[axis];
                worst[axis] = Math.max(worst[axis], Math.max(overshoot, undershoot));
            }
            if (previous != null) {
                float[] from = boneRotation(previous, armBone);
                float[] to = steppedRotation;
                for (int step = 1; step < 10; step++) {
                    float alpha = step / 10.0f;
                    float[] subStep = hostSubStepLerp(from, to, alpha);
                    float[] straight = straightEulerLerp(from, to, alpha);
                    maxStraightLineDeviation = Math.max(maxStraightLineDeviation,
                            rotationAngleBetween(straight, subStep));
                    for (int axis = 0; axis < 3; axis++) {
                        worst[axis] = Math.max(worst[axis],
                                Math.max(subStep[axis] - high[axis], low[axis] - subStep[axis]));
                    }
                }
            }
            previous = pose;
        }
        // How far the pre-fix per-axis Euler path would sit off the quaternion arc across the whole
        // idle -> walk switch (the single-step case a hard cut produced every time).
        for (int step = 1; step < 10; step++) {
            float alpha = step / 10.0f;
            endpointPairDeviation = Math.max(endpointPairDeviation,
                    rotationAngleBetween(straightEulerLerp(idle, walk, alpha), hostSubStepLerp(idle, walk, alpha)));
        }
        System.out.printf(
                "[SM-ANIM] locomotion cross-fade (%.1f ticks): idle=%s walk=%s worst overshoot=%s "
                        + "per-step straight-vs-arc=%.4f rad endpoint-pair straight-vs-arc=%.4f rad%n",
                transitionTicks, java.util.Arrays.toString(idle), java.util.Arrays.toString(walk),
                java.util.Arrays.toString(worst), maxStraightLineDeviation, endpointPairDeviation);

        for (int axis = 0; axis < 3; axis++) {
            assertTrue(worst[axis] <= tolerance,
                    "arm axis " + axis + " left the idle/walk range by " + worst[axis] + " rad; idle="
                            + java.util.Arrays.toString(idle) + " walk=" + java.util.Arrays.toString(walk)
                            + " range=[" + low[axis] + ", " + high[axis] + "]");
        }
    }
}
