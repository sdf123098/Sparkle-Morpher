package com.micaftic.morpher.resource;

import com.micaftic.morpher.client.ClientModelInfo;
import com.micaftic.morpher.client.animation.molang.AnimationProgramAnalyzer;
import com.micaftic.morpher.client.core.AnimationDecodeLimitsPolicy;
import com.micaftic.morpher.client.core.HostAnimationAssets;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationControllerSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.client.core.HostAnimationProcessor;
import com.micaftic.morpher.client.core.HostAnimationStepBudget;
import com.micaftic.morpher.client.core.TimelineBudgetBridge;
import com.micaftic.morpher.client.model.MainModelData;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.legacy.compat.LegacyCompatModelFormat;
import com.micaftic.morpher.resource.bundle.AnimationMapper;
import com.micaftic.morpher.resource.bundle.ClientModelBundleAssembler;
import com.micaftic.morpher.resource.bundle.GeometryBaker;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.Skeleton;
import dev.spm.core.scene.CodedAnimationCollection;
import dev.spm.core.scene.CodedControllerCommand;
import dev.spm.core.scene.CodedControllerDefinition;
import dev.spm.core.scene.CodedLoopMode;
import dev.spm.core.scene.CodedPlayDecision;
import dev.spm.core.scene.CodedPoseFrame;
import dev.spm.core.scene.MolangBindings;
import dev.spm.core.scene.MolangException;
import dev.spm.core.scene.MolangHooks;
import dev.spm.core.scene.MolangValue;
import dev.spm.core.scene.MolangVariableScope;
import dev.spm.core.scene.PoseAnimationLibrary;
import dev.spm.core.scene.SceneInputs;
import dev.spm.core.scene.ScriptBudget;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Frame-cost bench that reproduces the <b>in-game</b> conditions of the 火花 v1.0 report
 * (70–95 ms per render frame vs 3.9 ms in the 8-slot harness) instead of the harness' 60 Hz
 * single-step baseline, and attributes the difference with numbers rather than guesses.
 *
 * <p>The harness runs 8 slots and one 60 Hz step per frame; production runs 18–20 slots and, at
 * 12 FPS, several 60 Hz steps per render frame, with a 4,000,000-step per-frame {@link ScriptBudget}.
 * This bench sweeps those three variables independently:</p>
 * <ul>
 *   <li>{@code slots}: 8 pack controllers vs the same plus host-driven slots that actually play body
 *       clips (each one samples a 645-bone sparse pose per step — that is what production's
 *       {@code player.main} / arm slots do);</li>
 *   <li>{@code fps}: clock spacing handed to the core ({@code 60} = one step per frame, {@code 12} =
 *       ~5 steps of catch-up per render frame);</li>
 *   <li>{@code timelineBudget}: {@code TimelineBudget.instructionsPerStep} (0 = unlimited).</li>
 * </ul>
 *
 * <p>Per frame it records wall time, the <b>steps actually charged</b> to the budget
 * ({@code budgetSteps - budget.remainingSteps()}, which is what {@code [SM-PHASE] stepsUsed} prints)
 * and the 60 Hz steps the core executed, so "expensive per step" and "more steps" can never be
 * confused again. A frame that throws {@code MolangException(Reason.STEPS)} is reported as
 * {@code budgetExhausted} — production prints that as {@code stepsUsed=0} plus
 * {@code keeping last valid pose}, which is exactly the 70–95 ms line in {@code latest.log}.</p>
 *
 * <p>Run with {@code SM_BENCH_PACK=<pack>.ysm} (falls back to {@code SM_PROBE_PACK}) and
 * {@code ./gradlew :fabric:test --tests '*AnimPerfBenchTest*'}. {@code SM_BENCH_JFR=1} additionally
 * records a Flight Recording of the heaviest configuration and prints the top frames,
 * per-class allocation and GC totals.</p>
 */
class AnimPerfBenchTest {

    private static final String P = "[BENCH] ";
    private static final long FRAME_60HZ = 16_666_667L;
    private static final boolean TRACE = "1".equals(System.getenv("SM_BENCH_TRACE"));

    @Test
    void sweep() {
        runSweep();
    }

    /** Also runnable without Gradle/JUnit: {@code java -cp ... AnimPerfBenchTest}. */
    public static void main(String[] args) {
        runSweep();
    }

