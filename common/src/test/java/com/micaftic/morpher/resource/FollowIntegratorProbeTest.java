package com.micaftic.morpher.resource;

import com.micaftic.morpher.client.ClientModelInfo;
import com.micaftic.morpher.client.animation.molang.AnimationProgramAnalyzer;
import com.micaftic.morpher.client.core.AnimationDecodeLimitsPolicy;
import com.micaftic.morpher.client.core.HostAnimationAssets;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.model.MainModelData;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.resource.bundle.ClientModelBundleAssembler;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.Skeleton;
import dev.spm.core.scene.CodedAnimationCollection;
import dev.spm.core.scene.CodedControllerCommand;
import dev.spm.core.scene.CodedControllerDefinition;
import dev.spm.core.scene.CodedLoopMode;
import dev.spm.core.scene.CodedPlayDecision;
import dev.spm.core.scene.CodedPoseFrame;
import dev.spm.core.scene.MolangBindings;
import dev.spm.core.scene.MolangHooks;
import dev.spm.core.scene.MolangValue;
import dev.spm.core.scene.MolangVariableScope;
import dev.spm.core.scene.PoseAnimationLibrary;
import dev.spm.core.scene.SceneInputs;
import dev.spm.core.scene.ScriptBudget;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Numeric probe for the detached-follower integrator ({@code follow_animation}).
 *
 * <p>The clip is a closed feedback loop written in Molang: it reads its own bone's absolute pivot
 * through {@code ysm.bone_pivot_abs('6axis')}, converts it to a world position by adding
 * {@code q.position(...)}, then writes that world position back into the bone's {@code position}. In game
 * the result was "the vacuum robot moves, but runs away" — which is exactly the signature of that loop
 * being unstable. This test evaluates the real clip on the real skeleton and prints the loop state per
 * step, so the divergence (or convergence) is measured instead of guessed.</p>
 *
 * <p>Runs on the corpus pack; skipped automatically when the pack is absent. Set
 * {@code SPM_FOLLOW_PACK} to point at another {@code .ysm}.</p>
 */
class FollowIntegratorProbeTest {

    private static final String DEFAULT_PACK = "D:/SparkleMorpher/TestModel/临战爱丽丝.ysm";
    private static final String CLIP = "follow_animation";
    private static final String DRONE_BONE = "6axis";
    private static final int STEPS = 120;
    private static final long STEP_NANOS = 16_666_667L;
    /** Standing player; a non-zero world position is what the integrator bootstraps from. */
    private static final double PLAYER_X = 100.0;
    private static final double PLAYER_Y = 64.0;
    private static final double PLAYER_Z = -50.0;

    @Test
    void followerLoopIsStable() throws Exception {
        Path pack = Path.of(env("SPM_FOLLOW_PACK", DEFAULT_PACK));
        if (!Files.isRegularFile(pack)) {
            System.out.println("[FOLLOW] skipped: pack not found at " + pack);
            return;
        }
        Setup setup = build(pack);
        if (setup.droneIndex < 0) {
            System.out.println("[FOLLOW] skipped: pack has no bone " + DRONE_BONE);
            return;
        }
        System.out.println("[FOLLOW] libraryClips=" + setup.library.names().size()
                + " hasClip=" + setup.library.hasClip(CLIP)
                + " followLike=" + setup.library.names().stream()
                        .filter(n -> n.toLowerCase(java.util.Locale.ROOT).contains("follow"))
                        .limit(5).toList());
        System.out.println("[FOLLOW] pack=" + setup.name + " bones=" + setup.bones
                + " droneIndex=" + setup.droneIndex + " clip=" + CLIP);


        List<CodedControllerDefinition> defs = List.of(
                CodedControllerDefinition.hostDriven("player.follow_animation", 0.0, false));
        Map<String, CodedControllerCommand> commands = Map.of("player.follow_animation",
                new CodedControllerCommand(CodedPlayDecision.CONTINUE, CLIP, CodedLoopMode.LOOP, 0.0, 1.0, false, false));

        CodedAnimationCollection collection = new CodedAnimationCollection(
                setup.library, setup.bindPose, defs, 12, 0x5EEDL, setup.functions, MolangHooks.empty(),
                new MolangVariableScope());

        Map<String, Double> queries = new HashMap<>();
        queries.put("body_y_rotation", 30.0);
        queries.put("delta_time", 1.0 / 60.0);
        queries.put("is_on_ground", 1.0);

        // Loop state: the drone's own absolute pivot, in model pixels, exactly as the host feeds it back
        // through ysm.bone_pivot_abs on the next frame.
        // Patched host semantics: the locator reports the bone anchor in its PARENT frame, so the bone own
        // animated position is not part of the value fed back into the clip. 6axis is a root bone, so its
        // anchor is its pivot and stays constant frame to frame.
        double absX = -setup.skeleton.pivot(setup.droneIndex, 0) * 16.0;
        double absY = setup.skeleton.pivot(setup.droneIndex, 1) * 16.0;
        double absZ = setup.skeleton.pivot(setup.droneIndex, 2) * 16.0;
        double lastRadius = 0;
        double previousRadius = 0;
        for (int step = 0; step < STEPS; step++) {
            double pivotX = absX;
            double pivotY = absY;
            double pivotZ = absZ;
            Map<String, MolangBindings.Provider> providers = new LinkedHashMap<>();
            providers.put("ysm.bone_pivot_abs", (name, arguments, occurrence, scope) -> newVector(pivotX, pivotY, pivotZ));
            providers.put("query.position", (name, arguments, occurrence, scope) -> newVector(PLAYER_X, PLAYER_Y, PLAYER_Z));
            providers.put("query.position_delta", (name, arguments, occurrence, scope) -> newVector(0, 0, 0));
            CodedPoseFrame frame = collection.evaluate(9000L + step, step * STEP_NANOS,
                    new SceneInputs(queries, new MolangBindings(Map.of(), Map.of(), providers), true,
                            SceneInputs.SyncMode.HOST, Map.of(), commands),
                    new ScriptBudget(4_000_000, 64, new dev.spm.core.api.CancellationToken()));
            BonePose pose = frame.pose();
            float[] translations = pose.translations();
            // BonePose translations are blocks; the locator buffer reports model pixels with X negated.
            float tx = translations[setup.droneIndex * 3] * 16.0f;
            float ty = translations[setup.droneIndex * 3 + 1] * 16.0f;
            float tz = translations[setup.droneIndex * 3 + 2] * 16.0f;
            previousRadius = lastRadius;
            lastRadius = Math.hypot(tx, tz);
            if (step < 3) {
                int nonZero = 0;
                for (int i = 0; i < translations.length; i++) {
                    if (translations[i] != 0.0f) nonZero++;
                }
                System.out.println("[FOLLOW] step=" + step + " vars=" + frame.variables().size()
                        + " controllers=" + frame.controllers()
                        + " nonZeroTranslations=" + nonZero + "/" + translations.length);
            }
            if (step % 10 == 0 || step == STEPS - 1) {
                System.out.printf("[FOLLOW] step=%3d drone=(%9.2f,%9.2f,%9.2f) r=%9.2f follow_x=%s follow_z=%s%n",
                        step, tx, ty, tz, lastRadius,
                        valueOf(frame, "v.follow_6axis_x"), valueOf(frame, "v.follow_6axis_z"));
            }
        }
        System.out.printf("[FOLLOW] end r=%.2f px (previous %.2f) — %s%n", lastRadius, previousRadius,
                lastRadius <= 256.0 ? "STABLE (within a body length)" : "DIVERGED (follower ran away)");
    }
    // ------------------------------------------------------------------ helpers

