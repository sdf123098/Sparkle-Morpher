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
import com.micaftic.morpher.client.core.HostMolangScript;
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
import dev.spm.core.scene.CodedControllerSnapshot;
import dev.spm.core.scene.CodedLoopMode;
import dev.spm.core.scene.CodedPlayDecision;
import dev.spm.core.scene.CodedPoseFrame;
import dev.spm.core.scene.MolangBindings;
import dev.spm.core.scene.MolangException;
import dev.spm.core.scene.MolangHooks;
import dev.spm.core.scene.MolangValue;
import dev.spm.core.scene.MolangVariableScope;
import dev.spm.core.scene.PoseAnimationLibrary;
import dev.spm.core.scene.PoseControllerDefinition;
import dev.spm.core.scene.SceneInputs;
import dev.spm.core.scene.ScriptBudget;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * 运行时台架（默认跳过）：把一个真实 .ysm 包按<b>生产装配路径</b>装起来，然后按生产每帧预算跑
 * 300 个 60Hz 帧，把「模型不动 / 掉帧」变成数字与异常原文。
 *
 * <p>它走的每一步都是生产代码，没有为测试重写一份：</p>
 * <ol>
 *   <li>解密 + 反序列化：{@link MemoryModelParser#parseLegacy(byte[], String)}（内部就是
 *       {@code LegacyCompatModelFormat} v1/v2 → {@code YSMFolderDeserializer}，v3+ →
 *       {@code YsmCrypt.decryptYsmFile} → {@code YSMBinaryDeserializer} + footer）；</li>
 *   <li>装配：{@link ClientModelBundleAssembler#buildParsedBundle}（贴图缺失等无法在无 GL 环境完成时
 *       退到同一套 {@link GeometryBaker} + {@link AnimationMapper} 的纯数据分支，会打印走了哪条）；</li>
 *   <li>动画库：{@link HostAnimationAssets#compileLibrary} + {@link AnimationDecodeLimitsPolicy}；</li>
 *   <li>控制器：{@link ControllerSpec#compile(PoseAnimationLibrary)} →
 *       {@link CodedControllerDefinition#hostDriven(String, double, boolean, PoseControllerDefinition)}；</li>
 *   <li>每帧：{@link CodedAnimationCollection#evaluate(long, long, SceneInputs, ScriptBudget)}，
 *       预算直接用 {@link HostAnimationProcessor} 的私有常量（反射读，不复制一份数字）。</li>
 * </ol>
 *
 * <p>用法：{@code SM_PROBE_PACK=<绝对路径>.ysm}（可选 {@code SM_PROBE_PACK_REF=<对照包>}）后运行
 * {@code ./gradlew :fabric:test --tests '*YsmPackRuntimeHarnessTest*'}，
 * 输出在 {@code fabric/build/test-results/test/TEST-*YsmPackRuntimeHarnessTest.xml} 的 system-out。
 * 断言只保证「跑完了」，不因模型本身有缺陷而失败。</p>
 */
class YsmPackRuntimeHarnessTest {

    private static final String PREFIX = "[HARNESS] ";
    private static final int FRAMES = 300;
    private static final long FRAME_NANOS = 16_666_667L;

    @Test
    void runPack() {
        String main = System.getenv("SM_PROBE_PACK");
        if (main == null || main.isBlank()) {
            return;
        }
        System.out.println(PREFIX + "================================================================");
        Report a = runOne(Path.of(main), "A");
        String ref = System.getenv("SM_PROBE_PACK_REF");
        Report b = null;
        if (ref != null && !ref.isBlank()) {
            System.out.println(PREFIX + "================================================================");
            b = runOne(Path.of(ref), "REF");
        }
        if (b != null) {
            System.out.println(PREFIX + "================================================================");
            System.out.println(PREFIX + "compare A(" + a.name + ") vs REF(" + b.name + "):");
            System.out.println(PREFIX + "compare bones=" + a.bones + "/" + b.bones
                    + " clips=" + a.clips + "/" + b.clips
                    + " controllers=" + a.controllers + "/" + b.controllers
                    + " libraryMs=" + a.libraryMs + "/" + b.libraryMs
                    + " decoded=" + a.decodedClips + "/" + b.decodedClips);
            System.out.println(PREFIX + "compare frame p50/p95/max ms="
                    + fmt(a.p50) + "/" + fmt(a.p95) + "/" + fmt(a.max) + " vs "
                    + fmt(b.p50) + "/" + fmt(b.p95) + "/" + fmt(b.max));
            System.out.println(PREFIX + "compare okFrames=" + a.okFrames + "/" + b.okFrames
                    + " failedFrames=" + a.failedFrames + "/" + b.failedFrames
                    + " exceptions=" + a.exceptions.size() + "/" + b.exceptions.size());
            System.out.println(PREFIX + "compare budget p50/max steps=" + a.budgetP50 + "/" + a.budgetMax
                    + " vs " + b.budgetP50 + "/" + b.budgetMax);
            System.out.println(PREFIX + "compare poseChangedFrames=" + a.poseChangedFrames
                    + "/" + b.poseChangedFrames + " contributingControllersAvg="
                    + fmt(a.contributingAvg) + "/" + fmt(b.contributingAvg));
        }
        System.out.println(PREFIX + "================================================================");
    }

    // ---------------------------------------------------------------- report

    private static final class Report {
        String name = "?";
        String path = "?";
        int format;
        int bones;
        int cubes;
        int clipFiles;
        int clips;
        int clipsWithKeyframes;
        int controllers;
        int states;
        long bytes;
        long decryptParseMs;
        long assemblyMs;
        long bakeMs;
        long mapperMs;
        long libraryMs;
        long timelineCompileMs;
        int timelineStatements;
        long timelineMaxClipMs;
        String timelineMaxClip = "-";
        int requestedClips;
        int decodedClips;
        long controllerCompileMs;
        int controllersDecoded;
        int controllersFailed;
        int frames;
        int okFrames;
        int failedFrames;
        int budgetP50;
        int budgetMax;
        long attemptsTotal;
        int attemptsMax;
        double p50;
        double p95;
        double max;
        int poseChangedFrames;
        double contributingAvg;
        long lastStep;
        double catchUpMsTotal;
        double catchUpMsMax;
        int catchUpStepsTotal;
        int catchUpFrames;
        double baselineMs;
        double catchUpMsP50;
        int effectsTotal;
        final List<String> missingClips = new ArrayList<>();
        final List<String> failedControllers = new ArrayList<>();
        final List<String> missingControllerClips = new ArrayList<>();
        final List<ThrowableRecord> exceptions = new ArrayList<>();
        final Set<String> bindingRequests = new LinkedHashSet<>();
        final Set<String> selectedClips = new LinkedHashSet<>();
        final List<String> assemblyNotes = new ArrayList<>();
    }

    private static final class ThrowableRecord {
        final String key;
        final String className;
        final String message;
        final int frame;
        final List<String> stack;
        int count;

        ThrowableRecord(Throwable t, int frame, int stackLines) {
            this.className = t.getClass().getName();
            this.message = String.valueOf(t.getMessage());
            this.key = this.className + '\u0000' + this.message;
            this.frame = frame;
            this.stack = new ArrayList<>();
            StackTraceElement[] trace = t.getStackTrace();
            for (int i = 0; i < Math.min(stackLines, trace.length); i++) {
                this.stack.add(trace[i].toString());
            }
            this.count = 1;
        }
    }

    // ---------------------------------------------------------------- run

    private static Report runOne(Path file, String tag) {
        Report r = new Report();
        r.path = file.toString();
        r.name = file.getFileName().toString();
        String timelineBudget = System.getenv("SM_PROBE_TIMELINE_BUDGET");
        if (timelineBudget != null && !timelineBudget.isBlank()) {
            com.micaftic.morpher.client.core.TimelineBudgetBridge.apply(Integer.parseInt(timelineBudget));
            System.out.println(PREFIX + "timeline budget override=" + timelineBudget);
        }
        long tStart = System.nanoTime();
        try {
            execute(file, tag, r);
        } catch (Throwable fatal) {
            System.out.println(PREFIX + "FATAL " + fatal.getClass().getName() + ": " + fatal.getMessage());
            for (StackTraceElement el : fatal.getStackTrace()) {
                System.out.println(PREFIX + "  at " + el);
            }
            Throwable cause = fatal.getCause();
            int guard = 0;
            while (cause != null && guard++ < 4) {
                System.out.println(PREFIX + "  caused by " + cause.getClass().getName() + ": " + cause.getMessage());
                StackTraceElement[] tr = cause.getStackTrace();
                for (int i = 0; i < Math.min(6, tr.length); i++) {
                    System.out.println(PREFIX + "    at " + tr[i]);
                }
                cause = cause.getCause();
            }
            r.assemblyNotes.add("FATAL " + fatal.getClass().getSimpleName() + ": " + fatal.getMessage());
        }
        System.out.println(PREFIX + "total wall ms=" + (System.nanoTime() - tStart) / 1_000_000L);
        print(r, tag);
        return r;
    }

    private static void execute(Path file, String tag, Report r) throws Exception {
        final int budgetSteps;
        final int budgetDepth;
        try {
            budgetSteps = System.getenv("SM_PROBE_CARD") == null
                    ? readStaticInt(HostAnimationProcessor.class, "FRAME_BUDGET_STEPS")
                    : com.micaftic.morpher.client.core.CardPreviewIsolationPolicy.CARD_PREVIEW_BUDGET_STEPS;
            budgetDepth = readStaticInt(HostAnimationProcessor.class, "FRAME_BUDGET_DEPTH");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot read production frame budget constants", e);
        }
        System.out.println(PREFIX + "budget(constants from HostAnimationProcessor) steps=" + budgetSteps
                + " depth=" + budgetDepth + " frames=" + FRAMES);

        byte[] data = Files.readAllBytes(file);
        r.bytes = data.length;
        int cryptoVersion = LegacyCompatModelFormat.detectCryptoVersion(data);
        long t0 = System.nanoTime();
        RawYsmModel raw = MemoryModelParser.parseLegacy(data, r.name);
        r.decryptParseMs = (System.nanoTime() - t0) / 1_000_000L;
        r.format = raw.formatVersion;
        r.name = (raw.modelId == null || raw.modelId.isBlank()) ? r.name : raw.modelId;
        System.out.println(PREFIX + "file=" + file.getFileName() + " packed=" + data.length
                + " cryptoVersion=" + cryptoVersion + " format=" + raw.formatVersion
                + " modelId=" + raw.modelId + " decryptParseMs=" + r.decryptParseMs);

        RawYsmModel.RawGeometry geo = raw.mainEntity.mainModel;
        r.bones = geo == null ? -1 : geo.bones.size();
        r.cubes = geo == null ? -1 : geo.bones.stream().mapToInt(b -> b.cubes.size()).sum();
        r.clipFiles = raw.mainEntity.animationFiles.size();
        for (RawYsmModel.RawAnimationFile f : raw.mainEntity.animationFiles.values()) {
            r.clips += f.animations.size();
        }
        for (RawYsmModel.RawAnimationFile f : raw.mainEntity.animationFiles.values()) {
            for (RawYsmModel.RawAnimation a : f.animations.values()) {
                if (a.boneAnimations != null && !a.boneAnimations.isEmpty()) {
                    r.clipsWithKeyframes++;
                }
            }
        }
        for (RawYsmModel.RawAnimationControllerFile cf : raw.mainEntity.animationControllerFiles) {
            r.controllers += cf.controllers.size();
            for (RawYsmModel.RawAnimationController c : cf.controllers.values()) {
                r.states += c.states.size();
            }
        }
        System.out.println(PREFIX + "model=" + r.name + " bones=" + r.bones + " cubes=" + r.cubes
                + " clipFiles=" + r.clipFiles + " clips=" + r.clips
                + " clipsWithKeyframes=" + r.clipsWithKeyframes
                + " controllers=" + r.controllers + " states=" + r.states);

        // ---- assembly: production entry first, data-only fallback second
        long tA = System.nanoTime();
        MainModelData mainData = null;
        try {
            ClientModelInfo info = ClientModelBundleAssembler.buildParsedBundle(raw, r.name);
            mainData = info.getMainModelData();
            r.assemblyNotes.add("assembly=ClientModelBundleAssembler.buildParsedBundle");
        } catch (Throwable e) {
            r.assemblyNotes.add("buildParsedBundle failed: " + e.getClass().getSimpleName() + ": "
                    + e.getMessage() + " -> data-only fallback");
        }
        long tBake = System.nanoTime();
        BuiltModel mainMesh;
        BuiltModel armMesh;
        Map<String, ClipSpec> mergedClips;
        Map<String, ControllerSpec> controllerSpecs;
        if (mainData != null) {
            mainMesh = mainData.getModels().isEmpty() ? null : mainData.getModels().get(0);
            armMesh = mainData.getModels().size() > 1 ? mainData.getModels().get(1) : mainMesh;
            mergedClips = mergeClips(mainData.getAnimations());
            controllerSpecs = new LinkedHashMap<>();
            for (AnimationControllerSet set : mainData.getAnimationControllers()) {
                controllerSpecs.putAll(set.getAnimationControllers());
            }
            r.bakeMs = (System.nanoTime() - tBake) / 1_000_000L;
            r.mapperMs = 0L;
        } else {
            var context = GeometryBaker.buildContext(raw.mainEntity.mainModel);
            mainMesh = GeometryBaker.buildMesh(raw.mainEntity.mainModel, context, 0, null, raw.properties.allCutout);
            armMesh = raw.mainEntity.armModel != null
                    ? GeometryBaker.buildMesh(raw.mainEntity.armModel, context, 0, null, raw.properties.allCutout)
                    : mainMesh;
            r.bakeMs = (System.nanoTime() - tBake) / 1_000_000L;
            long tMap = System.nanoTime();
            Map<String, AnimationClipSet> perFile = new LinkedHashMap<>();
            for (Map.Entry<String, RawYsmModel.RawAnimationFile> entry : raw.mainEntity.animationFiles.entrySet()) {
                perFile.put(entry.getKey(), new AnimationClipSet(
                        AnimationMapper.buildAnimations(entry.getValue(), raw.properties.mergeMultilineExpr)));
            }
            r.mapperMs = (System.nanoTime() - tMap) / 1_000_000L;
            mergedClips = mergeClips(perFile);
            controllerSpecs = new LinkedHashMap<>();
            long tCtrlMap = System.nanoTime();
            for (RawYsmModel.RawAnimationControllerFile cf : raw.mainEntity.animationControllerFiles) {
                controllerSpecs.putAll(AnimationMapper.buildControllers(cf.controllers, raw.properties.mergeMultilineExpr));
            }
            r.mapperMs += (System.nanoTime() - tCtrlMap) / 1_000_000L;
        }
        r.assemblyMs = (System.nanoTime() - tA) / 1_000_000L;
        for (String note : r.assemblyNotes) {
            System.out.println(PREFIX + "assembly " + note);
        }

        Skeleton skeleton = HostAnimationAssets.buildSkeleton(mainMesh);
        BonePose bindPose = HostAnimationAssets.buildBindPose(mainMesh);
        if (skeleton.boneCount() == 0) {
            throw new IllegalStateException("skeleton empty after assembly");
        }
        r.requestedClips = mergedClips.size();
        System.out.println(PREFIX + "skeleton bones=" + skeleton.boneCount()
                + " bindPose bones=" + bindPose.boneCount()
                + " requestedClips=" + r.requestedClips
                + " controllerSpecs=" + controllerSpecs.size()
                + " bakeMs=" + r.bakeMs + " mapperMs=" + r.mapperMs);

        // ---- production library compile (identical limits selection)
        long tL = System.nanoTime();
        PoseAnimationLibrary library = HostAnimationAssets.compileLibrary(
                "ysm:main", mergedClips, skeleton, bindPose,
                AnimationDecodeLimitsPolicy.limitsForModelId(r.name));
        r.libraryMs = (System.nanoTime() - tL) / 1_000_000L;
        r.decodedClips = 0;
        for (String clipKey : mergedClips.keySet()) {
            if (library.hasClip(clipKey)) {
                r.decodedClips++;
            } else {
                r.missingClips.add(clipKey);
            }
        }
        System.out.println(PREFIX + "library ms=" + r.libraryMs
                + " clipsInLibrary=" + library.names().size()
                + " decodeLimits=" + AnimationDecodeLimitsPolicy.limitsForModelId(r.name)
                + " decoded=" + r.decodedClips + "/" + r.requestedClips
                + " missing=" + r.missingClips.size());
        // Production already collects this at compile time (one WARN per model); print it here too
        // because the headless test JVM has no log binding.
        HostAnimationAssets.MissingBoneChannelReport missingBones =
                HostAnimationAssets.missingBoneChannels("ysm:main");
        if (missingBones != null) {
            System.out.println(PREFIX + "missingSkeletonBoneChannels=" + missingBones.channels()
                    + " (rotation=" + missingBones.rotationChannels() + ")"
                    + " first=" + missingBones.firstClip() + "/" + missingBones.firstBone()
                    + " clips=" + Math.min(6, missingBones.clips().size())
                    + " bones(first)=" + missingBones.bones().subList(0, Math.min(6, missingBones.bones().size())));
        }
        if (!r.missingClips.isEmpty()) {
            int shown = 0;
            for (String name : r.missingClips) {
                if (shown++ >= 24) {
                    System.out.println(PREFIX + "  missingClip ... +" + (r.missingClips.size() - 24) + " more");
                    break;
                }
                System.out.println(PREFIX + "  missingClip " + name);
            }
        }

        // ---- timeline / clip script compile cost (assembly-time, standalone measurement)
        long tT = System.nanoTime();
        for (Map.Entry<String, RawYsmModel.RawAnimationFile> entry : raw.mainEntity.animationFiles.entrySet()) {
            for (Map.Entry<String, RawYsmModel.RawAnimation> clipEntry : entry.getValue().animations.entrySet()) {
                long one = System.nanoTime();
                int statements = 0;
                for (RawYsmModel.RawTimelineEvent event : clipEntry.getValue().timelineEvents) {
                    if (event == null || event.events == null) {
                        continue;
                    }
                    statements += event.events.size();
                    AnimationMapper.parse(event.events, raw.properties.mergeMultilineExpr);
                }
                long spent = (System.nanoTime() - one) / 1_000_000L;
                if (spent > r.timelineMaxClipMs) {
                    r.timelineMaxClipMs = spent;
                    r.timelineMaxClip = clipEntry.getKey();
                }
                r.timelineStatements += statements;
            }
        }
        r.timelineCompileMs = (System.nanoTime() - tT) / 1_000_000L;
        System.out.println(PREFIX + "timeline compile ms=" + r.timelineCompileMs
                + " statements=" + r.timelineStatements
                + " slowestClip=" + r.timelineMaxClip + "(" + r.timelineMaxClipMs + "ms)");

        // ---- controllers: production compile, same call as HostAnimationProcessor.rebuildRuntimeControllers
        List<CodedControllerDefinition> defs = new ArrayList<>(controllerSpecs.size());
        long tC = System.nanoTime();
        for (Map.Entry<String, ControllerSpec> entry : controllerSpecs.entrySet()) {
            String slotName = entry.getKey();
            ControllerSpec spec = entry.getValue();
            PoseControllerDefinition compiled = spec.compile(library);
            if (compiled != null) {
                r.controllersDecoded++;
                defs.add(CodedControllerDefinition.hostDriven(slotName, 0.0, false, compiled));
            } else {
                r.controllersFailed++;
                r.failedControllers.add(slotName);
                defs.add(CodedControllerDefinition.hostDriven(slotName, 0.0, false));
            }
            for (Map.Entry<String, HostAnimationAssets.ControllerStateSpec> state : spec.states().entrySet()) {
                for (HostAnimationAssets.BlendEntry anim : state.getValue().animations()) {
                    String clipName = anim.animationName();
                    if (clipName == null || clipName.isBlank()) {
                        continue;
                    }
                    if (!library.hasClip(clipName)) {
                        r.missingControllerClips.add(slotName + "/" + state.getKey() + " -> " + clipName);
                    }
                }
            }
        }
        r.controllerCompileMs = (System.nanoTime() - tC) / 1_000_000L;
        System.out.println(PREFIX + "library ms=" + r.libraryMs
                + " controllers decoded=" + r.controllersDecoded + "/" + controllerSpecs.size()
                + " failed=" + r.failedControllers
                + " controllerCompileMs=" + r.controllerCompileMs);
        if (!r.missingControllerClips.isEmpty()) {
            System.out.println(PREFIX + "controller clips missing from library="
                    + r.missingControllerClips.size() + " (state entries resolve to the empty pose)");
            int shown = 0;
            for (String line : r.missingControllerClips) {
                if (shown++ >= 30) {
                    System.out.println(PREFIX + "  ctrlMissingClip ... +" + (r.missingControllerClips.size() - 30) + " more");
                    break;
                }
                System.out.println(PREFIX + "  ctrlMissingClip " + line);
            }
        }

        // ---- collection: same 8-arg constructor as HostAnimationProcessor.rebuildRuntimeControllers
        Map<String, Double> queries = new HashMap<>(32);
        queuedIdleQueries(queries);
        var probeDefs = new ArrayList<>(defs);
        Map<String, CodedControllerCommand> previewCommands = new LinkedHashMap<>();
        String cover = raw.properties.previewAnimation;
        boolean cardProbe = System.getenv("SM_PROBE_CARD") != null && cover != null && !cover.isBlank() && library.hasClip(cover);
        boolean dualRig = cardProbe && new com.micaftic.morpher.client.render.ModelScenePose(mainMesh).hasDualRigCardLayout();
        int frameSteps = dualRig ? com.micaftic.morpher.client.core.CardPreviewIsolationPolicy.LOCAL_AUTHORED_STEPS : budgetSteps;
        if (cardProbe) {
            probeDefs.add(CodedControllerDefinition.hostDriven("probe.cover", 0.0, false));
            previewCommands.put("probe.cover", new CodedControllerCommand(
                    CodedPlayDecision.CONTINUE, cover, CodedLoopMode.LOOP, 0.0, 1.0, false, false));
        }
        CodedAnimationCollection collection = new CodedAnimationCollection(
                library, bindPose, probeDefs, 12, 0x5EEDL, Map.of(), MolangHooks.empty(), new MolangVariableScope());
        System.out.println(PREFIX + "collection built defs=" + defs.size() + " blendSlots=12");

        // ---- what each JSON controller starts in, and what that state plays
        int ctrlShown = 0;
        for (Map.Entry<String, ControllerSpec> entry : controllerSpecs.entrySet()) {
            if (ctrlShown++ >= 8) {
                break;
            }
            ControllerSpec spec = entry.getValue();
            HostAnimationAssets.ControllerStateSpec initial = spec.states().get(spec.initialState());
            System.out.println(PREFIX + "controller " + entry.getKey()
                    + " initialState=" + spec.initialState()
                    + " states=" + spec.states().size());
            if (initial == null) {
                System.out.println(PREFIX + "  initialState MISSING from states map");
                continue;
            }
            int clipShown = 0;
            for (HostAnimationAssets.BlendEntry anim : initial.animations()) {
                if (clipShown++ >= 12) {
                    System.out.println(PREFIX + "    clip ... +" + (initial.animations().size() - 12) + " more");
                    break;
                }
                boolean inLibrary = library.hasClip(anim.animationName());
                String weight = anim.weight() == null ? "-" : anim.weight().source();
                System.out.println(PREFIX + "    clip " + anim.animationName()
                        + (inLibrary ? "" : " (MISSING)") + " weight=" + weight);
            }
            System.out.println(PREFIX + "    transitions=" + initial.transitions().size()
                    + " onEntry=" + initial.onEntry().size() + " onExit=" + initial.onExit().size());
        }

        // ---- A/B: 生成器只能驱动它 pick() 得到的骨；先看骨架里到底有哪些腿/臂骨。
        // EngineBasicActionClips.pick() 试 LeftLeg/LeftThigh/LeftUpperLeg，火花 645 骨的实际命名必须对得上，
        // 否则 build() 只驱动部分骨（甚至返回 null），台架必须把这件事变成数字。
        List<String> limbBones = new ArrayList<>();
        for (String boneName : skeleton.names()) {
            String lower = boneName.toLowerCase(Locale.ROOT);
            if (lower.contains("leg") || lower.contains("thigh") || lower.contains("arm")) {
                limbBones.add(boneName);
            }
        }
        System.out.println(PREFIX + "skeleton limb bones (leg/thigh/arm)=" + limbBones.size()
                + " " + limbBones.subList(0, Math.min(24, limbBones.size())));
        for (String candidate : new String[]{"LeftLeg", "RightLeg", "LeftArm", "RightArm", "Head",
                "AllBody", "Body", "Root", "UpBody"}) {
            System.out.println(PREFIX + "  limb candidate " + candidate + " present="
                    + new LinkedHashSet<>(skeleton.names()).contains(candidate));
        }

        // ---- A: 哪个控制器状态真的在播 walk —— 权重链决定「生成的 clip 有没有被播」。
        // 火花的 walk 状态权重是 !ctrl.tac_hold_gun && !ctrl.hold(…) && ctrl.parcool_state == ''，
        // 实际生效的可能是 slashblade:walk / tac:walk（权重链不同）。这里把每条引用 walk 的混合项
        // 连同它的权重表达式原文打出来，不猜。
        int walkBlends = 0;
        for (Map.Entry<String, ControllerSpec> entry : controllerSpecs.entrySet()) {
            for (Map.Entry<String, HostAnimationAssets.ControllerStateSpec> state
                    : entry.getValue().states().entrySet()) {
                for (HostAnimationAssets.BlendEntry anim : state.getValue().animations()) {
                    String clipName = anim.animationName();
                    if (clipName == null) {
                        continue;
                    }
                    String lower = clipName.toLowerCase(Locale.ROOT);
                    if (!(lower.equals("walk") || lower.endsWith(":walk"))) {
                        continue;
                    }
                    walkBlends++;
                    System.out.println(PREFIX + "  walkBlend " + entry.getKey() + "/" + state.getKey()
                            + " clip=" + clipName
                            + " inLibrary=" + library.hasClip(clipName)
                            + " weight=" + (anim.weight() == null ? "-" : anim.weight().source()));
                }
            }
        }
        System.out.println(PREFIX + "walkBlend entries=" + walkBlends);

        // ---- longest clips (a pathological clip shows up here)
        List<String> longest = new ArrayList<>();
        for (Map.Entry<String, ClipSpec> clip : mergedClips.entrySet()) {
            double len = clip.getValue().lengthSeconds();
            int keys = 0;
            for (RawYsmModel.RawBoneAnimation ba : clip.getValue().raw().boneAnimations) {
                keys += ba.rotation.size() + ba.position.size() + ba.scale.size();
            }
            longest.add(String.format(Locale.ROOT, "%s len=%.2fs keys=%d%s", clip.getKey(), len, keys,
                    library.hasClip(clip.getKey()) ? "" : " (MISSING)"));
        }
        longest.sort((x, y) -> Integer.compare(keyCount(y), keyCount(x)));
        System.out.println(PREFIX + "top clips by keyframe count: " + longest.subList(0, Math.min(5, longest.size())));
        StringBuilder clipNameDump = new StringBuilder();
        int perLine = 0;
        for (String clipName : mergedClips.keySet()) {
            if (perLine == 0) {
                clipNameDump.append(PREFIX).append("  clips: ");
            }
            clipNameDump.append(clipName).append(' ');
            if (++perLine >= 10) {
                System.out.println(clipNameDump.toString().trim());
                clipNameDump.setLength(0);
                perLine = 0;
            }
        }
        if (clipNameDump.length() > 0) {
            System.out.println(clipNameDump.toString().trim());
        }

        // ---- baseline: same collection without the JSON controllers (bind pose only)
        List<CodedControllerDefinition> bareDefs = new ArrayList<>(defs.size());
        for (Map.Entry<String, ControllerSpec> entry : controllerSpecs.entrySet()) {
            bareDefs.add(CodedControllerDefinition.hostDriven(entry.getKey(), 0.0, false));
        }
        CodedAnimationCollection bare = new CodedAnimationCollection(
                library, bindPose, bareDefs, 12, 0x5EEDL, Map.of(), MolangHooks.empty(), new MolangVariableScope());
        long tBase = System.nanoTime();
        for (int i = 0; i < 16; i++) {
            bare.evaluate(i + 1, (i + 1) * FRAME_NANOS,
                    new SceneInputs(queries, new MolangBindings(Map.of(), Map.of()), true,
                            SceneInputs.SyncMode.HOST, Map.of()),
                    new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken()));
        }
        r.baselineMs = (System.nanoTime() - tBase) / 16 / 1_000_000.0;
        System.out.println(PREFIX + "baseline (no JSON controllers, bind pose) perFrame ms=" + fmt(r.baselineMs));

        // ---- static: do the clips carry numeric rotation, or expression-driven rotation?
        Map<String, Boolean> skeletonNames = new LinkedHashMap<>();
        for (String boneName : skeleton.names()) {
            skeletonNames.put(boneName, Boolean.TRUE);
        }
        long rotChannels = 0;
        long rotNumberKf = 0;
        long rotExprKf = 0;
        long posChannels = 0;
        long posNumberKf = 0;
        long posExprKf = 0;
        long unmatchedChannels = 0;
        Map<String, Integer> unmatchedBones = new LinkedHashMap<>();
        Map<String, String> clipChannelSummary = new LinkedHashMap<>();
        for (Map.Entry<String, ClipSpec> entry : mergedClips.entrySet()) {
            ClipSpec clip = entry.getValue();
            int rot = 0;
            int rNum = 0;
            int rExpr = 0;
            int posNum = 0;
            int posExpr = 0;
            int unmatched = 0;
            for (RawYsmModel.RawBoneAnimation ba : clip.raw().boneAnimations) {
                if (ba == null) {
                    continue;
                }
                boolean known = skeletonNames.containsKey(ba.boneName);
                for (RawYsmModel.RawKeyframe kf : ba.rotation) {
                    boolean expr = isExpressionKf(kf);
                    rExpr += expr ? 1 : 0;
                    rNum += expr ? 0 : 1;
                }
                for (RawYsmModel.RawKeyframe kf : ba.position) {
                    boolean expr = isExpressionKf(kf);
                    posExpr += expr ? 1 : 0;
                    posNum += expr ? 0 : 1;
                }
                if (!ba.rotation.isEmpty()) {
                    rot++;
                    if (!known) {
                        unmatched++;
                        unmatchedBones.merge(ba.boneName, 1, Integer::sum);
                    }
                }
            }
            rotChannels += rot;
            rotNumberKf += rNum;
            rotExprKf += rExpr;
            posChannels += clip.raw().boneAnimations.stream().mapToInt(b -> b.position.isEmpty() ? 0 : 1).sum();
            posNumberKf += posNum;
            posExprKf += posExpr;
            unmatchedChannels += unmatched;
            clipChannelSummary.put(entry.getKey(), "rotChannels=" + rot + " rotKfNum=" + rNum
                    + " rotKfExpr=" + rExpr + " unmatched=" + unmatched);
        }
        System.out.println(PREFIX + "clip data: rotChannels=" + rotChannels
                + " rotKeyframes numeric=" + rotNumberKf + " expression=" + rotExprKf
                + " | posChannels=" + posChannels + " posKeyframes numeric=" + posNumberKf
                + " expression=" + posExprKf
                + " | rotChannelsOnUnknownBones=" + unmatchedChannels);
        // 原始旋转数值的量级：区分「作者写的就是小角度」与「解码后变小」
        double rawMax = 0.0;
        long rawOver10 = 0;
        long rawOver30 = 0;
        long rawComponents = 0;
        String rawMaxWhere = "-";
        for (Map.Entry<String, ClipSpec> entry : mergedClips.entrySet()) {
            for (RawYsmModel.RawBoneAnimation ba : entry.getValue().raw().boneAnimations) {
                for (RawYsmModel.RawKeyframe kf : ba.rotation) {
                    for (Object[] vec : new Object[][]{kf.postData, kf.preData}) {
                        if (vec == null) {
                            continue;
                        }
                        for (Object value : vec) {
                            if (!(value instanceof Number num)) {
                                continue;
                            }
                            rawComponents++;
                            double abs = Math.abs(num.doubleValue());
                            if (abs > rawMax) {
                                rawMax = abs;
                                rawMaxWhere = entry.getKey() + ":" + ba.boneName;
                            }
                            if (abs > 10.0) {
                                rawOver10++;
                            }
                            if (abs > 30.0) {
                                rawOver30++;
                            }
                        }
                    }
                }
            }
        }
        System.out.println(PREFIX + "raw rotation values: components=" + rawComponents
                + " maxAbs=" + fmt(rawMax) + " at=" + rawMaxWhere
                + " components>10deg=" + rawOver10 + " (>30deg=" + rawOver30 + ")");

        // ---- body clips one by one: does the pack's idle/walk/run carry rotation that survives?
        for (String body : new String[]{"idle", "walk", "run", "jump", "sneak", "swim", "sit", "fly"}) {
            ClipSpec clip = mergedClips.get(body);
            if (clip == null || !library.hasClip(body)) {
                System.out.println(PREFIX + "  body " + body + " -> absent");
                continue;
            }
            int rotCh = 0;
            int known = 0;
            int unknown = 0;
            List<String> unknownNames = new ArrayList<>();
            int kf = 0;
            for (RawYsmModel.RawBoneAnimation ba : clip.raw().boneAnimations) {
                if (ba.rotation.isEmpty()) {
                    continue;
                }
                rotCh++;
                kf += ba.rotation.size();
                if (skeletonNames.containsKey(ba.boneName)) {
                    known++;
                } else {
                    unknown++;
                    if (unknownNames.size() < 4) {
                        unknownNames.add(ba.boneName);
                    }
                }
            }
            StringBuilder curve = new StringBuilder();
            try {
                for (double t : new double[]{0.0, 0.25f, 0.5f, 1.0f}) {
                    BonePose sampled = HostAnimationAssets.sampleClipAt(library, body, t, 0.016, bindPose);
                    float[] srot = sampled.rotations();
                    float[] brot = bindPose.rotations();
                    float dMax = 0.0f;
                    int moved = 0;
                    for (int i = 0; i < srot.length / 3; i++) {
                        float d = Math.max(Math.abs(srot[i * 3] - brot[i * 3]),
                                Math.max(Math.abs(srot[i * 3 + 1] - brot[i * 3 + 1]),
                                        Math.abs(srot[i * 3 + 2] - brot[i * 3 + 2])));
                        dMax = Math.max(dMax, d);
                        if (d > 0.1f) {
                            moved++;
                        }
                    }
                    curve.append(" t=").append(t).append(":").append(fmt(dMax)).append("rad/").append(moved).append("b");
                }
            } catch (Throwable th) {
                curve.append(" threw ").append(th.getMessage());
            }
            System.out.println(PREFIX + "  body " + body + " rotChannels=" + rotCh + " keyframes=" + kf
                    + " knownBones=" + known + " unknownBones=" + unknown + unknownNames
                    + " delta vs bind:" + curve);
        }

        // ---- baked skeleton vs raw geometry: were animated bones pruned during baking?
        Set<String> rawNames = new LinkedHashSet<>();
        if (raw.mainEntity.mainModel != null) {
            for (RawYsmModel.RawBone bone : raw.mainEntity.mainModel.bones) {
                if (bone.name != null && !bone.name.isBlank()) {
                    rawNames.add(bone.name);
                }
            }
        }
        Set<String> bakedNames = new LinkedHashSet<>(skeleton.names());
        List<String> pruned = new ArrayList<>();
        for (String name : rawNames) {
            if (!bakedNames.contains(name)) {
                pruned.add(name);
            }
        }
        System.out.println(PREFIX + "bones: rawGeometry=" + rawNames.size() + " bakedSkeleton=" + bakedNames.size()
                + " presentInRawMissingInBaked=" + pruned.size()
                + " sample=" + pruned.subList(0, Math.min(10, pruned.size())));
        for (String probeName : new String[]{"LeftForeArmXiuziA", "RightArmXiuziA", "clothe", "long_h1"}) {
            System.out.println(PREFIX + "  bone " + probeName + " raw=" + rawNames.contains(probeName)
                    + " baked=" + bakedNames.contains(probeName));
        }

        // ---- per-controller ablation: where does the per-frame cost actually sit?
        for (int idx = 0; idx < defs.size(); idx++) {
            List<CodedControllerDefinition> only = List.of(defs.get(idx));
            CodedAnimationCollection one = new CodedAnimationCollection(
                    library, bindPose, only, 12, 0x5EEDL, Map.of(), MolangHooks.empty(),
                    new MolangVariableScope());
            long t = System.nanoTime();
            int frames = 30;
            for (int i = 0; i < frames; i++) {
                long frameId = 9000L + i;
                queries.put("life_time", frameId / 60.0);
                SceneInputs inputs = new SceneInputs(queries, new MolangBindings(Map.of(), Map.of()), true,
                        SceneInputs.SyncMode.HOST, Map.of());
                try {
                    one.evaluate(frameId, frameId * FRAME_NANOS, inputs,
                            new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken()));
                } catch (Throwable th) {
                    System.out.println(PREFIX + "  ablation " + defs.get(idx).name() + " threw "
                            + th.getClass().getSimpleName() + ": " + th.getMessage());
                    break;
                }
            }
            System.out.println(PREFIX + "  ablation only=" + defs.get(idx).name()
                    + " perFrameMs=" + fmt((System.nanoTime() - t) / frames / 1_000_000.0));
        }

        // ---- unit check: authored keyframe value vs bind pose vs sampled pose on the same bone
        ClipSpec runClip = mergedClips.get("run");
        if (runClip != null && library.hasClip("run")) {
            try {
                BonePose runPose = HostAnimationAssets.sampleClipAt(library, "run", 0.0, 0.016, bindPose);
                int shown = 0;
                for (RawYsmModel.RawBoneAnimation ba : runClip.raw().boneAnimations) {
                    if (ba.rotation.isEmpty() || !skeletonNames.containsKey(ba.boneName)) {
                        continue;
                    }
                    int idx = skeleton.names().indexOf(ba.boneName);
                    if (idx < 0) {
                        continue;
                    }
                    RawYsmModel.RawKeyframe kf = ba.rotation.get(0);
                    System.out.println(PREFIX + "  units run:" + ba.boneName
                            + " authored=" + Arrays.toString(kf.postData)
                            + " bind=" + fmt(bindPose.rotations()[idx * 3]) + "/"
                            + fmt(bindPose.rotations()[idx * 3 + 1]) + "/"
                            + fmt(bindPose.rotations()[idx * 3 + 2])
                            + " sampled=" + fmt(runPose.rotations()[idx * 3]) + "/"
                            + fmt(runPose.rotations()[idx * 3 + 1]) + "/"
                            + fmt(runPose.rotations()[idx * 3 + 2]));
                    if (++shown >= 3) {
                        break;
                    }
                }
            } catch (Throwable th) {
                System.out.println(PREFIX + "  units run threw " + th.getMessage());
            }
        }

        // 采样结果 vs bind pose 的绝对量级：如果两者都很大，说明 rest pose 本身就等于「动画姿态」
        float bindAbsMax = 0.0f;
        for (float v : bindPose.rotations()) {
            bindAbsMax = Math.max(bindAbsMax, Math.abs(v));
        }
        System.out.println(PREFIX + "bindPose rot maxAbs=" + fmt(bindAbsMax));
        String probeHeavy = mergedClips.containsKey("extra10") ? "extra10"
                : mergedClips.keySet().iterator().next();
        if (library.hasClip(probeHeavy)) {
            for (double t : new double[]{0.0, 1.0, 10.0, 50.0, 120.0}) {
                try {
                    BonePose sampled = HostAnimationAssets.sampleClipAt(library, probeHeavy, t, 0.016, bindPose);
                    float[] srot = sampled.rotations();
                    float[] brot = bindPose.rotations();
                    float sMax = 0.0f;
                    float dMax = 0.0f;
                    int moved = 0;
                    for (int i = 0; i < srot.length; i++) {
                        sMax = Math.max(sMax, Math.abs(srot[i]));
                        float d = Math.abs(srot[i] - brot[i]);
                        dMax = Math.max(dMax, d);
                        if (d > 1.0f) {
                            moved++;
                        }
                    }
                    System.out.println(PREFIX + "  probe " + probeHeavy + " t=" + t
                            + " sampledMaxAbs=" + fmt(sMax) + " deltaMaxAbs=" + fmt(dMax)
                            + " rotSlotsMoved=" + moved + "/" + srot.length);
                } catch (Throwable th) {
                    System.out.println(PREFIX + "  probe " + probeHeavy + " t=" + t + " threw " + th.getMessage());
                }
            }
        }
        if (!unmatchedBones.isEmpty()) {
            List<Map.Entry<String, Integer>> top = new ArrayList<>(unmatchedBones.entrySet());
            top.sort((x, y) -> Integer.compare(y.getValue(), x.getValue()));
            List<String> names = new ArrayList<>();
            for (int i = 0; i < Math.min(12, top.size()); i++) {
                names.add(top.get(i).getKey() + "(" + top.get(i).getValue() + ")");
            }
            System.out.println(PREFIX + "unmatched rotation bone names=" + unmatchedBones.size() + " " + names);
        }
        if (clipChannelSummary.containsKey("parallel0")) {
            System.out.println(PREFIX + "clip data parallel0: " + clipChannelSummary.get("parallel0"));
        }

        // ---- the heaviest clips: do they move, and where do their channels point?
        for (int i = 0; i < Math.min(5, longest.size()); i++) {
            String clipName = longest.get(i).substring(0, longest.get(i).indexOf(' '));
            ClipSpec clip = mergedClips.get(clipName);
            if (clip == null || !library.hasClip(clipName)) {
                System.out.println(PREFIX + "  heavy " + clipName + " not in library");
                continue;
            }
            List<String> unknown = new ArrayList<>();
            int known = 0;
            for (RawYsmModel.RawBoneAnimation ba : clip.raw().boneAnimations) {
                if (!skeletonNames.containsKey(ba.boneName)) {
                    if (unknown.size() < 4) {
                        unknown.add(ba.boneName);
                    }
                } else if (!ba.rotation.isEmpty()) {
                    known++;
                }
            }
            double best = 0.0;
            int moved = 0;
            try {
                BonePose sampled = HostAnimationAssets.sampleClipAt(library, clipName, 1.0, 0.016, bindPose);
                float[] srot = sampled.rotations();
                float[] brot = bindPose.rotations();
                for (int b = 0; b < srot.length / 3; b++) {
                    float d = Math.max(Math.abs(srot[b * 3] - brot[b * 3]),
                            Math.max(Math.abs(srot[b * 3 + 1] - brot[b * 3 + 1]),
                                    Math.abs(srot[b * 3 + 2] - brot[b * 3 + 2])));
                    if (d > 1.0f) {
                        moved++;
                    }
                    best = Math.max(best, d);
                }
            } catch (Throwable th) {
                System.out.println(PREFIX + "  heavy " + clipName + " sample threw " + th.getMessage());
            }
            System.out.println(PREFIX + "  heavy " + clipName + " " + longest.get(i)
                    + " knownRotBones=" + known + " unknownSample=" + unknown
                    + " sampledMaxRot=" + fmt(best) + " bonesMoved>1=" + moved);
        }


        Set<String> probeClips = new LinkedHashSet<>();
        for (ControllerSpec spec : controllerSpecs.values()) {
            HostAnimationAssets.ControllerStateSpec initial = spec.states().get(spec.initialState());
            if (initial == null) {
                continue;
            }
            for (HostAnimationAssets.BlendEntry anim : initial.animations()) {
                if (anim.animationName() != null && !anim.animationName().isBlank()) {
                    probeClips.add(anim.animationName());
                }
            }
        }
        // 注意：下面这一段用 HostAnimationAssets.sampleClipAt，查询表里只有 anim_time / life_time /
        // delta_time，没有 ground_speed —— 兜底生成的 walk/run/jump 通道在这里必然读 0（它们的振幅就是
        // ground_speed 的系数）。带宿主查询的判据是下面的 "library walk speed=" 与 WALK-CHECK 两段。
        for (String clipName : probeClips) {
            if (!library.hasClip(clipName)) {
                System.out.println(PREFIX + "  sample " + clipName + " -> NOT IN LIBRARY");
                continue;
            }
            double best = 0.0;
            String bestBone = "-";
            int movedBones = 0;
            for (double t : new double[]{0.0, 0.5, 1.0, 2.0}) {
                BonePose sampled;
                try {
                    sampled = HostAnimationAssets.sampleClipAt(library, clipName, t, 0.016, bindPose);
                } catch (Throwable th) {
                    System.out.println(PREFIX + "  sample " + clipName + " t=" + t + " threw "
                            + th.getClass().getSimpleName() + ": " + th.getMessage());
                    continue;
                }
                float[] srot = sampled.rotations();
                float[] brot = bindPose.rotations();
                int moved = 0;
                for (int i = 0; i < srot.length / 3; i++) {
                    float d = Math.max(Math.abs(srot[i * 3] - brot[i * 3]),
                            Math.max(Math.abs(srot[i * 3 + 1] - brot[i * 3 + 1]),
                                    Math.abs(srot[i * 3 + 2] - brot[i * 3 + 2])));
                    if (d > 1.0f) {
                        moved++;
                    }
                    if (d > best) {
                        best = d;
                        bestBone = skeleton.names().get(i);
                    }
                }
                movedBones = Math.max(movedBones, moved);
            }
            System.out.println(PREFIX + "  sample " + clipName + " maxRotDelta=" + fmt(best)
                    + (char) 176 + " on=" + bestBone + " bonesMoved>1" + (char) 176 + "=" + movedBones
                    + " " + clipChannelSummary.getOrDefault(clipName, ""));
        }

        // ---- 走路：把宿主状态快照设成 ctrl=walk（ground_speed>0.3），让**真控制器图**自己选 clip，
        // 逐帧量姿态相对 bind 的最大旋转。这是「引擎兜底生成的 walk 有没有让模型走起来」的判据：
        // 合成命令只能证明 clip 本身能算，真控制器图才能证明玩家走路时它真的被播出来。
        boolean walkNeedsFallback = false;
        {
            ClipSpec authoredWalk = mergedClips.get("walk");
            Set<String> boneNames = new LinkedHashSet<>(skeleton.names());
            walkNeedsFallback = authoredWalk == null
                    || HostAnimationAssets.isDeadPoseClip(authoredWalk, boneNames)
                    || HostAnimationAssets.isDegenerateLocomotionClip(authoredWalk, "walk", boneNames);
        }
        // ---- C in situ: 库里的 walk 到底是作者那 2 条常量通道，还是兜底生成的那张 6 骨 Molang 图？
        // 直接在**真实包编译出的库**上带 ground_speed 采样，看腿的数值随 anim_time 变不变。
        if (library.hasClip("walk")) {
            System.out.println(PREFIX + "library walk summary=" + library.clipSummary("walk"));
            int leftLeg = skeleton.names().indexOf("LeftLeg");
            int rightLeg = skeleton.names().indexOf("RightLeg");
            for (double speed : new double[]{0.0, 0.6}) {
                StringBuilder row = new StringBuilder(PREFIX + "  library walk speed=" + fmt(speed) + ":");
                for (double t : new double[]{0.0, 0.05, 0.1, 0.15, 0.2}) {
                    dev.spm.core.scene.MolangContext context = new dev.spm.core.scene.MolangContext(
                            Map.of("ground_speed", speed, "anim_time", t, "life_time", t, "delta_time", 1 / 60.0),
                            Map.of(), Map.of(),
                            new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken()));
                    try {
                        BonePose pose = library.sample("walk", t, context, bindPose);
                        float[] rot = pose.rotations();
                        row.append(" t=").append(fmt(t))
                                .append(" L=").append(fmt(rot[leftLeg * 3]))
                                .append(" R=").append(fmt(rot[rightLeg * 3]));
                    } catch (Throwable th) {
                        row.append(" t=").append(fmt(t)).append(" threw ").append(th.getMessage());
                    }
                }
                System.out.println(row);
            }
        } else {
            System.out.println(PREFIX + "library walk MISSING");
        }

        {
            // 播放层隔离：不经过包的控制器图，直接让一个宿主槽播 walk。若这里腿不动，问题在播放器/
            // 姿态写入；若这里腿动而真控制器图不动，问题在权重链（哪个 clip 真的被选）。
            List<CodedControllerDefinition> only = List.of(
                    CodedControllerDefinition.hostDriven("player.main", 0.0, false));
            Map<String, CodedControllerCommand> play = new LinkedHashMap<>();
            play.put("player.main", new CodedControllerCommand(
                    CodedPlayDecision.CONTINUE, "walk", CodedLoopMode.LOOP, 0.0, 1.0, false, false));
            WalkMotion forced = measureWalk(library, bindPose, skeleton, only, queries,
                    "walk", 6800L, 0.6, 40, budgetSteps, budgetDepth, play);
            System.out.println(PREFIX + "forced-slot walk clip (no pack controllers): frames=" + forced.frames
                    + " maxRotDelta=" + fmt(forced.maxDelta) + "rad on=" + forced.bestBone
                    + " limbSwing=" + forced.limbSwing());
        }

        {
            // 消融：一次只装一个控制器，看谁把腿的摆动带进最终姿态、谁又把 walk 的摆动盖掉。
            for (int idx = 0; idx < defs.size(); idx++) {
                WalkMotion single = measureWalk(library, bindPose, skeleton, List.of(defs.get(idx)), queries,
                        "walk", 7000L + idx * 200L, 0.6, 40, budgetSteps, budgetDepth);
                System.out.println(PREFIX + "  walkAblation only=" + defs.get(idx).name()
                        + " limbSwing=" + single.limbSwing());
            }
        }

        // ---- A(raw): 控制器状态里的权重字符串原文。BlendEntry.weight()==null 的意思只能是
        // 「作者没写权重」，不能是「权重表达式被丢了」——两者对走路的影响完全不同，必须看原文。
        for (RawYsmModel.RawAnimationControllerFile controllerFile : raw.mainEntity.animationControllerFiles) {
            for (RawYsmModel.RawAnimationController controller : controllerFile.controllers.values()) {
                for (RawYsmModel.RawControllerState state : controller.states) {
                    boolean mentions = false;
                    for (Map.Entry<String, String> anim : state.animations) {
                        String lower = anim.getKey() == null ? "" : anim.getKey().toLowerCase(Locale.ROOT);
                        if (lower.equals("walk") || lower.equals("fly") || lower.endsWith(":walk")) {
                            mentions = true;
                        }
                    }
                    if (!mentions) {
                        continue;
                    }
                    System.out.println(PREFIX + "rawController " + controller.animationName
                            + " state=" + state.name + " initial=" + controller.initialState);
                    for (Map.Entry<String, String> anim : state.animations) {
                        System.out.println(PREFIX + "    rawBlend " + anim.getKey() + " weight=["
                                + anim.getValue() + "]");
                    }
                    for (Map.Entry<String, String> transition : state.transitions) {
                        System.out.println(PREFIX + "    rawTransition " + transition.getKey() + " if ["
                                + transition.getValue() + "]");
                    }
                }
            }
        }

        WalkMotion walking = measureWalk(library, bindPose, skeleton, defs, queries,
                "walk", 6000L, 0.6, 40, budgetSteps, budgetDepth);
        WalkMotion standing = measureWalk(library, bindPose, skeleton, defs, queries,
                "idle", 6500L, 0.0, 20, budgetSteps, budgetDepth);
        List<CodedControllerDefinition> fallbackSlot = List.of(
                CodedControllerDefinition.hostDriven("player.main", 0.0, false));
        Map<String, CodedControllerCommand> fallbackPlay = Map.of("player.main", new CodedControllerCommand(
                CodedPlayDecision.CONTINUE, "walk", CodedLoopMode.LOOP, 0.0, 1.0, false, false));
        WalkMotion fallbackStanding = measureWalk(library, bindPose, skeleton, fallbackSlot, queries,
                "walk", 6850L, 0.0, 20, budgetSteps, budgetDepth, fallbackPlay);
        System.out.println(PREFIX + "walk(ctrl=walk, ground_speed=0.6): frames=" + walking.frames
                + " framesMoved>0.1rad=" + walking.movedFrames
                + " maxRotDelta=" + fmt(walking.maxDelta) + "rad on=" + walking.bestBone
                + " limbSwing=" + walking.limbSwing()
                + " selectedClips=" + limit(walking.selected, 8));
        System.out.println(PREFIX + "stand(ctrl=idle, ground_speed=0): frames=" + standing.frames
                + " maxRotDelta=" + fmt(standing.maxDelta) + "rad on=" + standing.bestBone
                + " limbSwing=" + standing.limbSwing());
        System.out.println(PREFIX + "WALK-CHECK needsFallback=" + walkNeedsFallback
                + " walkLegSwing=" + fmt(walking.swing("LeftLeg")) + "/" + fmt(walking.swing("RightLeg"))
                + "/" + fmt(walking.swing("LeftArm")) + "/" + fmt(walking.swing("RightArm")) + "rad"
                + " standLegSwing=" + fmt(standing.swing("LeftLeg")) + "/" + fmt(standing.swing("RightLeg"))
                + "/" + fmt(standing.swing("LeftArm")) + "/" + fmt(standing.swing("RightArm")) + "rad");
        // ---- 300 frames at 60Hz, production retry semantics
        Map<MolangBindings.Call, MolangValue> calls = new LinkedHashMap<>();
        // PRODUCTION MIRROR: HostAnimationProcessor.prefetchKnownCalls() fills knownCallRequests from
        // this exact AST scan (AnimationProgramAnalyzer.literalCalls) before the first frame, so the
        // per-frame map is pre-seeded instead of discovering every literal call site by burning a
        // full re-evaluation each. Anything the scan cannot predict (dynamic arguments) is still
        // discovered by the retry loop, exactly like production.
        int prefetchedCalls = seedProductionPrefetch(calls, mergedClips, controllerSpecs);
        System.out.println(PREFIX + "production prefetch seeded=" + prefetchedCalls
                + " literal call site(s) into the per-frame binding map");
        long[] frameNanos = new long[FRAMES];
        int[] budgetUsed = new int[FRAMES];
        int[] attemptsPerFrame = new int[FRAMES];
        Map<String, ThrowableRecord> seen = new LinkedHashMap<>();
        double prevRotSum = Double.NaN;
        long contributingTotal = 0;
        int contributingFrames = 0;

        for (int i = 0; i < FRAMES; i++) {
            int frameIndex = i + 1;
            queries.put("life_time", frameIndex / 60.0);
            queries.put("anim_time", frameIndex / 60.0);
            queries.put("time_stamp", (double) frameIndex * 20L / 60L);
            long frameId = frameIndex;
            long nanos = frameIndex * FRAME_NANOS;
            long tFrame = System.nanoTime();
            CodedPoseFrame frame = null;
            Throwable failure = null;
            ScriptBudget lastBudget = null;
            int attempt = 0;
            for (attempt = 1; attempt <= 128; attempt++) {
                ScriptBudget budget = new ScriptBudget(frameSteps, budgetDepth, new CancellationToken());
                lastBudget = budget;
                SceneInputs inputs = new SceneInputs(queries,
                        new MolangBindings(Map.of(), calls), true, SceneInputs.SyncMode.HOST, Map.of(), previewCommands);
                try {
                    frame = collection.evaluate(frameId, nanos, inputs, budget);
                    break;
                } catch (MolangException missing) {
                    var req = missing.bindingRequest().orElse(null);
                    if (req == null || calls.containsKey(req)) {
                        failure = missing;
                        r.bindingRequests.add(missing.reason() + ":" + missing.getMessage());
                        break;
                    }
                    r.bindingRequests.add("binding " + req.name());
                    if (System.getenv("SM_PROBE_CALLS") != null) {
                        System.out.println(PREFIX + "  discover " + req);
                    }
                    calls.put(req, MolangValue.number(0.0));
                } catch (Throwable th) {
                    failure = th;
                    break;
                }
            }
            frameNanos[i] = System.nanoTime() - tFrame;
            attemptsPerFrame[i] = attempt;
            r.attemptsTotal += attempt;
            r.attemptsMax = Math.max(r.attemptsMax, attempt);
            if (lastBudget != null) {
                budgetUsed[i] = (int) Math.min(Integer.MAX_VALUE, frameSteps - lastBudget.remainingSteps());
            }
            if (frame != null) {
                r.okFrames++;
                r.lastStep = frame.step();
                double rotSum = 0.0;
                for (float v : frame.pose().rotations()) {
                    rotSum += Math.abs(v);
                }
                if (!Double.isNaN(prevRotSum) && Math.abs(rotSum - prevRotSum) > 1e-6) {
                    r.poseChangedFrames++;
                }
                prevRotSum = rotSum;
                r.effectsTotal += frame.effects().size();
                int contributing = 0;
                for (CodedControllerSnapshot snap : frame.controllers()) {
                    if (snap.contributing()) {
                        contributing++;
                        if (snap.selectedClip() != null && !snap.selectedClip().isBlank()) {
                            r.selectedClips.add(snap.name() + "=" + snap.selectedClip());
                        }
                    }
                }
                if (frameIndex <= 12) {
                    for (var cost : collection.lastCost().controllers()) {
                        if (cost.degraded()) System.out.println(PREFIX + "degraded=" + cost);
                    }
                }
                if (frameIndex == 30 && mainMesh != null) {
                    reportGeometry("bind", mainMesh, bindPose);
                    String preview = raw.properties.previewAnimation;
                    System.out.println(PREFIX+"preview="+preview);
                    if (preview != null && !preview.isBlank() && library.hasClip(preview)) {
                        try {
                            var ctx = new dev.spm.core.scene.MolangContext(Map.of(), Map.of(), Map.of(),
                                    new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken()));
                            reportGeometry("authored", mainMesh, library.sample(preview, 0.5, ctx, bindPose));
                        } catch (RuntimeException ex) { System.out.println(PREFIX+"preview sample: "+ex); }
                    }
                    reportGeometry("animated", mainMesh, frame.pose());
                    if (dualRig || com.micaftic.morpher.client.core.CardPreviewIsolationPolicy.liveCardPreviewAllowed(skeleton.boneCount())) {
                        reportGeometry("card", mainMesh, frame.pose());
                    } else {
                        reportGeometry("staticCard", mainMesh, bindPose);
                    }
                }
                if (frameIndex == 30 || frameIndex == 90 || frameIndex == 150 || frameIndex == 240) {
                    System.out.println(PREFIX + "pose@frame" + frameIndex + " step=" + frame.step()
                            + " time=" + fmt(frame.timeSeconds()) + "s "
                            + poseDiag(frame.pose(), bindPose, skeleton));
                }
                if (!frame.controllers().isEmpty()) {
                    contributingTotal += contributing;
                    contributingFrames++;
                }
            } else {
                r.failedFrames++;
                Throwable th = failure != null ? failure : new IllegalStateException("evaluate returned null");
                ThrowableRecord record = new ThrowableRecord(th, frameIndex, 12);
                ThrowableRecord existing = seen.get(record.key);
                if (existing == null) {
                    seen.put(record.key, record);
                    r.exceptions.add(record);
                } else {
                    existing.count++;
                }
            }
        }
        r.frames = FRAMES;
        r.contributingAvg = contributingFrames == 0 ? 0.0 : (double) contributingTotal / contributingFrames;
        r.p50 = percentile(frameNanos, 50);
        r.p95 = percentile(frameNanos, 95);
        r.max = Arrays.stream(frameNanos).max().orElse(0L) / 1_000_000.0;
        int[] sortedBudget = budgetUsed.clone();
        Arrays.sort(sortedBudget);
        r.budgetP50 = sortedBudget[sortedBudget.length / 2];
        r.budgetMax = sortedBudget[sortedBudget.length - 1];

        System.out.println(PREFIX + "controllerFailures=" + collection.controllerFailures());
        // Preserve frame diagnostics even when a locomotion assertion fails.
        if (walkNeedsFallback) {
            // 兜底生成器存在的唯一理由就是这一条：作者把 walk 存成了常量姿势，走路必须还有可见摆动；
            // 站立时必须保持静止（振幅按 ground_speed 收为 0）。
            org.junit.jupiter.api.Assertions.assertTrue(walking.maxDelta > 0.1,
                    "engine-generated walk must swing the limbs while walking; measured max rotation delta vs bind = "
                            + fmt(walking.maxDelta) + "rad on " + walking.bestBone);
            org.junit.jupiter.api.Assertions.assertTrue(walking.swing("LeftLeg") > 0.1
                            || walking.swing("RightLeg") > 0.1,
                    "the leg must swing while ctrl=walk and ground_speed>0.3; measured swing left/right = "
                            + fmt(walking.swing("LeftLeg")) + "/" + fmt(walking.swing("RightLeg")) + "rad");
            org.junit.jupiter.api.Assertions.assertTrue(fallbackStanding.swing("LeftLeg") < 0.1
                            && fallbackStanding.swing("RightLeg") < 0.1,
                    "fallback walk at ground_speed=0 must stay still; measured fallback leg swing = "
                            + fmt(fallbackStanding.swing("LeftLeg")) + "/" + fmt(fallbackStanding.swing("RightLeg"))
                            + "rad (full standing = " + fmt(standing.swing("LeftLeg")) + "/" + fmt(standing.swing("RightLeg")) + "rad)");
        }
        // ---- catch-up phase: what ONE render frame costs when the client only reaches 10 FPS.
        // production calls evaluate() once per render frame; spm-core's fixed-step clock then advances
        // several 60Hz steps in that single call. This measures exactly that, so the FPS feedback loop
        // (slow frame -> more catch-up steps -> slower frame) becomes a number instead of a guess.
        long[] catchUpNanos = new long[20];
        long prevStep = collection.evaluate(FRAMES + 1L, FRAMES * FRAME_NANOS,
                new SceneInputs(queries, new MolangBindings(Map.of(), calls), true,
                        SceneInputs.SyncMode.HOST, Map.of()),
                new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken())).step();
        long tCatch = System.nanoTime();
        for (int i = 0; i < catchUpNanos.length; i++) {
            long nanos = (FRAMES + 2L + i) * 100_000_000L;
            queries.put("life_time", nanos / 1_000_000_000.0);
            long t = System.nanoTime();
            SceneInputs inputs = new SceneInputs(queries, new MolangBindings(Map.of(), calls), true,
                    SceneInputs.SyncMode.HOST, Map.of());
            try {
                CodedPoseFrame f = collection.evaluate(2000L + i, nanos, inputs,
                        new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken()));
                long step = f.step();
                r.catchUpStepsTotal += (int) Math.max(0, step - prevStep);
                prevStep = step;
            } catch (Throwable th) {
                r.catchUpMsMax = Math.max(r.catchUpMsMax, (System.nanoTime() - t) / 1_000_000.0);
            }
            catchUpNanos[i] = System.nanoTime() - t;
        }
        r.catchUpMsTotal = (System.nanoTime() - tCatch) / 1_000_000.0;
        for (long v : catchUpNanos) {
            r.catchUpMsMax = Math.max(r.catchUpMsMax, v / 1_000_000.0);
        }
        Arrays.sort(catchUpNanos);
        r.catchUpMsP50 = catchUpNanos[catchUpNanos.length / 2] / 1_000_000.0;
        r.catchUpFrames = catchUpNanos.length;
        System.out.println(PREFIX + "10fps catch-up: renderFrames=" + r.catchUpFrames
                + " stepsAdvanced=" + r.catchUpStepsTotal
                + " perRenderFrame p50=" + fmt(r.catchUpMsP50) + "ms max=" + fmt(r.catchUpMsMax) + "ms"
                + " total=" + fmt(r.catchUpMsTotal) + "ms");

        // ---- the same 10 FPS stall, but through the production per-render-frame step ceiling
        // (HostAnimationStepBudget, ANIMATION_STEP_BUDGET). Production never hands the core a 100 ms
        // jump: the clock is clamped to the ceiling and the rest of the delta is dropped, so this is
        // the number that decides whether the FPS feedback loop can still form.
        com.micaftic.morpher.client.core.HostAnimationStepBudget hostBudget =
                new com.micaftic.morpher.client.core.HostAnimationStepBudget();
        CodedAnimationCollection capped = new CodedAnimationCollection(
                library, bindPose, defs, 12, 0x5EEDL, Map.of(), MolangHooks.empty(), new MolangVariableScope());
        long cappedClock = 0L;
        long cappedPhase = 0L;
        long cappedFrame = 4000L;
        // Warm the clock at 60 FPS first so the stall starts from a steady state, exactly like a client
        // that was fine and then walked into a heavy area.
        for (int i = 0; i < 60; i++) {
            cappedFrame++;
            long target = cappedClock + FRAME_NANOS;
            var clamp = hostBudget.clamp(target, cappedClock, cappedPhase,
                    com.micaftic.morpher.client.core.HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, cappedFrame);
            long nanos = clamp.nanos();
            queries.put("life_time", nanos / 1_000_000_000.0);
            try {
                capped.evaluate(cappedFrame, nanos,
                        new SceneInputs(queries, new MolangBindings(Map.of(), calls), true,
                                SceneInputs.SyncMode.HOST, Map.of()),
                        new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken()));
            } catch (Throwable ignored) {
                // reported through the unbounded phase above
            }
            cappedClock = nanos;
            cappedPhase = nanos % 1_000_000_000L;
        }
        long[] cappedNanos = new long[20];
        long cappedStepsTotal = 0;
        long priorStep = -1L;
        for (int i = 0; i < cappedNanos.length; i++) {
            cappedFrame++;
            long target = cappedClock + 100_000_000L;
            var clamp = hostBudget.clamp(target, cappedClock, cappedPhase,
                    com.micaftic.morpher.client.core.HostAnimationStepBudget.DEFAULT_MAX_STEPS_PER_FRAME, cappedFrame);
            long nanos = clamp.nanos();
            queries.put("life_time", nanos / 1_000_000_000.0);
            long start = System.nanoTime();
            try {
                CodedPoseFrame frame = capped.evaluate(cappedFrame, nanos,
                        new SceneInputs(queries, new MolangBindings(Map.of(), calls), true,
                                SceneInputs.SyncMode.HOST, Map.of()),
                        new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken()));
                if (priorStep >= 0L) cappedStepsTotal += Math.max(0L, frame.step() - priorStep);
                priorStep = frame.step();
            } catch (Throwable ignored) {
                // reported through the unbounded phase above
            }
            cappedNanos[i] = System.nanoTime() - start;
            cappedClock = nanos;
            cappedPhase = nanos % 1_000_000_000L;
        }
        Arrays.sort(cappedNanos);
        System.out.println(PREFIX + "10fps catch-up WITH production step ceiling: renderFrames="
                + cappedNanos.length + " droppedSteps=" + hostBudget.droppedSteps()
                + " perRenderFrame p50=" + fmt(cappedNanos[cappedNanos.length / 2] / 1_000_000.0) + "ms"
                + " max=" + fmt(cappedNanos[cappedNanos.length - 1] / 1_000_000.0) + "ms");
        for (var tl : collection.lastCost().timelines()) {
            if (tl.lastChargedSteps() >= 500 || tl.skipped() > 0 || tl.lastDivisor() > 1) {
                System.out.println(PREFIX + "timelineUsage id=" + tl.programId() + " pure=" + tl.purePhysics()
                        + " divisor=" + tl.lastDivisor() + " exec=" + tl.executions()
                        + " skip=" + tl.skipped() + " ewmaSteps=" + tl.ewmaChargedSteps());
            }
        }

        // ---- 全部 clip 逐条采样：哪些 clip 真的让骨骼转起来（主身体动作是否存在）
        long tAll = System.nanoTime();
        List<String> movers = new ArrayList<>();
        int sampledClips = 0;
        int threwClips = 0;
        Map<String, String> firstThrow = new LinkedHashMap<>();
        for (Map.Entry<String, ClipSpec> entry : mergedClips.entrySet()) {
            String clipName = entry.getKey();
            if (!library.hasClip(clipName)) {
                continue;
            }
            sampledClips++;
            double best = 0.0;
            String bestBone = "-";
            int moved = 0;
            try {
                for (double t : new double[]{0.0, 0.5, 1.0}) {
                    BonePose sampled = HostAnimationAssets.sampleClipAt(library, clipName, t, 0.016, bindPose);
                    float[] srot = sampled.rotations();
                    float[] brot = bindPose.rotations();
                    for (int i = 0; i < srot.length / 3; i++) {
                        float d = Math.max(Math.abs(srot[i * 3] - brot[i * 3]),
                                Math.max(Math.abs(srot[i * 3 + 1] - brot[i * 3 + 1]),
                                        Math.abs(srot[i * 3 + 2] - brot[i * 3 + 2])));
                        if (d > 1.0f) {
                            moved++;
                        }
                        if (d > best) {
                            best = d;
                            bestBone = skeleton.names().get(i);
                        }
                    }
                }
            } catch (Throwable th) {
                threwClips++;
                firstThrow.putIfAbsent(clipName, th.getClass().getSimpleName() + ": " + th.getMessage());
                continue;
            }
            if (best > 1.0) {
                movers.add(String.format(Locale.ROOT, "%s=%.1f deg@%s(moved=%d)", clipName, best, bestBone, moved));
            }
        }
        movers.sort((x, y) -> Double.compare(parseDeg(y), parseDeg(x)));
        System.out.println(PREFIX + "clip sampling: sampled=" + sampledClips
                + " clipsThatRotateBones=" + movers.size()
                + " clipsThatThrew=" + threwClips
                + " ms=" + (System.nanoTime() - tAll) / 1_000_000L);
        if (!movers.isEmpty()) {
            System.out.println(PREFIX + "  rotating clips top: "
                    + movers.subList(0, Math.min(12, movers.size())));
        }
        if (!firstThrow.isEmpty()) {
            List<String> sample = new ArrayList<>();
            int i = 0;
            for (Map.Entry<String, String> e : firstThrow.entrySet()) {
                if (i++ >= 6) {
                    break;
                }
                sample.add(e.getKey() + " -> " + e.getValue());
            }
            System.out.println(PREFIX + "  clip sample throws=" + firstThrow.size() + " " + sample);
        }

        // ---- synthetic host slot: does the body pose at all when something plays a body clip?
        String bodyClip = null;
        for (String candidate : new String[]{"idle", "walk", "run", "sneak", "fly"}) {
            if (library.hasClip(candidate)) {
                bodyClip = candidate;
                break;
            }
        }
        if (bodyClip != null) {
            List<CodedControllerDefinition> mainDefs = new ArrayList<>(defs);
            mainDefs.add(CodedControllerDefinition.hostDriven("player.main", 2.0, false));
            CodedAnimationCollection withMain = new CodedAnimationCollection(
                    library, bindPose, mainDefs, 12, 0x5EEDL, Map.of(), MolangHooks.empty(),
                    new MolangVariableScope());
            Map<String, CodedControllerCommand> cmds = new LinkedHashMap<>();
            cmds.put("player.main", new CodedControllerCommand(
                    CodedPlayDecision.CONTINUE, bodyClip, CodedLoopMode.LOOP, 0.0, 1.0, false, false));
            long tMain = System.nanoTime();
            int mainFrames = 60;
            long lastStepMain = -1;
            for (int i = 0; i < mainFrames; i++) {
                long frameId = 5000L + i;
                long nanos = frameId * FRAME_NANOS;
                queries.put("life_time", frameId / 60.0);
                SceneInputs inputs = new SceneInputs(queries, new MolangBindings(Map.of(), calls), true,
                        SceneInputs.SyncMode.HOST, Map.of(), cmds);
                try {
                    CodedPoseFrame f = withMain.evaluate(frameId, nanos, inputs,
                            new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken()));
                    lastStepMain = f.step();
                    if (i == mainFrames - 1) {
                        System.out.println(PREFIX + "withMain slot player.main clip=" + bodyClip
                                + " step=" + f.step() + " " + poseDiag(f.pose(), bindPose, skeleton));
                    }
                } catch (Throwable th) {
                    System.out.println(PREFIX + "withMain frame threw " + th.getClass().getSimpleName()
                            + ": " + th.getMessage());
                    break;
                }
            }
            System.out.println(PREFIX + "withMain 60 frames ms="
                    + (System.nanoTime() - tMain) / 1_000_000L + " lastStep=" + lastStepMain);
        } else {
            System.out.println(PREFIX + "withMain skipped: no idle/walk/run/sneak/fly clip in library");
        }

        // ---- strict bindings: what production actually does for calls the host does not implement.
        // HostMolangBindings.resolveCall returns MolangValue.missing() for an unknown name (its
        // `default -> missing` branch), so a second attempt in evaluateCodedWithRetry sees the call
        // present but MISSING. This phase reproduces that instead of the friendly 0.0 used above.
        Map<MolangBindings.Call, MolangValue> strictCalls = new LinkedHashMap<>();
        CodedAnimationCollection strict = new CodedAnimationCollection(
                library, bindPose, defs, 12, 0x5EEDL, Map.of(), MolangHooks.empty(), new MolangVariableScope());
        int strictOk = 0;
        int strictFailed = 0;
        int strictAttempts = 0;
        Map<String, ThrowableRecord> strictSeen = new LinkedHashMap<>();
        long strictMs = 0L;
        for (int i = 0; i < 60; i++) {
            long frameId = 7000L + i;
            long nanos = frameId * FRAME_NANOS;
            CodedPoseFrame frame = null;
            Throwable failure = null;
            long t = System.nanoTime();
            int attempt = 0;
            for (attempt = 1; attempt <= 128; attempt++) {
                ScriptBudget budget = new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken());
                SceneInputs inputs = new SceneInputs(queries, new MolangBindings(Map.of(), strictCalls), true,
                        SceneInputs.SyncMode.HOST, Map.of());
                try {
                    frame = strict.evaluate(frameId, nanos, inputs, budget);
                    break;
                } catch (MolangException missing) {
                    var req = missing.bindingRequest().orElse(null);
                    if (req == null || strictCalls.containsKey(req)) {
                        failure = missing;
                        break;
                    }
                    strictCalls.put(req, MolangValue.missing());
                } catch (Throwable th) {
                    failure = th;
                    break;
                }
            }
            strictMs += System.nanoTime() - t;
            strictAttempts += attempt;
            if (frame != null) {
                strictOk++;
            } else {
                strictFailed++;
                Throwable th = failure != null ? failure : new IllegalStateException("evaluate returned null");
                ThrowableRecord record = new ThrowableRecord(th, (int) frameId, 12);
                ThrowableRecord existing = strictSeen.get(record.key);
                if (existing == null) {
                    strictSeen.put(record.key, record);
                } else {
                    existing.count++;
                }
            }
        }
        System.out.println(PREFIX + "strictBindings(host returns missing): frames=60 ok=" + strictOk
                + " failed=" + strictFailed + " attempts=" + strictAttempts
                + " perFrameMs=" + fmt(strictMs / 60.0 / 1_000_000.0)
                + " requests=" + strictCalls.size());
        System.out.println(PREFIX + "timeline ceiling available="
                + com.micaftic.morpher.client.core.TimelineBudgetBridge.available()
                + " configured=" + com.micaftic.morpher.client.core.HostAnimatable.configuredTimelineInstructionBudget()
                + " instructions/step");
        try {
            Class<?> probe = Class.forName("dev.spm.core.scene.TempProbe");
            String report = (String) probe.getMethod("report").invoke(null);
            System.out.print(report);
            probe.getMethod("reset").invoke(null);
        } catch (ReflectiveOperationException ignored) {
            // production core jar has no probe
        }
        for (ThrowableRecord rec : strictSeen.values()) {
            System.out.println(PREFIX + "  strict exception " + rec.className + ": " + rec.message
                    + " @ frame " + rec.frame + " (x" + rec.count + ")");
            int shown = 0;
            for (String line : rec.stack) {
                if (shown++ >= 5) {
                    break;
                }
                System.out.println(PREFIX + "    at " + line);
            }
        }

    }

    // ---------------------------------------------------------------- walk motion

    /** Bones a generated locomotion clip is supposed to drive, sampled by name when present. */
    private static final List<String> LIMB_PROBES = List.of(
            "LeftLeg", "RightLeg", "LeftArm", "RightArm", "Head", "AllBody");

    /**
     * One "would the player see it move" measurement: run the pack's <b>own</b> controller graph with a
     * fixed host state snapshot ({@code ctrl=<action>}, {@code ground_speed=<speed>}) and keep, per limb
     * bone, the range each rotation component takes over the run.
     *
     * <p>Range, not "delta vs bind", is the honest signal: other clips in a 645-bone pack legitimately
     * pin a bone away from its bind pose (火花's sword-hand chain sits at 1.7 rad), so a delta-vs-bind
     * number cannot tell "this bone is held in a pose" from "this bone swings". A bone that only holds a
     * pose has range 0; a walk cycle has range ≈ its amplitude.</p>
     */
    private record WalkMotion(int frames, int movedFrames, double maxDelta, String bestBone,
                              Set<String> selected, Map<String, double[]> ranges) {
        double swing(String bone) {
            double[] range = ranges.get(bone);
            return range == null ? 0.0 : Math.max(0.0, range[1] - range[0]);
        }

        String limbSwing() {
            StringBuilder text = new StringBuilder();
            for (String bone : LIMB_PROBES) {
                if (ranges.get(bone) == null) {
                    continue;
                }
                if (text.length() > 0) {
                    text.append(' ');
                }
                text.append(bone).append('=').append(fmt(swing(bone)));
            }
            return text.toString();
        }
    }

    private static WalkMotion measureWalk(
            PoseAnimationLibrary library, BonePose bindPose, Skeleton skeleton,
            List<CodedControllerDefinition> defs, Map<String, Double> baseQueries,
            String action, long firstFrameId, double groundSpeed, int frames,
            int budgetSteps, int budgetDepth) {
        return measureWalk(library, bindPose, skeleton, defs, baseQueries, action, firstFrameId,
                groundSpeed, frames, budgetSteps, budgetDepth, Map.of());
    }

    private static WalkMotion measureWalk(
            PoseAnimationLibrary library, BonePose bindPose, Skeleton skeleton,
            List<CodedControllerDefinition> defs, Map<String, Double> baseQueries,
            String action, long firstFrameId, double groundSpeed, int frames,
            int budgetSteps, int budgetDepth, Map<String, CodedControllerCommand> commands) {
        Map<String, Double> queries = new LinkedHashMap<>(baseQueries);
        for (Map.Entry<String, MolangValue> entry : com.micaftic.morpher.client.core.CoreVanillaController
                .snapshot(Set.of(action), false, false, false).entrySet()) {
            queries.put(entry.getKey(), entry.getValue().number());
        }
        queries.put("ground_speed", groundSpeed);
        queries.put("vertical_speed", 0.0);
        queries.put("walk_distance", groundSpeed);
        queries.put("modified_distance_moved", groundSpeed);
        queries.put("is_on_ground", 1.0);
        Map<MolangBindings.Call, MolangValue> calls = new LinkedHashMap<>();
        CodedAnimationCollection collection = new CodedAnimationCollection(
                library, bindPose, defs, 12, 0x5EEDL, Map.of(), MolangHooks.empty(),
                new MolangVariableScope());
        Map<String, double[]> ranges = new LinkedHashMap<>();
        Set<String> selected = new LinkedHashSet<>();
        float[] bindRot = bindPose.rotations();
        double maxDelta = 0.0;
        String bestBone = "-";
        int movedFrames = 0;
        int ran = 0;
        for (int i = 0; i < frames; i++) {
            long frameId = firstFrameId + i;
            double seconds = frameId / 60.0;
            queries.put("life_time", seconds);
            queries.put("anim_time", seconds);
            CodedPoseFrame frame = null;
            for (int attempt = 1; attempt <= 512; attempt++) {
                ScriptBudget budget = new ScriptBudget(budgetSteps, budgetDepth, new CancellationToken());
                SceneInputs inputs = new SceneInputs(queries, new MolangBindings(Map.of(), calls), true,
                        SceneInputs.SyncMode.HOST, Map.of(), commands);
                try {
                    frame = collection.evaluate(frameId, frameId * FRAME_NANOS, inputs, budget);
                    break;
                } catch (MolangException missing) {
                    var request = missing.bindingRequest().orElse(null);
                    if (request == null || calls.containsKey(request)) {
                        System.out.println(PREFIX + "  " + action + " frame threw: " + missing.getMessage());
                        break;
                    }
                    calls.put(request, MolangValue.number(0.0));
                } catch (Throwable th) {
                    System.out.println(PREFIX + "  " + action + " frame threw "
                            + th.getClass().getSimpleName() + ": " + th.getMessage());
                    break;
                }
            }
            if (frame == null) {
                break;
            }
            ran++;
            for (CodedControllerSnapshot snap : frame.controllers()) {
                if (snap.contributing() && snap.selectedClip() != null && !snap.selectedClip().isBlank()) {
                    selected.add(snap.name() + "=" + snap.selectedClip());
                }
            }
            float[] rot = frame.pose().rotations();
            double frameMax = 0.0;
            int bones = Math.min(rot.length, bindRot.length) / 3;
            for (int bone = 0; bone < bones; bone++) {
                String name = skeleton.names().get(bone);
                double[] range = ranges.get(name);
                if (range != null || LIMB_PROBES.contains(name)) {
                    if (range == null) {
                        range = new double[]{Double.MAX_VALUE, -Double.MAX_VALUE};
                        ranges.put(name, range);
                    }
                    for (int c = 0; c < 3; c++) {
                        range[0] = Math.min(range[0], rot[bone * 3 + c]);
                        range[1] = Math.max(range[1], rot[bone * 3 + c]);
                    }
                }
                double delta = Math.max(Math.abs(rot[bone * 3] - bindRot[bone * 3]),
                        Math.max(Math.abs(rot[bone * 3 + 1] - bindRot[bone * 3 + 1]),
                                Math.abs(rot[bone * 3 + 2] - bindRot[bone * 3 + 2])));
                if (delta > frameMax) {
                    frameMax = delta;
                    if (delta > maxDelta) {
                        maxDelta = delta;
                        bestBone = name;
                    }
                }
            }
            if (frameMax > 0.1) {
                movedFrames++;
            }
        }
        return new WalkMotion(ran, movedFrames, maxDelta, bestBone, selected, ranges);
    }

    private static void reportGeometry(String label, BuiltModel model, BonePose pose) {
        var scene = new com.micaftic.morpher.client.render.ModelScenePose(model);
        scene.writeBonePose(pose);
        if ("card".equals(label)) scene.hideCardProps();
        if ("staticCard".equals(label)) scene.hideStaticCardProps();
        var evaluated = com.micaftic.morpher.core.gpu.SpmCoreBoneMatrixWriter.evaluateForCpuRender(
                model, scene.getMatrixData(), scene.getAbsPivotData());
        if (evaluated == null) return;
        int vertices = 0, distant = 0;
        float max = 0;
        var min = new org.joml.Vector3f(Float.POSITIVE_INFINITY);
        var high = new org.joml.Vector3f(Float.NEGATIVE_INFINITY);
        var matrix = new org.joml.Matrix4f();
        var point = new org.joml.Vector3f();
        for (int i = 0; i < evaluated.boneCount; i++) {
            if (!evaluated.visible[i]) continue;
            matrix.set(evaluated.transforms, i * 16);
            for (var quad : model.bakedBones.get(i).getOrBuildFlatQuads()) {
                for (int j = 0; j < 12; j += 3) {
                    var xyz = quad.packedPositions;
                    point.set(xyz[j], xyz[j+1], xyz[j+2]).mulPosition(matrix);
                    min.min(point);
                    high.max(point);
                    float distance = point.length();
                    max = Math.max(max, distance);
                    if (distance > 5) distant++;
                    vertices++;
                }
            }
        }
        System.out.println(PREFIX + "geometry " + label + " vertices=" + vertices
                + " beyond5=" + distant + " maxDistance=" + max + " bounds=" + min + high);
    }

    private static void print(Report r, String tag) {
        System.out.println(PREFIX + "--- [" + tag + "] " + r.path);
        System.out.println(PREFIX + "model=" + r.name + " bones=" + r.bones + " cubes=" + r.cubes
                + " clips=" + r.clips + " controllers=" + r.controllers
                + " states=" + r.states + " format=" + r.format);
        System.out.println(PREFIX + "library ms=" + r.libraryMs
                + " controllers decoded=" + r.controllersDecoded + "/" + r.controllers + " failed="
                + (r.failedControllers.isEmpty() ? "[]" : r.failedControllers.toString()));
        System.out.println(PREFIX + "clips decoded=" + r.decodedClips + "/" + r.requestedClips
                + " missing=" + r.missingClips.size()
                + (r.missingClips.isEmpty() ? "" : " first="
                + r.missingClips.subList(0, Math.min(8, r.missingClips.size()))));
        System.out.println(PREFIX + "frame p50=" + fmt(r.p50) + "ms p95=" + fmt(r.p95)
                + "ms max=" + fmt(r.max) + "ms okFrames=" + r.okFrames + " failedFrames=" + r.failedFrames
                + " attempts total=" + r.attemptsTotal + " max=" + r.attemptsMax);
        System.out.println(PREFIX + "budget perFrame p50=" + r.budgetP50 + " max=" + r.budgetMax + " steps");
        System.out.println(PREFIX + "timeline compile ms=" + r.timelineCompileMs
                + " statements=" + r.timelineStatements
                + " slowestClip=" + r.timelineMaxClip + "(" + r.timelineMaxClipMs + "ms)"
                + " mapperMs=" + r.mapperMs + " bakeMs=" + r.bakeMs + " assemblyMs=" + r.assemblyMs
                + " decryptParseMs=" + r.decryptParseMs);
        System.out.println(PREFIX + "poseChangedFrames=" + r.poseChangedFrames + "/" + r.frames
                + " contributingControllersAvg=" + fmt(r.contributingAvg)
                + " effects=" + r.effectsTotal
                + " lastStep=" + r.lastStep
                + " selectedClips=" + limit(r.selectedClips, 6));
        System.out.println(PREFIX + "baseline(no controllers) ms=" + fmt(r.baselineMs)
                + " 10fpsCatchUp perRenderFrame p50=" + fmt(r.catchUpMsP50) + "ms max="
                + fmt(r.catchUpMsMax) + "ms stepsAdvanced=" + r.catchUpStepsTotal
                + "/" + r.catchUpFrames + " frames");
        if (!r.bindingRequests.isEmpty()) {
            System.out.println(PREFIX + "molang binding requests=" + r.bindingRequests.size()
                    + " " + limit(r.bindingRequests, 12));
        }
        for (int i = 0; i < r.exceptions.size(); i++) {
            ThrowableRecord e = r.exceptions.get(i);
            System.out.println(PREFIX + "exception " + e.className + ": " + e.message
                    + " @ frame " + e.frame + " (x" + e.count + ")");
            int shown = 0;
            for (String line : e.stack) {
                if (shown++ >= 5) {
                    break;
                }
                System.out.println(PREFIX + "    at " + line);
            }
        }
    }

    private static String limit(Set<String> values, int max) {
        if (values.isEmpty()) {
            return "[]";
        }
        List<String> list = new ArrayList<>(values);
        if (list.size() <= max) {
            return list.toString();
        }
        return list.subList(0, max) + " +" + (list.size() - max) + " more";
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static double percentile(long[] values, int percent) {
        if (values.length == 0) {
            return 0.0;
        }
        long[] copy = values.clone();
        Arrays.sort(copy);
        int index = (int) Math.min(copy.length - 1, Math.max(0, Math.round((percent / 100.0) * copy.length) - 1));
        return copy[index] / 1_000_000.0;
    }

    private static int readStaticInt(Class<?> owner, String fieldName) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.getInt(null);
    }

    /** 这条关键帧的数值是 Molang 表达式（而不是字面数字）吗 —— 「表达式驱动」是静止的常见原因。 */
    private static boolean isExpressionKf(RawYsmModel.RawKeyframe kf) {
        return vectorHasExpression(kf.postData) || (kf.hasPreData && vectorHasExpression(kf.preData));
    }

    private static boolean vectorHasExpression(Object[] data) {
        if (data == null) {
            return false;
        }
        for (Object value : data) {
            if (value instanceof String text && !text.isBlank()) {
                return true;
            }
        }
        return false;
    }

    /** 从 {@code name=12.3 deg@bone} 里取出角度，用于按动作幅度排序。 */
    private static double parseDeg(String line) {
        int at = line.indexOf('=');
        int end = line.indexOf(" deg", at);
        if (at < 0 || end < 0) {
            return 0.0;
        }
        try {
            return Double.parseDouble(line.substring(at + 1, end));
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    private static int keyCount(String line) {        int at = line.indexOf("keys=");
        if (at < 0) {
            return 0;
        }
        int end = line.indexOf(' ', at);
        String digits = end < 0 ? line.substring(at + 5) : line.substring(at + 5, end);
        try {
            return Integer.parseInt(digits.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 姿态诊断：这个姿态相对 bind pose 到底动了多少、动了哪几根骨、有多少骨骼被隐藏/缩放成 0。
     *
     * <p>「数值上每帧都在变」和「画面上在动」是两件事：只动 1–2 根骨、或者可见骨骼全被 scale=0
     * 收起来，看起来都等同于「没有任何动作」。这一行就是用来分开这两种情况的。</p>
     */
    private static String poseDiag(BonePose pose, BonePose bind, Skeleton skeleton) {
        float[] rot = pose.rotations();
        float[] bindRot = bind.rotations();
        float[] trans = pose.translations();
        float[] bindTrans = bind.translations();
        float[] scale = pose.scales();
        int bones = Math.min(rot.length, bindRot.length) / 3;
        int moved1 = 0;
        int moved5 = 0;
        float maxPosition = 0, maxScale = 0;
        int collapsed = 0;
        int transMoved = 0;
        int scaled = 0;
        int hidden = 0;
        boolean[] hiddenArr = pose.ownHidden();
        for (int i = 0; i < bones; i++) {
            float d = Math.max(Math.abs(rot[i * 3] - bindRot[i * 3]),
                    Math.max(Math.abs(rot[i * 3 + 1] - bindRot[i * 3 + 1]),
                            Math.abs(rot[i * 3 + 2] - bindRot[i * 3 + 2])));
            if (d > 0.1f) {
                moved1++;
            }
            if (d > 0.5f) {
                moved5++;
            }
            float t = Math.max(Math.abs(trans[i * 3] - bindTrans[i * 3]),
                    Math.max(Math.abs(trans[i * 3 + 1] - bindTrans[i * 3 + 1]),
                            Math.abs(trans[i * 3 + 2] - bindTrans[i * 3 + 2])));
            maxPosition = Math.max(maxPosition, t);
            for (int axis = 0; axis < 3; axis++) {
                maxScale = Math.max(maxScale, Math.abs(scale[i * 3 + axis]));
            }
            if (scale[i * 3] == 0 || scale[i * 3 + 1] == 0 || scale[i * 3 + 2] == 0) collapsed++;
            if (t > 0.01f) {
                transMoved++;
            }
            if (Math.abs(scale[i * 3] - 1.0f) > 1e-3f
                    || Math.abs(scale[i * 3 + 1] - 1.0f) > 1e-3f
                    || Math.abs(scale[i * 3 + 2] - 1.0f) > 1e-3f) {
                scaled++;
            }
        }
        for (int i = 0; i < Math.min(hiddenArr.length, bones); i++) {
            if (hiddenArr[i]) {
                hidden++;
            }
        }
        // top 4 bones by rotation delta
        Integer[] order = new Integer[bones];
        float[] deltas = new float[bones];
        for (int i = 0; i < bones; i++) {
            deltas[i] = Math.max(Math.abs(rot[i * 3] - bindRot[i * 3]),
                    Math.max(Math.abs(rot[i * 3 + 1] - bindRot[i * 3 + 1]),
                            Math.abs(rot[i * 3 + 2] - bindRot[i * 3 + 2])));
            order[i] = i;
        }
        Arrays.sort(order, (x, y) -> Float.compare(deltas[y], deltas[x]));
        StringBuilder top = new StringBuilder();
        List<String> names = skeleton.names();
        for (int i = 0; i < Math.min(4, bones); i++) {
            int idx = order[i];
            if (top.length() > 0) {
                top.append(", ");
            }
            top.append(names.get(idx)).append('=').append(fmt(deltas[idx])).append("rad");
        }
        return "bones=" + bones + " rotMoved>0.1rad=" + moved1
                + " >0.5rad=" + moved5
                + " maxPosition=" + maxPosition + " maxScale=" + maxScale + " collapsed=" + collapsed
                + " transMoved=" + transMoved + " scaled=" + scaled + " hidden=" + hidden
                + " top=[" + top + "]";
    }

    /**
     * 生产 {@code HostAnimationProcessor.prefetchKnownCalls()} 的同款预扫描：用
     * {@link AnimationProgramAnalyzer#literalCalls} 把「参数全是字面量、因此每帧 Call 恒等」的调用点
     * 提前写进绑定表，剩下的动态参数调用点仍由重试循环发现。
     *
     * <p>台架自己的重试循环直接构造 {@code MolangBindings}，不经过宿主 {@code resolveCall}，所以
     * 这是唯一能让「第 1 帧全帧重算次数」反映生产预扫描效果的接缝。控制器脚本按控制器名做 scope，
     * 与内核给 {@code MolangBindings.Call.controllerScope} 赋值的方式一致。</p>
     */
    private static int seedProductionPrefetch(
            Map<MolangBindings.Call, MolangValue> calls,
            Map<String, ClipSpec> mergedClips,
            Map<String, ControllerSpec> controllerSpecs) {
        int before = calls.size();
        // Measured: a clip expression is evaluated inside the slot that plays it and arrives with
        // controllerScope = that slot name, so each clip is scanned once per playing slot.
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
                seedScripts(calls, entry.getValue().programExpressions(), "");
                continue;
            }
            for (String scope : scopes) {
                seedScripts(calls, entry.getValue().programExpressions(), scope);
            }
        }
        for (Map.Entry<String, ControllerSpec> entry : controllerSpecs.entrySet()) {
            String scope = entry.getKey();
            for (HostAnimationAssets.ControllerStateSpec state : entry.getValue().states().values()) {
                seedScripts(calls, state.onEntry(), scope);
                seedScripts(calls, state.onExit(), scope);
                for (HostAnimationAssets.BlendEntry blend : state.animations()) {
                    seedScript(calls, blend.weight(), scope);
                }
                for (HostAnimationAssets.TransitionEntry transition : state.transitions()) {
                    seedScript(calls, transition.condition(), scope);
                }
            }
        }
        return calls.size() - before;
    }

    private static void seedScripts(
            Map<MolangBindings.Call, MolangValue> calls,
            List<HostMolangScript> scripts,
            String scope) {
        for (HostMolangScript script : scripts) {
            seedScript(calls, script, scope);
        }
    }

    private static void seedScript(
            Map<MolangBindings.Call, MolangValue> calls,
            HostMolangScript script,
            String scope) {
        for (MolangBindings.Call call : AnimationProgramAnalyzer.literalCalls(script, scope)) {
            calls.putIfAbsent(call, MolangValue.number(0.0));
        }
    }

    /**
     * main 文件优先、其余文件按插入顺序补充 —— 与 {@code PlayerModelBundle.mergeYsmMainAnimationFiles}
     * 落实的 YSM {@code ExpressionSet.MAIN} 语义一致（一个片段名只能解析成一个片段）。
     */    private static Map<String, ClipSpec> mergeClips(Map<String, AnimationClipSet> perFile) {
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

    /** 静止站立玩家的一批 query 值（生产 {@code HostMolangBindings.buildInputs} 的同名键）。 */
    private static void queuedIdleQueries(Map<String, Double> q) {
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