    private static void runSweep() {
        String pack = env("SM_BENCH_PACK", env("SM_PROBE_PACK", ""));
        if (pack.isBlank()) {
            System.out.println(P + "skipped: SM_BENCH_PACK / SM_PROBE_PACK not set");
            return;
        }
        String timeline = env("SM_BENCH_TIMELINE", "");
        Setup setup = build(Path.of(pack));
        System.out.println(P + "pack=" + setup.name + " bones=" + setup.bones
                + " packControllers=" + setup.packDefs.size()
                + " clipsInLibrary=" + setup.library.names().size()
                + " libraryMs=" + setup.libraryMs
                + " literalCalls=" + setup.calls.size());
        System.out.println(P + "coreTimelineBudget=" + dev.spm.core.scene.TimelineBudget.instructionsPerStep()
                + " frameBudgetSteps=" + setup.frameBudgetSteps);

        List<Case> cases = new ArrayList<>();
        // A: the harness baseline (8 slots, 1 step/frame) — the 3.9 ms number in the report.
        cases.add(new Case("A 8slots 60fps", 8, false, 60, null, 0));
        // B: same slots, 12 FPS render cadence -> ~5 steps of catch-up per render frame.
        cases.add(new Case("B 8slots 12fps", 8, false, 12, null, 0));
        // C: 18 slots but the extra host slots play nothing (isolates slot count from clip cost).
        cases.add(new Case("C 18slots 60fps empty", 18, false, 60, null, 0));
        // D: 18 slots, host slots play real body clips (production shape), 60 FPS.
        cases.add(new Case("D 18slots 60fps clips", 18, true, 60, null, 0));
        // E: production shape at 12 FPS: the frame that the report measured at 70-95 ms.
        cases.add(new Case("E 18slots 12fps clips", 18, true, 12, null, 0));
        // F: same as E with the timeline ceiling removed (pre-1.3.18 behaviour).
        cases.add(new Case("F 18slots 12fps clips noTimelineCap", 18, true, 12, 0, 0));
        // G: same as E but with the production per-frame step ceiling (2 steps, adaptive floor).
        cases.add(new Case("G 18slots 12fps clips stepCeiling2", 18, true, 12, null, 2));
        // H: worst case the log shows: one 1 s hitch, i.e. the clock asks for 12 steps at once.
        cases.add(new Case("H 18slots stall1s clips", 18, true, 0, null, 0));
        // I: the same but the controller set is rebuilt every frame (production does this whenever a
        //    slot appears/disappears — the log shows 20<->18 slots for 火花 within seconds).
        cases.add(new Case("I 18slots 12fps rebuildEveryFrame", 18, true, 12, null, 0).rebuild(true));
        // J: ten host slots *all* play the pack's per-step script clip, i.e. the authored ribbon/cloth
        //    pass is paid once per slot per step (production shape; the bench body clips hide this).
        String scriptClip = env("SM_BENCH_SCRIPTCLIP", "");
        if (!scriptClip.isBlank()) {
            cases.add(new Case("J 18slots 12fps scriptX10", 18, true, 12, null, 0).clip(scriptClip));
            cases.add(new Case("K 18slots stall1s scriptX10", 18, true, 0, null, 0).clip(scriptClip));
            cases.add(new Case("L 18slots 12fps scriptX10 stepCeiling2", 18, true, 12, null, 2).clip(scriptClip));
        }
        // M/N: the fix under test — the per-frame ceiling derived from the measured cost per step
        // (AnimationFrameCostPolicy), which is what HostAnimationProcessor now does when the step
        // budget setting is off. Same frames as E (and J) otherwise.
        cases.add(new Case("M 18slots 12fps clips autoCeiling", 18, true, 12, null, 0).auto(true));
        if (!scriptClip.isBlank()) {
            cases.add(new Case("N 18slots 12fps scriptX10 autoCeiling", 18, true, 12, null, 0)
                    .clip(scriptClip).auto(true));
        }

        boolean jfr = "1".equals(env("SM_BENCH_JFR", "0"));
        for (Case c : cases) {
            if (timeline != null && !timeline.isBlank()) {
                TimelineBudgetBridge.apply(Integer.parseInt(timeline));
            }
            runCase(setup, c, c.name.startsWith("E ") && jfr);
        }
        printSummary();
    }