    private static MolangValue newVector(double x, double y, double z) {
        return MolangValue.struct(Map.of(
                "x", MolangValue.number(x),
                "y", MolangValue.number(y),
                "z", MolangValue.number(z)));
    }

    private static String valueOf(CodedPoseFrame frame, String name) {
        Double value = frame.variables().get(name);
        if (value == null && name.startsWith("v.")) {
            value = frame.variables().get(name.substring(2));
        }
        return value == null ? "-" : String.format("%.2f", value);
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private record Setup(String name, int bones, int droneIndex, Skeleton skeleton, BonePose bindPose,
                         PoseAnimationLibrary library, List<MolangBindings.Call> calls,
                         Map<String, dev.spm.core.scene.MolangProgram> functions) {
    }

    private static Setup build(Path file) throws Exception {
        byte[] data = Files.readAllBytes(file);
        RawYsmModel raw = MemoryModelParser.parseLegacy(data, file.getFileName().toString());
        String name = raw.modelId == null || raw.modelId.isBlank() ? file.getFileName().toString() : raw.modelId;
        Map<String, dev.spm.core.scene.MolangProgram> functions = new LinkedHashMap<>();
        ClientModelInfo info = ClientModelBundleAssembler.buildParsedBundle(raw, name);
        MainModelData mainData = info.getMainModelData();
        if (info.getExtraResources() != null) {
            info.getExtraResources().getFunctions().forEach((key, value) -> {
                if (value != null && value.coreProgram() != null) {
                    functions.put(key, value.coreProgram());
                }
            });
        }
        BuiltModel mesh = mainData.getModels().isEmpty() ? null : mainData.getModels().get(0);
        Map<String, ClipSpec> merged = mergeClips(mainData);
        Skeleton skeleton = HostAnimationAssets.buildSkeleton(mesh);
        BonePose bindPose = HostAnimationAssets.buildBindPose(mesh);
        PoseAnimationLibrary library = HostAnimationAssets.compileLibrary("ysm:main", merged, skeleton, bindPose,
                AnimationDecodeLimitsPolicy.limitsForModelId(name));

        int droneIndex = -1;
        for (int i = 0; i < mesh.bakedBones.size(); i++) {
            if (DRONE_BONE.equals(mesh.bakedBones.get(i).name)) {
                droneIndex = i;
                break;
            }
        }

        List<MolangBindings.Call> calls = new ArrayList<>();
        ClipSpec clip = merged.get(CLIP);
        if (clip != null) {
            for (var script : clip.programExpressions()) {
                AnimationProgramAnalyzer.literalCalls(script, "").forEach(calls::add);
            }
        }
        return new Setup(name, skeleton.boneCount(), droneIndex, skeleton, bindPose, library, calls, functions);
    }

    private static Map<String, ClipSpec> mergeClips(MainModelData mainData) {
        Map<String, ClipSpec> merged = new LinkedHashMap<>();
        for (String source : new String[]{"main", "fp_arm"}) {
            AnimationClipSet set = mainData.getAnimations().get(source);
            if (set != null) {
                merged.putAll(set.getAnimations());
            }
        }
        for (Map.Entry<String, AnimationClipSet> entry : mainData.getAnimations().entrySet()) {
            if ("main".equals(entry.getKey()) || "fp_arm".equals(entry.getKey())) {
                continue;
            }
            for (Map.Entry<String, ClipSpec> clip : entry.getValue().getAnimations().entrySet()) {
                merged.putIfAbsent(clip.getKey(), clip.getValue());
            }
        }
        return merged;
    }
}
