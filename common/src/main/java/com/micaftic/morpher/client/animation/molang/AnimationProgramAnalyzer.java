package com.micaftic.morpher.client.animation.molang;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationControllerSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostMolangScript;
import dev.spm.core.scene.MolangBindings.Call;
import dev.spm.core.scene.MolangProgram;
import dev.spm.core.scene.program.AnimationProgramAnalyzer.Binding;
import dev.spm.core.scene.program.ProgramClipInput;
import dev.spm.core.scene.program.ProgramControllerInput;
import dev.spm.core.scene.program.ProgramControllerInput.*;
import dev.spm.core.scene.program.ProgramModelInput;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/** Converts host assets and restores script identity. Core owns all static semantics. */
public final class AnimationProgramAnalyzer {
    private AnimationProgramAnalyzer() {}

    public record Facts(
            Set<String> reads,
            Set<String> writes,
            Set<String> physicsNodes,
            Map<String, String> inputs,
            Map<String, String> times,
            List<String> reasons,
            boolean unknownEffect) {
        public Facts {
            reads = Set.copyOf(reads);
            writes = Set.copyOf(writes);
            physicsNodes = Set.copyOf(physicsNodes);
            inputs = Map.copyOf(inputs);
            times = Map.copyOf(times);
            reasons = List.copyOf(reasons);
        }
    }

    public static Facts inspect(HostMolangScript script) {
        var f = script == null ? dev.spm.core.scene.program.AnimationProgramAnalyzer.inspect(null)
                : script.analysis().facts();
        return new Facts(f.reads(), f.writes(), f.physicsNodes(), f.inputs(), f.times(), f.reasons(), f.unknownEffect());
    }

    public static List<Call> literalCalls(@Nullable HostMolangScript script, String scope) {
        return script == null ? List.of() : script.analysis().literalCalls(scope);
    }

    private static final class Scripts {
        final Binding binding = new Binding();
        final Map<HostMolangScript, String> keys = new IdentityHashMap<>();
        final Map<MolangProgram, HostMolangScript> originals = new IdentityHashMap<>();

        String key(HostMolangScript script) {
            if (script == null) return null;
            return keys.computeIfAbsent(script, value -> {
                String id = Integer.toString(keys.size());
                value.register(binding, id);
                if (value.coreProgram() != null) originals.put(value.coreProgram(), value);
                return id;
            });
        }

        List<String> keys(List<HostMolangScript> values) {
            return values.stream().map(this::key).toList();
        }
    }

    public static List<AnimationProgramPlan.Diagnostic> bind(
            Map<String, AnimationClipSet> files,
            List<AnimationControllerSet> controllerFiles,
            Map<String, HostMolangScript> functions,
            String modelId) {
        return bind(files, controllerFiles, functions, modelId, List.of());
    }

    public static List<AnimationProgramPlan.Diagnostic> bind(
            Map<String, AnimationClipSet> files,
            List<AnimationControllerSet> controllerFiles,
            Map<String, HostMolangScript> functions,
            String modelId,
            List<HostMolangScript> externalControls) {
        Scripts scripts = new Scripts();
        Map<String, ClipSpec> clips = new LinkedHashMap<>();
        Map<String, List<HostMolangScript>> statements = new LinkedHashMap<>();
        List<ProgramClipInput> inputs = new ArrayList<>();
        files.forEach((file, set) -> set.getAnimations().values().forEach(clip -> {
            clip.setProgramPlan(null);
            String resource = file + "/" + clip.name();
            clips.put(resource, clip);
            var raw = clip.raw();
            List<HostMolangScript> lines = new ArrayList<>();
            boolean delayed = false;
            if (clip.hasTimelineEvents() && raw.timelineEvents != null) {
                for (var event : raw.timelineEvents) {
                    delayed |= event.timestamp != 0;
                    if (event.events != null) {
                        for (String line : event.events) lines.add(HostMolangScript.compile(line));
                    }
                }
            }
            statements.put(resource, lines);
            var input = new ProgramClipInput(resource, clip.name(), clip.lengthSeconds(), clip.loopMode(),
                    clip.isStableKipfelAttachments(), delayed, raw.soundEffects != null && !raw.soundEffects.isEmpty(),
                    scripts.keys(lines), scripts.keys(clip.programExpressions()), List.of());
            scripts.binding.timeline(input, clip.timelineStart(), clip.timelineEnd());
            inputs.add(input);
        }));
        List<ProgramControllerInput> controllers = new ArrayList<>();
        for (var file : controllerFiles) {
            for (var controller : file.getAnimationControllers().values()) {
                List<StateInput> states = new ArrayList<>();
                for (var state : controller.states().values()) {
                    states.add(new StateInput(state.name(), scripts.keys(state.onEntry()), scripts.keys(state.onExit()),
                            state.animations().stream().map(a -> new BlendWeight(a.animationName(), scripts.key(a.weight()))).toList(),
                            state.transitions().stream().map(t -> new Transition(t.targetState(), scripts.key(t.condition()))).toList(),
                            state.animations().stream().map(a -> a.animationName()).toList()));
                }
                controllers.add(new ProgramControllerInput(controller.name(), controller.initialState(), states));
            }
        }
        Map<String, String> fn = new LinkedHashMap<>();
        functions.forEach((name, script) -> fn.put(name, scripts.key(script)));
        var model = new ProgramModelInput(inputs, controllers, fn, scripts.keys(externalControls));
        var result = dev.spm.core.scene.program.AnimationProgramAnalyzer.bind(
                model, modelId, YesSteveModel.LOGGER::info, scripts.binding);
        scripts.keys.forEach((script, key) -> script.installAnalysis(scripts.binding.summary(key)));
        result.plans().forEach((resource, plan) -> clips.get(resource).setProgramPlan(new AnimationProgramPlan(
                resource, plan.animationName(), plan.period(), statements.get(resource), plan.reads(), plan.writes(),
                plan.physicsNodes(), plan.inputs(), plan.times(),
                plan.poseExpressions().stream().map(scripts.originals::get).toList(),
                AnimationProgramPlan.Phase.TIMELINE_START, AnimationProgramPlan.Recovery.REBUILD_PHYSICS_AND_OVERWRITE)));
        return result.diagnostics().stream().map(d -> new AnimationProgramPlan.Diagnostic(d.resource(), d.period(),
                d.reads(), d.writes(), d.physicsNodes(), AnimationProgramPlan.Phase.TIMELINE_START, d.reasons())).toList();
    }
}