    // ------------------------------------------------------------------ setup

    private static final class Setup {
        String name;
        int bones;
        int frameBudgetSteps;
        int frameBudgetDepth;
        PoseAnimationLibrary library;
        BonePose bindPose;
        Skeleton skeleton;
        long libraryMs;
        List<CodedControllerDefinition> packDefs;
        Map<String, Double> queries;
        Map<MolangBindings.Call, MolangValue> calls;
        Map<String, dev.spm.core.scene.MolangProgram> functions;
        List<String> bodyClips;
    }

    private static Setup build(Path file) {
        Setup s = new Setup();
        try {
            s.frameBudgetSteps = staticInt(HostAnimationProcessor.class, "FRAME_BUDGET_STEPS");
            s.frameBudgetDepth = staticInt(HostAnimationProcessor.class, "FRAME_BUDGET_DEPTH");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot read production frame budget constants", e);
        }
        try {
            byte[] data = Files.readAllBytes(file);
            RawYsmModel raw = MemoryModelParser.parseLegacy(data, file.getFileName().toString());
            s.name = raw.modelId == null || raw.modelId.isBlank() ? file.getFileName().toString() : raw.modelId;

            MainModelData mainData = null;
            s.functions = new LinkedHashMap<>();
            try {
                ClientModelInfo info = ClientModelBundleAssembler.buildParsedBundle(raw, s.name);
                mainData = info.getMainModelData();
                if (info.getExtraResources() != null) {
                    info.getExtraResources().getFunctions().forEach((k, v) -> {
                        if (v != null && v.coreProgram() != null) {
                            s.functions.put(k, v.coreProgram());
                        }
                    });
                }
            } catch (Throwable ignored) {
                // data-only fallback below
            }
            BuiltModel mainMesh;
            Map<String, ClipSpec> mergedClips;
            Map<String, ControllerSpec> controllerSpecs = new LinkedHashMap<>();
            if (mainData != null) {
                mainMesh = mainData.getModels().isEmpty() ? null : mainData.getModels().get(0);
                mergedClips = mergeClips(mainData.getAnimations());
                for (AnimationControllerSet set : mainData.getAnimationControllers()) {
                    controllerSpecs.putAll(set.getAnimationControllers());
                }
            } else {
                var context = GeometryBaker.buildContext(raw.mainEntity.mainModel);
                mainMesh = GeometryBaker.buildMesh(raw.mainEntity.mainModel, context, 0, null,
                        raw.properties.allCutout);
                Map<String, AnimationClipSet> perFile = new LinkedHashMap<>();
                for (Map.Entry<String, RawYsmModel.RawAnimationFile> entry : raw.mainEntity.animationFiles.entrySet()) {
                    perFile.put(entry.getKey(), new AnimationClipSet(
                            AnimationMapper.buildAnimations(entry.getValue(), raw.properties.mergeMultilineExpr)));
                }
                mergedClips = mergeClips(perFile);
                for (RawYsmModel.RawAnimationControllerFile cf : raw.mainEntity.animationControllerFiles) {
                    controllerSpecs.putAll(AnimationMapper.buildControllers(cf.controllers,
                            raw.properties.mergeMultilineExpr));
                }
            }
            s.skeleton = HostAnimationAssets.buildSkeleton(mainMesh);
            s.bindPose = HostAnimationAssets.buildBindPose(mainMesh);
            s.bones = s.skeleton.boneCount();
            long t = System.nanoTime();
            s.library = HostAnimationAssets.compileLibrary("ysm:main", mergedClips, s.skeleton, s.bindPose,
                    AnimationDecodeLimitsPolicy.limitsForModelId(s.name));
            s.libraryMs = (System.nanoTime() - t) / 1_000_000L;

            s.packDefs = new ArrayList<>(controllerSpecs.size());
            for (Map.Entry<String, ControllerSpec> entry : controllerSpecs.entrySet()) {
                var compiled = entry.getValue().compile(s.library);
                s.packDefs.add(compiled != null
                        ? CodedControllerDefinition.hostDriven(entry.getKey(), 0.0, false, compiled)
                        : CodedControllerDefinition.hostDriven(entry.getKey(), 0.0, false));
            }

            s.queries = new HashMap<>(64);
            idleQueries(s.queries);
            s.calls = new LinkedHashMap<>();
            seedCalls(s.calls, mergedClips, controllerSpecs);

            s.bodyClips = new ArrayList<>();
            for (String candidate : new String[]{"idle", "walk", "run", "sneak", "sit"}) {
                if (s.library.hasClip(candidate)) {
                    s.bodyClips.add(candidate);
                }
            }
            if (s.bodyClips.isEmpty()) {
                s.bodyClips.add(s.library.names().stream().sorted().findFirst().orElse(""));
            }
            return s;
        } catch (Exception e) {
            throw new IllegalStateException("bench setup failed: " + e, e);
        }
    }

    // ------------------------------------------------------------------ one case

    private static final class Case {
        final String name;
        final int slots;
        final boolean hostClips;
        final int fps;
        final Integer timelineBudget;
        final int stepCeiling;
        boolean rebuildEveryFrame;
        String hostClip;
        boolean autoCeiling;

        Case(String name, int slots, boolean hostClips, int fps, Integer timelineBudget, int stepCeiling) {
            this.name = name;
            this.slots = slots;
            this.hostClips = hostClips;
            this.fps = fps;
            this.timelineBudget = timelineBudget;
            this.stepCeiling = stepCeiling;
        }

        Case rebuild(boolean value) {
            this.rebuildEveryFrame = value;
            return this;
        }

        Case clip(String value) {
            this.hostClip = value;
            return this;
        }

        Case auto(boolean value) {
            this.autoCeiling = value;
            return this;
        }
    }

    private static final class Result {
        String name;
        int frames;
        int failed;
        int budgetExhausted;
        int maxStepsUsed;
        int p50Steps;
        long executedSteps;
        double p50;
        double p95;
        double max;
        double p50NsPerStep;
        double p50MsPerStep;
        long droppedSteps;
        int ceiling;
        final Map<String, Integer> failures = new LinkedHashMap<>();
    }

    private static final List<Result> RESULTS = new ArrayList<>();

    private static void runCase(Setup s, Case c, boolean recordJfr) {
        if (c.timelineBudget != null) {
            TimelineBudgetBridge.apply(c.timelineBudget);
        }
        List<CodedControllerDefinition> defs = new ArrayList<>(s.packDefs);
        Map<String, CodedControllerCommand> commands = new LinkedHashMap<>();
        String chosenClip = c.hostClip != null && s.library.hasClip(c.hostClip) ? c.hostClip
                : (s.bodyClips.isEmpty() ? null : s.bodyClips.get(0));
        int hostSlots = Math.max(0, c.slots - s.packDefs.size());
        int scriptSlots = c.hostClip == null ? 0
                : Math.min(hostSlots, intEnv("SM_BENCH_SCRIPT_SLOTS", hostSlots));
        for (int i = s.packDefs.size(); i < c.slots; i++) {
            String name = "bench.slot" + i;
            defs.add(CodedControllerDefinition.hostDriven(name, 0.0, false));
            boolean wantsScript = c.hostClip != null && (i - s.packDefs.size()) < scriptSlots;
            if (c.hostClips && chosenClip != null) {
                String clip;
                if (c.hostClip == null) {
                    clip = s.bodyClips.get(i % s.bodyClips.size());
                } else if (wantsScript) {
                    clip = chosenClip;
                } else {
                    clip = s.bodyClips.get(i % s.bodyClips.size());
                }
                commands.put(name, new CodedControllerCommand(CodedPlayDecision.CONTINUE, clip,
                        CodedLoopMode.LOOP, 0.0, 1.0, false, false));
            }
        }
        java.util.function.Supplier<CodedAnimationCollection> factory = () -> new CodedAnimationCollection(
                s.library, s.bindPose, defs, 12, 0x5EEDL, s.functions, MolangHooks.empty(), new MolangVariableScope());
        CodedAnimationCollection collection = factory.get();
        com.micaftic.morpher.client.core.AnimationFrameCostPolicy costPolicy =
                new com.micaftic.morpher.client.core.AnimationFrameCostPolicy();
        long lastCoreNanos = 0L;
        int lastExecutedSteps = 0;
        long lastStepsUsed = 0L;
        long droppedTotal = 0L;

        int frames = c.fps == 0 ? 40 : 300;
        long interval = c.fps == 0 ? FRAME_60HZ : 1_000_000_000L / c.fps;
        long[] nanos = new long[frames];
        int[] stepsUsed = new int[frames];
        long executed = 0L;
        long lastStep = -1L;
        int failed = 0;
        int exhausted = 0;
        Map<String, Integer> failureReasons = new LinkedHashMap<>();
        // warm the clock at 60 Hz for the same frames the harness uses, so JIT and the clock are ready
        long clock = 0L;
        long phase = 0L;

        jdk.jfr.Recording recording = recordJfr ? startRecording() : null;
        for (int i = 0; i < frames; i++) {
            long target = c.fps == 0
                    ? (i == 12 ? clock + 1_000_000_000L : clock + FRAME_60HZ) // H: one 1 s hitch
                    : (i + 1L) * interval;
            long now = target;
            int ceiling = 0;
            if (c.stepCeiling > 0 || c.autoCeiling) {
                ceiling = c.stepCeiling;
                if (c.autoCeiling) {
                    ceiling = costPolicy.ceilingFor(Math.max(0L, target - clock), lastCoreNanos,
                            lastExecutedSteps, lastStepsUsed, s.frameBudgetSteps, 0);
                }
                // Direct arithmetic model of HostAnimationStepBudget.clamp: hand the core exactly
                // `ceiling` steps of clock and drop the rest (never replayed). 1 step = 1/60 s.
                long maxAdvance = ceiling * (HostAnimationStepBudget.NANOS_PER_SECOND
                        / HostAnimationStepBudget.STEPS_PER_SECOND);
                if (target - clock > maxAdvance) {
                    now = clock + maxAdvance;
                }
            }
            double seconds = now / 1_000_000_000.0;
            s.queries.put("life_time", seconds);
            s.queries.put("anim_time", seconds);
            ScriptBudget budget = new ScriptBudget(s.frameBudgetSteps, s.frameBudgetDepth, new CancellationToken());
            if (c.rebuildEveryFrame) {
                collection = factory.get();
            }
            long t0 = System.nanoTime();
            CodedPoseFrame frame = null;
            String reason = null;
            for (int attempt = 0; attempt < 64; attempt++) {
                try {
                    frame = collection.evaluate(8000L + i, now,
                            new SceneInputs(s.queries, new MolangBindings(Map.of(), s.calls), true,
                                    SceneInputs.SyncMode.HOST, Map.of(), commands), budget);
                    break;
                } catch (MolangException missing) {
                    var req = missing.bindingRequest().orElse(null);
                    if (req == null || s.calls.containsKey(req)) {
                        reason = missing.reason() + ": " + missing.getMessage();
                        break;
                    }
                    s.calls.put(req, defaultValueForCall(req));
                } catch (Throwable other) {
                    reason = other.getClass().getSimpleName() + ": " + other.getMessage();
                    break;
                }
            }
            nanos[i] = System.nanoTime() - t0;
            stepsUsed[i] = (int) Math.min(Integer.MAX_VALUE, s.frameBudgetSteps - budget.remainingSteps());
            int executedThisFrame = 0;
            if (frame == null) {
                failed++;
                failureReasons.merge(reason == null ? "unknown" : reason, 1, Integer::sum);
                if (reason != null && reason.startsWith("STEPS")) {
                    exhausted++;
                    // Mirrors the production fix: a frame that exhausted the whole budget drops to a
                    // single step on its retry, so the clock still advances and the pose is kept.
                    costPolicy.noteBudgetExhausted();
                }
            } else {
                if (lastStep >= 0L) {
                    executedThisFrame = (int) Math.max(0L, frame.step() - lastStep);
                    executed += executedThisFrame;
                }
                lastStep = frame.step();
            }
            if (ceiling > 0) {
                droppedTotal += Math.max(0L, Math.max(0L, target - now) * 60L / 1_000_000_000L);
            }
            if (TRACE && i < 24) {
                System.out.println(P + "  trace " + c.name + " frame=" + i
                        + " dueSteps=" + ((target - (clock)) * 60L / 1_000_000_000L)
                        + " executed=" + executedThisFrame + " ceiling=" + ceiling
                        + " stepsUsed=" + stepsUsed[i] + " ms=" + String.format(Locale.ROOT, "%.2f", nanos[i] / 1_000_000.0));
            }
            lastCoreNanos = nanos[i];
            lastExecutedSteps = executedThisFrame;
            lastStepsUsed = stepsUsed[i];
            clock = now;
            phase = now % 1_000_000_000L;
        }
        if (recording != null) {
            printProfile(stopRecording(recording));
        }

        Result r = new Result();
        r.name = c.name;
        r.frames = frames;
        r.failed = failed;
        r.budgetExhausted = exhausted;
        r.p50 = percentile(nanos, 50);
        r.p95 = percentile(nanos, 95);
        r.max = Arrays.stream(nanos).max().orElse(0L) / 1_000_000.0;
        int[] sorted = stepsUsed.clone();
        Arrays.sort(sorted);
        r.p50Steps = sorted[sorted.length / 2];
        r.maxStepsUsed = sorted[sorted.length - 1];
        r.executedSteps = executed;
        r.p50MsPerStep = executed > 0 ? r.p50 / ((double) executed / frames) : Double.NaN;
        r.p50NsPerStep = executed > 0 ? (r.p50 * 1_000_000.0) / ((double) executed / frames) : Double.NaN;
        r.droppedSteps = droppedTotal;
        r.ceiling = c.stepCeiling;
        r.failures.putAll(failureReasons);
        RESULTS.add(r);
        System.out.println(P + String.format(Locale.ROOT,
                "%-38s frames=%d p50=%7.2fms p95=%7.2fms max=%7.2fms | steps/frame p50=%7d max=%7d"
                        + " | coreSteps/frame=%.2f | %.0f ns/step | %.2f ms/step | failed=%d exhausted=%d%s",
                r.name, r.frames, r.p50, r.p95, r.max, r.p50Steps, r.maxStepsUsed,
                executed / (double) frames, r.p50NsPerStep, r.p50MsPerStep, r.failed, r.budgetExhausted,
                c.stepCeiling > 0 ? " dropped=" + r.droppedSteps + " ceiling=" + r.ceiling : ""));
        if (!failureReasons.isEmpty()) {
            System.out.println(P + "  failures=" + failureReasons);
        }
    }

    private static void printSummary() {
        System.out.println(P + "================ summary ================");
        for (Result r : RESULTS) {
            System.out.println(String.format(Locale.ROOT,
                    P + "%-38s p50=%7.2fms steps/frame=%7d ns/step=%6.0f failed=%d exhausted=%d",
                    r.name, r.p50, r.p50Steps, r.p50NsPerStep, r.failed, r.budgetExhausted));
        }
    }

    // ------------------------------------------------------------------ JFR

    private static jdk.jfr.Recording startRecording() {
        try {
            jdk.jfr.Recording recording = new jdk.jfr.Recording();
            recording.enable("jdk.ExecutionSample").withPeriod(Duration.ofMillis(1));
            recording.enable("jdk.GarbageCollection");
            recording.enable("jdk.ObjectAllocationSample").withStackTrace();
            recording.enable("jdk.ThreadAllocationStatistics").withPeriod(Duration.ofMillis(200));
            recording.start();
            return recording;
        } catch (Throwable unavailable) {
            System.out.println(P + "JFR unavailable: " + unavailable);
            return null;
        }
    }

    private static jdk.jfr.consumer.RecordingFile stopRecording(jdk.jfr.Recording recording) {
        try {
            recording.stop();
            Path out = Files.createTempFile("sm-anim-bench", ".jfr");
            recording.dump(out);
            recording.close();
            System.out.println(P + "jfr=" + out);
            return new jdk.jfr.consumer.RecordingFile(out);
        } catch (Throwable failure) {
            System.out.println(P + "JFR dump failed: " + failure);
            return null;
        }
    }

    private static void printProfile(jdk.jfr.consumer.RecordingFile file) {
        if (file == null) {
            return;
        }
        Map<String, Integer> topSelf = new LinkedHashMap<>();
        Map<String, Integer> topInCore = new LinkedHashMap<>();
        Map<String, Long> allocation = new LinkedHashMap<>();
        long gcCount = 0L;
        long gcPauseMs = 0L;
        long gcPauseMax = 0L;
        int samples = 0;
        try (file) {
            while (file.hasMoreEvents()) {
                var event = file.readEvent();
                switch (event.getEventType().getName()) {
                    case "jdk.ExecutionSample" -> {
                        var stack = event.getStackTrace();
                        if (stack == null) {
                            continue;
                        }
                        samples++;
                        var frames = stack.getFrames();
                        if (!frames.isEmpty()) {
                            var m = frames.get(0).getMethod();
                            topSelf.merge(m.getType().getName() + "." + m.getName(), 1, Integer::sum);
                        }
                        for (var frame : frames) {
                            String type = frame.getMethod().getType().getName();
                            if (type.startsWith("dev.spm.core.scene.")) {
                                topInCore.merge(type + "." + frame.getMethod().getName(), 1, Integer::sum);
                                break;
                            }
                        }
                    }
                    case "jdk.ObjectAllocationSample" -> {
                        var cls = event.getClass("objectClass");
                        if (cls != null) {
                            allocation.merge(cls.getName(), event.getLong("weight"), Long::sum);
                        }
                    }
                    case "jdk.GarbageCollection" -> {
                        gcCount++;
                        long pause = event.getDuration().toMillis();
                        gcPauseMs += pause;
                        gcPauseMax = Math.max(gcPauseMax, pause);
                    }
                    default -> {
                    }
                }
            }
        } catch (Throwable failure) {
            System.out.println(P + "JFR read failed: " + failure);
            return;
        }
        System.out.println(P + "profile samples=" + samples + " gc=" + gcCount
                + " gcPauseTotalMs=" + gcPauseMs + " gcPauseMaxMs=" + gcPauseMax);
        System.out.println(P + "profile top self frames:");
        topSelf.entrySet().stream().sorted((a, b) -> Integer.compare(b.getValue(), a.getValue())).limit(15)
                .forEach(e -> System.out.println(P + "   " + e.getValue() + "  " + e.getKey()));
        System.out.println(P + "profile top frames inside dev.spm.core.scene:");
        topInCore.entrySet().stream().sorted((a, b) -> Integer.compare(b.getValue(), a.getValue())).limit(20)
                .forEach(e -> System.out.println(P + "   " + e.getValue() + "  " + e.getKey()));
        System.out.println(P + "profile allocation by class (bytes):");
        allocation.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).limit(12)
                .forEach(e -> System.out.println(P + "   " + e.getValue() + "  " + e.getKey()));
    }

    // ------------------------------------------------------------------ helpers

    private static int intEnv(String key, int fallback) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static int staticInt(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(null);
    }

    private static double percentile(long[] values, int percent) {
        long[] copy = values.clone();
        Arrays.sort(copy);
        int index = (int) Math.min(copy.length - 1,
                Math.max(0, Math.round((percent / 100.0) * copy.length) - 1));
        return copy[index] / 1_000_000.0;
    }

    private static Map<String, ClipSpec> mergeClips(Map<String, AnimationClipSet> perFile) {
        Map<String, ClipSpec> merged = new LinkedHashMap<>();
        AnimationClipSet main = perFile.get("main");
        if (main != null) {
            merged.putAll(main.getAnimations());
        }
        for (Map.Entry<String, AnimationClipSet> entry : perFile.entrySet()) {
            if ("main".equals(entry.getKey()) || "fp_arm".equals(entry.getKey())) {
                continue;
            }
            for (Map.Entry<String, ClipSpec> clip : entry.getValue().getAnimations().entrySet()) {
                merged.putIfAbsent(clip.getKey(), clip.getValue());
            }
        }
        return merged;
    }

    private static final MolangValue ZERO_VEC3 = MolangValue.struct(Map.of(
            "x", MolangValue.number(0.0),
            "y", MolangValue.number(0.0),
            "z", MolangValue.number(0.0)));

    private static MolangValue defaultValueForCall(MolangBindings.Call call) {
        String n = call.name();
        if (n.contains("bone_pivot") || n.contains("bone_rot")
                || n.contains("bone_pos") || n.contains("bone_scale")
                || n.equals("query.position") || n.equals("query.position_delta")) {
            return ZERO_VEC3;
        }
        return MolangValue.number(0.0);
    }

    private static void seedCalls(Map<MolangBindings.Call, MolangValue> calls,
                                  Map<String, ClipSpec> mergedClips,
                                  Map<String, ControllerSpec> controllerSpecs) {
        Map<String, Set<String>> clipScopes = new LinkedHashMap<>();
        for (Map.Entry<String, ControllerSpec> entry : controllerSpecs.entrySet()) {
            for (HostAnimationAssets.ControllerStateSpec state : entry.getValue().states().values()) {
                for (HostAnimationAssets.BlendEntry blend : state.animations()) {
                    if (blend.animationName() != null && !blend.animationName().isBlank()) {
                        clipScopes.computeIfAbsent(blend.animationName(), ignored -> new LinkedHashSet<>())
                                .add(entry.getKey());
                    }
                }
            }
        }
        for (Map.Entry<String, ClipSpec> entry : mergedClips.entrySet()) {
            Set<String> scopes = clipScopes.get(entry.getKey());
            if (scopes == null || scopes.isEmpty()) {
                for (var script : entry.getValue().programExpressions()) {
                    AnimationProgramAnalyzer.literalCalls(script, "")
                            .forEach(call -> calls.putIfAbsent(call, defaultValueForCall(call)));
                }
                continue;
            }
            for (String scope : scopes) {
                for (var script : entry.getValue().programExpressions()) {
                    AnimationProgramAnalyzer.literalCalls(script, scope)
                            .forEach(call -> calls.putIfAbsent(call, defaultValueForCall(call)));
                }
            }
        }
        for (Map.Entry<String, ControllerSpec> entry : controllerSpecs.entrySet()) {
            String scope = entry.getKey();
            for (HostAnimationAssets.ControllerStateSpec state : entry.getValue().states().values()) {
                for (var script : state.onEntry()) {
                    AnimationProgramAnalyzer.literalCalls(script, scope)
                            .forEach(call -> calls.putIfAbsent(call, defaultValueForCall(call)));
                }
                for (var script : state.onExit()) {
                    AnimationProgramAnalyzer.literalCalls(script, scope)
                            .forEach(call -> calls.putIfAbsent(call, defaultValueForCall(call)));
                }
                for (HostAnimationAssets.BlendEntry blend : state.animations()) {
                    if (blend.weight() != null) {
                        AnimationProgramAnalyzer.literalCalls(blend.weight(), scope)
                                .forEach(call -> calls.putIfAbsent(call, defaultValueForCall(call)));
                    }
                }
                for (HostAnimationAssets.TransitionEntry transition : state.transitions()) {
                    if (transition.condition() != null) {
                        AnimationProgramAnalyzer.literalCalls(transition.condition(), scope)
                                .forEach(call -> calls.putIfAbsent(call, defaultValueForCall(call)));
                    }
                }
            }
        }
    }

    private static void idleQueries(Map<String, Double> q) {
        q.put("is_on_ground", 1.0);
        q.put("is_in_water", 0.0);
        q.put("is_in_water_or_rain", 0.0);
        q.put("is_riding", 0.0);
        q.put("is_sneaking", 0.0);
        q.put("is_sprinting", 0.0);
        q.put("is_swimming", 0.0);
        q.put("is_on_fire", 0.0);
        q.put("is_eating", 0.0);
        q.put("is_spectator", 0.0);
        q.put("is_first_person", 0.0);
        q.put("is_playing_dead", 0.0);
        q.put("has_rider", 0.0);
        q.put("ground_speed", 0.0);
        q.put("vertical_speed", 0.0);
        q.put("walk_distance", 0.0);
        q.put("modified_distance_moved", 0.0);
        q.put("delta_time", 1.0 / 60.0);
        q.put("head_x_rotation", 0.0);
        q.put("head_y_rotation", 0.0);
        q.put("body_x_rotation", 0.0);
        q.put("body_y_rotation", 0.0);
        q.put("eye_target_x_rotation", 0.0);
        q.put("eye_target_y_rotation", 0.0);
        q.put("yaw_speed", 0.0);
        q.put("health", 20.0);
        q.put("max_health", 20.0);
        q.put("hurt_time", 0.0);
        q.put("actor_count", 1.0);
        q.put("moon_phase", 0.0);
        q.put("time_of_day", 0.25);
        q.put("cardinal_facing_2d", 0.0);
        q.put("distance_from_camera", 4.0);
    }
}
