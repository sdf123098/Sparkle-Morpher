package com.micaftic.morpher.client.core;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.audio.AudioPlayerManager;
import com.micaftic.morpher.client.animation.molang.AnimationProgramAnalyzer;
import com.micaftic.morpher.client.animation.molang.AnimationProgramPlan;
import com.micaftic.morpher.client.animation.molang.AnimationProgramRuntime;
import com.micaftic.morpher.client.animation.molang.KipfelRuntime;
import com.micaftic.morpher.client.animation.molang.PhysicsManager;
import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.client.diagnostics.HairPhysicsProbe;
import com.micaftic.morpher.client.render.ModelScenePose;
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
import dev.spm.core.scene.MolangContext;
import dev.spm.core.scene.MolangException;
import dev.spm.core.scene.MolangHooks;
import dev.spm.core.scene.MolangProgram;
import dev.spm.core.scene.MolangVariableScope;
import dev.spm.core.scene.MolangValue;
import dev.spm.core.scene.PoseAnimationLibrary;
import dev.spm.core.scene.PoseControllerDefinition;
import dev.spm.core.scene.PoseFrame;
import dev.spm.core.scene.PreanalysisBundle;
import dev.spm.core.scene.SceneInputs;
import dev.spm.core.scene.ScriptBudget;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * Per-entity SPM animation orchestrator, replacing legacy {@code AnimationProcessor}.
 * Executes both coded and JSON controller slots natively in registration order inside
 * {@code spm-core 1.3.1}'s {@link CodedAnimationCollection}, drives adaptive
 * {@link AnimationProgramRuntime} programs when bound to active clips, applies bone styles
 * and procedural overrides, and writes the result into {@link ModelScenePose}.
 */
public class HostAnimationProcessor<TEntity extends Entity> {

    private static final int FRAME_BUDGET_STEPS = 4_000_000;
    private static final int FRAME_BUDGET_DEPTH = 128;
    /**
     * How many times one render frame may be re-evaluated while host calls are being discovered.
     *
     * <p>Was 128. A frame costs its full evaluation per attempt, so an unresolvable pack turned a
     * single 莉奈娅 frame into 93 full evaluations (measured: {@code attempts total=475 max=93}, and
     * a 291 ms frame max) with no possibility of converging — the call resolves to
     * {@code MolangValue.missing()} and every retry sees it as "already known". Calls are now
     * pre-scanned at assembly ({@link #prefetchKnownCalls()}), so a real miss is a defect and 8
     * attempts is generous; anything beyond that is reported once and the frame is dropped.</p>
     */
    private static final int MAX_FRAME_CALL_ATTEMPTS = 8;
    private static final Set<String> REPORTED_UNRESOLVED_CALLS = ConcurrentHashMap.newKeySet();
    private static final int REPORTED_UNRESOLVED_CALLS_LIMIT = 2048;
    /**
     * 跨帧 call 表的硬上限 —— 是正确性边界，不是性能预算。
     *
     * <p>{@code MolangBindings} 只接受 {@code values + calls + dynamicCalls <= 4096}，而
     * {@code values}（{@code ysm.*} 及其 {@code query.mod.ysm.*} 镜像、{@code query.*}、
     * 兼容模组变量）通常已占去数百条。旧值 4096 让 calls 一栏自己就能顶穿整张表：
     * 26.2 实机进世界即在 Render Frame 抛 {@code At most 4096 Host bindings}，
     * 连卡片预览面板一起丢帧崩端。</p>
     *
     * <p>预取与运行时发现共用同一张表，所以两者共用同一个上限。</p>
     */
    private static final int KNOWN_CALL_LIMIT = 3000;
    /** Upper bound on assembly-time prefetched call sites (same table, same guard). */
    private static final int PREFETCHED_CALL_LIMIT = KNOWN_CALL_LIMIT;
    /** 表满只提示一次，避免每帧刷屏。 */
    private static final java.util.concurrent.atomic.AtomicBoolean KNOWN_CALL_LIMIT_REPORTED =
            new java.util.concurrent.atomic.AtomicBoolean();
    /** A clip that is played from many slots only needs a handful of scope variants prefetched. */
    private static final int PREFETCHED_SCOPES_PER_CLIP = 8;
    private static final Set<String> REPORTED_FAILURES = ConcurrentHashMap.newKeySet();
    private static final AudioPlayerManager GLOBAL_AUDIO = new AudioPlayerManager();
    /**
     * Bounded model-level preanalysis cache backed by {@code spm-core 1.3.24}
     * {@link PreanalysisBundle}: shares AST host-call discovery, variable layout templates, and
     * parallel-safety reports across all entities/preview cards using the same model assembly.
     */
    private static final PreanalysisBundle.Cache PREANALYSIS_CACHE = new PreanalysisBundle.Cache(128);

    public static int preanalysisCacheSize() {
        return PREANALYSIS_CACHE.size();
    }

    public static boolean supportsNativeHybridControllers() {
        return true;
    }

    private final HostAnimatable<TEntity> animatable;
    /** Per-frame 60Hz step ceiling state; only consulted while {@code ANIMATION_STEP_BUDGET} is on. */
    private final HostAnimationStepBudget stepBudget = new HostAnimationStepBudget();
    /** Frame-level retry / quarantine contract; pure state so its failure paths are unit-tested. */
    private final HostAnimationRecoveryPolicy recoveryPolicy = new HostAnimationRecoveryPolicy();
    /**
     * Derives the per-frame step ceiling from the cost the previous frames measured when
     * {@code ANIMATION_STEP_BUDGET} is off. Why: 火花v1.0 costs 5.7 ms per 60 Hz step, so the full
     * 12-step catch-up a 12 FPS client asks for is 60–95 ms — and above {@code FRAME_BUDGET_STEPS} the
     * core throws {@code STEPS}, discards the pose and leaves the clock behind, which repeats forever
     * ({@code [SM-PHASE] coreMs=70…203 stepsUsed=0} in the 2026-12-09 log). Capping the steps is the
     * only lever: the pack's per-step cost is not anomalous.
     */
    private final AnimationFrameCostPolicy frameCost = new AnimationFrameCostPolicy();
    /** Core nanoseconds and executed 60Hz steps of the previous frame, for {@link #frameCost}. */
    private long lastFrameCoreNanos;
    private int lastFrameExecutedSteps;
    /** Start of the current animation tick, for the [SM-PHASE] split. */
    private long phaseTickStartNanos;
    private long lastFrameBudgetUsed;
    private int lastFrameAttempts;
    private final AudioPlayerManager audioPlayerManager = new AudioPlayerManager();
    private final CoreBoneEffects boneEffects = new CoreBoneEffects();
    private final ConcurrentLinkedQueue<PendingExpression> pendingExpressions = new ConcurrentLinkedQueue<>();

    private final Map<String, HostMolangScript> extraFunctions = new LinkedHashMap<>();
    private final Map<String, List<HostMolangScript>> eventScripts = new LinkedHashMap<>();
    private final Map<String, MolangValue> adhocVariables = new LinkedHashMap<>();
    /**
     * 实体级 {@code v.*} 存储：同一个 animatable 的所有 controller 共用（对应 YSM 的
     * {@code AnimationProcessor.MolangMemory}）。控制器之间通过 {@code v.*} 传递状态的模型
     * （临战爱丽丝的 {@code v.tacshield} / {@code v.swordidle} / {@code v.swingrun} /
     * {@code v.slashblade}）依赖它，否则跨控制器读取恒为 0。
     */
    private MolangVariableScope sharedVariables = new MolangVariableScope();
    private @Nullable PreanalysisBundle preanalysisBundle;
    private final Set<MolangBindings.Call> knownCallRequests = new LinkedHashSet<>();
    /**
     * Physics domain for the namespace-qualified parent/child filters
     * ({@code query.mod.ysm.first_order} / {@code query.mod.ysm.second_order}); advanced once per frame
     * with the animation clock, cleared on (re)assembly. The short {@code ysm.first_order} spelling is
     * integrated by spm-core itself, so this only ever backs the aliased spelling — see
     * {@link HostMolangBindings.FrameCallCache#bindPhysics}.
     */
    private final PhysicsManager hostPhysics = new PhysicsManager();
    private final Set<String> registeredHookVarNames = new LinkedHashSet<>();
    private final Map<String, Double> pendingScalarVars = new LinkedHashMap<>();
    private boolean pendingRoamingSync;
    private boolean pendingScalarSync;
    private final Map<AnimationProgramPlan, AnimationProgramRuntime> programs = new IdentityHashMap<>();
    private final Map<String, AnimationProgramPlan> activeSlotPrograms = new HashMap<>();

    private @Nullable PoseAnimationLibrary library;
    private @Nullable Skeleton skeleton;
    private @Nullable BonePose bindPose;
    private final Map<String, Integer> boneIndexByName = new HashMap<>();
    private final Map<String, ClipDrivenCache> clipDrivenCache = new HashMap<>();
    private final Map<String, ClipDrivenCache> stateDrivenCache = new HashMap<>();
    private final Map<String, ControllerSpec> activeControllerSpecs = new LinkedHashMap<>();
    /**
     * 状态权重全 0 诊断用：每个 controller slot 上一次诊断过的状态名。
     *
     * <p>只在「进入了一个新状态」时求值该状态的 blend 权重，所以代价是每次状态切换一次
     * Molang 求值，而不是每帧每状态一次；切回同一个状态会重新诊断（切换状态即重置）。</p>
     */
    private final Map<String, String> diagnosedControllerStates = new HashMap<>();
    /** 已经报过「权重全 0」的 controller+state，模型重建时清空。 */
    private final Set<String> reportedZeroWeightStates = new LinkedHashSet<>();
    /** 每个 controller slot 上次报警所在的 60Hz 步，防止状态抖动时刷屏。 */
    private final Map<String, Long> lastZeroWeightWarnStep = new HashMap<>();
    private static final long ZERO_WEIGHT_WARN_COOLDOWN_STEPS = 40L;
    private static final int ZERO_WEIGHT_WARN_MAX_ENTRIES = 4;
    private @Nullable CodedAnimationCollection codedCollection;
    private @Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime coreClipRuntime;
    private @Nullable KipfelRuntime kipfelRuntime;
    /**
     * YSM 原生丝带 / 发丝物理的宿主接管（{@code v.ribbonphy_*} / {@code v.L*}/{@code v.LH*}/{@code v.LL*}）。
     * 模型没有这类通道时为 {@code null}，每帧只多一次判空。
     */
    private @Nullable com.micaftic.morpher.client.animation.ribbon.RibbonPhysicsRuntime ribbonPhysicsRuntime;

    private record ClipDrivenCache(int[] rotIndices, int[] posIndices, int[] scaleIndices, Set<String> rotationBones) {
    }

    private @Nullable RoamingStruct roamingStruct;
    private int lastRoamingRevision = -1;
    private @Nullable com.micaftic.morpher.client.animation.molang.MolangWatchRegistry watchRegistry;
    private long frameCounter;
    private long lastEvaluatedCodedStep = -1L;
    private boolean mirrorClockStarted;
    private long mirrorClockLastNanos;
    private long mirrorClockPhase;
    private long droppedClockOffsetNanos;
    /**
     * Wall-clock anchor of the previous GUI-preview evaluation, or {@code <= 0} before the first one.
     * Separate from the animation mirror on purpose: the mirror follows the core's bookkeeping, while
     * the preview catch-up must follow real elapsed time exactly once.
     */
    private final dev.spm.core.scene.PreviewClockController previewClock = new dev.spm.core.scene.PreviewClockController();
    private long previewWallOriginNanos = -1L;
    private long lastExecutedAttemptNanos;
    private long lastPreviewWallNanos = -1L;
    private boolean recoveringCard;
    private boolean largeAuthoredCard;
    private boolean hasAfterFrameHooks;
    private boolean hasPlayerInitScripts;
    private boolean hasSoundOverrideScripts;
    /** {@link #prefetchKnownCalls()} already walked this assembly. */
    private boolean callsPrefetched;
    private final Set<String> cachedDrivenRotationBones = new it.unimi.dsi.fastutil.objects.ObjectOpenHashSet<>();
    private double lastSeekSeconds = -1.0;
    private float lastAudioTickTime;
    private boolean initialized;
    private long programGeneration;
    private @Nullable Object programWorld;
    private boolean programExternalWrites;
    // BonePose accessors return defensive copies. Keep only two immutable endpoints
    // and one output buffer, confined to this processor's synchronized evaluation.
    private record PoseVectors(BonePose source, float[] rotation, float[] position, float[] scale) {
        PoseVectors(BonePose pose) {
            this(pose, pose.rotations(), pose.translations(), pose.scales());
        }
    }
    private PoseVectors fromVectors, targetVectors;
    private float[] blendRotation, blendPosition, blendScale;
    private @Nullable BonePose lastPose;
    /**
     * Pose produced by the 60Hz step immediately before {@link #lastPose}. Both zero-step frames
     * and newly stepped frames interpolate between {@code previousPose} and {@link #lastPose} using
     * the exact fractional phase of the 60Hz mirror clock so render frames above 60 FPS move
     * continuously without 60Hz staircases or step-boundary sawtooth snaps. Disable with
     * {@code -Dsparkle_morpher.poseInterpolation=false}.
     */
    private @Nullable BonePose previousPose;
    private static final boolean SUB_STEP_POSE_INTERPOLATION =
            !"false".equalsIgnoreCase(System.getProperty("sparkle_morpher.poseInterpolation", "true"));
    /**
     * Opts {@link CodedAnimationCollection} into render-cadence evaluation for statically pure
     * physics clips so spring/ribbon chains advance smoothly on every render frame instead of
     * stepping at 60Hz. Disable with {@code -Dsparkle_morpher.renderRatePhysics=false}.
     */
    private static final boolean RENDER_RATE_PHYSICS =
            !"false".equalsIgnoreCase(System.getProperty("sparkle_morpher.renderRatePhysics", "true"));
    private final Map<String, HostPlayState.State> slotStates = new LinkedHashMap<>();
    private final Map<String, CoreSlotCueCursor> coreSlotCueCursors = new HashMap<>();
    private final Map<String, CoreSlotCueCursor> extraSameTickSoundCursors = new HashMap<>();
    private final Map<String, HostMolangScript> compiledTimelineCueCache = new HashMap<>();
    private long lastCoreSampleNanos = -1L;

    private record CoreSlotCueCursor(String clipName, double lastTimeSeconds) {
    }

    private record PendingExpression(
            HostMolangScript script,
            boolean isClientPlayer,
            boolean executeBeforeAnimation,
            @Nullable Consumer<String> callback) {
    }

    public HostAnimationProcessor(HostAnimatable<TEntity> animatable) {
        this.animatable = animatable;
    }

    public synchronized void initModel(
            @Nullable ModelScenePose scenePose,
            @Nullable PoseAnimationLibrary library,
            Map<String, HostMolangScript> extraFunctions,
            Map<String, List<HostMolangScript>> eventScripts) {
        initModel(scenePose, library, null, extraFunctions, eventScripts);
    }

    public synchronized void initModel(
            @Nullable ModelScenePose scenePose,
            @Nullable PoseAnimationLibrary library,
            @Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime coreClipRuntime,
            Map<String, HostMolangScript> extraFunctions,
            Map<String, List<HostMolangScript>> eventScripts) {
        initModel(scenePose, library, coreClipRuntime, extraFunctions, eventScripts, null);
    }

    record RibbonRefresh(PoseAnimationLibrary library,
            com.micaftic.morpher.client.animation.ribbon.RibbonPhysicsRuntime runtime) {}

    synchronized @Nullable RibbonRefresh ribbonForRefresh() {
        return this.ribbonPhysicsRuntime == null ? null : new RibbonRefresh(this.library, this.ribbonPhysicsRuntime);
    }

    synchronized void initModel(@Nullable ModelScenePose scenePose, @Nullable PoseAnimationLibrary library,
            @Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime coreClipRuntime,
            Map<String, HostMolangScript> extraFunctions, Map<String, List<HostMolangScript>> eventScripts,
            @Nullable RibbonRefresh previous) {
        reset();
        this.coreClipRuntime = coreClipRuntime;
        this.extraFunctions.putAll(extraFunctions);
        this.eventScripts.putAll(eventScripts);
        if (scenePose == null) {
            return;
        }
        this.skeleton = HostAnimationAssets.buildSkeleton(scenePose.getGeoModel());
        this.bindPose = HostAnimationAssets.buildBindPose(scenePose.getGeoModel());
        this.boneIndexByName.clear();
        this.clipDrivenCache.clear();
        this.stateDrivenCache.clear();
        this.activeControllerSpecs.clear();
        for (int i = 0; i < this.skeleton.boneCount(); i++) {
            this.boneIndexByName.put(this.skeleton.names().get(i), i);
        }
        this.library = library != null
                ? library
                : HostAnimationAssets.compileLibrary("ysm:empty", List.of(), this.skeleton, this.bindPose);
        // Both card and detail previews use a dummy player. Only a world owner integrates motion.
        this.ribbonPhysicsRuntime = this.animatable instanceof com.micaftic.morpher.client.entity.IPreviewAnimatable
                ? null
                : previous != null && previous.library() == this.library ? previous.runtime().rebindPose()
                : com.micaftic.morpher.client.animation.ribbon.RibbonPhysicsRuntime
                        .install(this.animatable, this.library, this.skeleton,
                                previous == null ? null : previous.runtime());

        // YSM keeps one MolangMemory per animatable (AnimationProcessor.java:44,
        // tickAnimation:58-83 用它造唯一 MolangContext 串行喂所有 controller)，所以 `v.*` 是实体级：
        // 一个控制器 on_exit 写、另一个控制器的 transition 读。此前每个控制器各持私有存储，这类
        // 跨控制器读取恒为 0，状态机就“切了不生效”。模型（重）装配时按 YSM clearModel() 语义清空，
        // 但**不能**放在 rebuildRuntimeControllers() 里 —— 那个方法在发现未知 hook 变量时也会跑，
        // 清空会把控制器之间正在交换的实体变量全抹掉。
        this.sharedVariables.clear();
        collectButtonHookVariableNames();
        if (this.roamingStruct != null) {
            this.adhocVariables.put("roaming", this.roamingStruct.toMolangStruct());
            this.lastRoamingRevision = this.roamingStruct.revision();
            this.pendingRoamingSync = true;
        }
        rebuildRuntimeControllers(true);
        prefetchKnownCalls();
        this.initialized = true;
    }

    public @Nullable PreanalysisBundle preanalysisBundle() {
        return this.preanalysisBundle;
    }

    private boolean isCardPreview() {
        return this.animatable instanceof com.micaftic.morpher.client.entity.PlayerPreviewEntity preview
                && preview.isCardPreview();
    }

    /**
     * Assembly-time host-call prefetch: walks the same ASTs the runtime evaluates and fills
     * {@link #knownCallRequests} with every call site whose arguments are literals.
     *
     * <p>Why it matters: {@code CodedAnimationCollection} throws on the first unresolvable call and
     * the host answers by re-evaluating the <b>entire frame</b>. On 莉奈娅's first frame that happened
     * 93 times ({@code attempts max=93}, 291 ms). A literal call site yields the identical
     * {@code MolangBindings.Call} on every frame, so pre-binding it removes those re-evaluations
     * instead of merely capping them. Dynamic-argument sites cannot be predicted and still cost one
     * re-evaluation the first time they are seen — the retry limit and its WARN cover that case.</p>
     *
     * <p>Scope: the core stamps {@code MolangBindings.Call.controllerScope} with the <b>slot</b> name
     * that is evaluating, and that applies to clip expressions too — measured on 莉奈娅, where a
     * {@code parallel0} clip expression arrives as scope {@code player.parallel_0}. Clip call sites are
     * therefore emitted once per slot that plays the clip (bounded by
     * {@link #PREFETCHED_SCOPES_PER_CLIP}), and controller scripts once for their own slot. A
     * scope-mismatched entry is inert, never wrong.</p>
     */
    private void prefetchKnownCalls() {
        if (this.callsPrefetched) {
            return;
        }
        this.callsPrefetched = true;
        try {
            if (this.preanalysisBundle != null) {
                addPrefetchedCalls(this.preanalysisBundle.literalHostCalls());
                addPrefetchedCalls(this.preanalysisBundle.inventory().literalHostCallsForScope(""));
                for (String scope : this.activeControllerSpecs.keySet()) {
                    addPrefetchedCalls(this.preanalysisBundle.inventory().literalHostCallsForScope(scope));
                }
            }
            // A clip's expression is evaluated inside whichever controller plays it, and the core
            // stamps MolangBindings.Call.controllerScope with that controller's slot name — measured
            // on 莉奈娅: a parallel0 clip expression arrives as scope "player.parallel_0", not "".
            // So the clip's prefetch entries must be emitted per playing slot.
            Map<String, Set<String>> clipScopes = new LinkedHashMap<>();
            for (Map.Entry<String, ControllerSpec> entry : this.activeControllerSpecs.entrySet()) {
                for (HostAnimationAssets.ControllerStateSpec state : entry.getValue().states().values()) {
                    for (HostAnimationAssets.BlendEntry blend : state.animations()) {
                        if (blend.animationName() != null && !blend.animationName().isBlank()) {
                            clipScopes.computeIfAbsent(blend.animationName(), ignored -> new LinkedHashSet<>())
                                    .add(entry.getKey());
                        }
                    }
                }
            }
            if (this.library != null) {
                for (String clipName : this.library.names()) {
                    ClipSpec clip = this.animatable.getAnimation(clipName);
                    if (clip == null || clip.programExpressions().isEmpty()) {
                        continue;
                    }
                    Set<String> scopes = clipScopes.get(clipName);
                    if (scopes == null || scopes.isEmpty()) {
                        prefetchScripts(clip.programExpressions(), "");
                        continue;
                    }
                    int emitted = 0;
                    for (String scope : scopes) {
                        prefetchScripts(clip.programExpressions(), scope);
                        if (++emitted >= PREFETCHED_SCOPES_PER_CLIP) {
                            break;
                        }
                    }
                }
            }
            for (Map.Entry<String, ControllerSpec> entry : this.activeControllerSpecs.entrySet()) {
                String scope = entry.getKey();
                for (HostAnimationAssets.ControllerStateSpec state : entry.getValue().states().values()) {
                    prefetchScripts(state.onEntry(), scope);
                    prefetchScripts(state.onExit(), scope);
                    for (HostAnimationAssets.BlendEntry blend : state.animations()) {
                        prefetchScript(blend.weight(), scope);
                    }
                    for (HostAnimationAssets.TransitionEntry transition : state.transitions()) {
                        prefetchScript(transition.condition(), scope);
                    }
                }
            }
            prefetchScripts(this.extraFunctions.values(), "");
            for (List<HostMolangScript> scripts : this.eventScripts.values()) {
                prefetchScripts(scripts, "");
            }
        } catch (RuntimeException ignored) {
            // Prefetch is an optimization: a model that cannot be walked still animates, just with
            // the old discover-by-retry behaviour.
        }
    }

    private void prefetchScripts(@Nullable java.util.Collection<HostMolangScript> scripts, String scope) {
        if (scripts == null || scripts.isEmpty()) {
            return;
        }
        for (HostMolangScript script : scripts) {
            prefetchScript(script, scope);
        }
    }

    private void prefetchScript(@Nullable HostMolangScript script, String scope) {
        if (script == null || this.knownCallRequests.size() >= PREFETCHED_CALL_LIMIT) {
            return;
        }
        // 逐条登记而不是 addAll：一次 literalCalls 可能有几十条，addAll 会整批越过上限。
        addPrefetchedCalls(AnimationProgramAnalyzer.literalCalls(script, scope));
    }

    private void addPrefetchedCalls(java.util.Collection<MolangBindings.Call> calls) {
        if (calls == null || calls.isEmpty()) {
            return;
        }
        for (MolangBindings.Call call : calls) {
            if (HostMolangBindings.isDynamicHostCall(call.name())) {
                // Same reason as registerKnownCall: these names answer through a provider, and a
                // prefetched entry would only occupy the table until the key drifts.
                continue;
            }
            if (this.knownCallRequests.size() >= PREFETCHED_CALL_LIMIT) {
                return;
            }
            this.knownCallRequests.add(call);
        }
    }

    /**
     * 把一个运行时发现的 call site 登记进跨帧表，并保证该表不会越过
     * {@link #KNOWN_CALL_LIMIT}。
     *
     * <p>为什么必须有界：{@code MolangBindings.Call} 的相等性包含**已求值的实参**，所以
     * {@code ysm.bone_rot(v.xxx)} 这类实参每帧都变的 call site 每帧都会算出一个新 key；
     * 登记进去既命中不了也清不掉，只能一路把表顶穿 —— 26.2 实机「进世界必崩」就是这条路：
     * {@code MolangBindings} 构造时 {@code values + calls + dynamicCalls > 4096}。</p>
     *
     * <p>表满后不再登记，但调用方照旧把值写进本帧的局部 map，那一帧照常求值；代价只是
     * 这类 call site 下一帧要再解析一次，而不是整帧渲染失败。</p>
     *
     * @return true 表示已进入跨帧表
     */
    private boolean registerKnownCall(MolangBindings.Call request) {
        if (HostMolangBindings.isDynamicHostCall(request.name())) {
            // Answered by the dynamicCall provider on every evaluation: registering it would only burn
            // a cross-frame slot on a key that changes with the arguments/scope/occurrence (measured
            // 2026-12-14: Aly-Deepseek's 26 slots pushed ysm.bone_pivot_abs past 3000 keys and every
            // frame ended in eight whole re-evaluations with the pose dropped).
            return false;
        }
        if (this.knownCallRequests.contains(request)) {
            return true;
        }
        if (this.knownCallRequests.size() >= KNOWN_CALL_LIMIT) {
            if (KNOWN_CALL_LIMIT_REPORTED.compareAndSet(false, true)) {
                YesSteveModel.LOGGER.warn(
                        "[SM-ANIM] known call table reached {} entries; further call sites stay frame-local (first: {})",
                        KNOWN_CALL_LIMIT, request.name());
            }
            return false;
        }
        this.knownCallRequests.add(request);
        return true;
    }

    private void rebuildRuntimeControllers() {
        rebuildRuntimeControllers(false);
    }

    private void rebuildRuntimeControllers(boolean freshModelInit) {
        List<HostControllerSlot<?>> slots = this.animatable.getControllerSlots();
        List<CodedControllerDefinition> codedDefs = new ArrayList<>(slots.size());
        Map<String, MolangProgram> coreFunctions = toCorePrograms(this.extraFunctions);
        boolean cardPreview = isCardPreview();

        this.activeControllerSpecs.clear();
        this.stateDrivenCache.clear();

        MolangHooks hooks = buildHooks(this.eventScripts, this.registeredHookVarNames);
        this.hasAfterFrameHooks = !hooks.afterFrame().isEmpty();
        this.hasPlayerInitScripts = this.eventScripts != null && !toProgramList(this.eventScripts.get("player_init")).isEmpty();
        this.hasSoundOverrideScripts = detectSoundOverrideScripts(this.eventScripts);
        this.mirrorClockStarted = false;
        this.mirrorClockLastNanos = 0L;
        this.mirrorClockPhase = 0L;
        this.droppedClockOffsetNanos = 0L;
        this.previewClock.reset();
        this.previewWallOriginNanos = -1L;
        this.cachedDrivenRotationBones.clear();
        // A rebuilt controller set is a new cost profile (the log shows 20 <-> 18 slots for 火花v1.0):
        // never carry a ceiling measured on the previous shape into the new one.
        this.frameCost.reset();
        this.lastFrameCoreNanos = 0L;
        this.lastFrameExecutedSteps = 0;
        long seed = this.animatable.getEntity().getUUID().getLeastSignificantBits();
        for (HostControllerSlot<?> slot : slots) {
            if (cardPreview && slot.getName().contains("follow_animation")) {
                continue;
            }
            ControllerSpec jsonSpec = this.animatable.getControllerSpec(slot.getName());
            PoseControllerDefinition compiled = jsonSpec != null ? jsonSpec.compile(this.library) : null;
            if (compiled != null) {
                this.activeControllerSpecs.put(slot.getName(), jsonSpec);
                codedDefs.add(CodedControllerDefinition.hostDriven(
                        slot.getName(), slot.defaultTransitionTicks(), slot.isAdditive(), compiled));
            } else {
                codedDefs.add(CodedControllerDefinition.hostDriven(
                        slot.getName(), slot.defaultTransitionTicks(), slot.isAdditive()));
            }
        }
        PreanalysisBundle bundle = null;
        if (this.library != null && this.skeleton != null && this.bindPose != null) {
            String fingerprint = "lib:" + System.identityHashCode(this.library)
                    + ":clips=" + this.library.names().size()
                    + ":slots=" + codedDefs.size()
                    + ":card=" + cardPreview
                    + ":fns=" + coreFunctions.size();
            try {
                bundle = PREANALYSIS_CACHE.getOrCompute(fingerprint, () -> PreanalysisBundle.compile(
                        fingerprint, this.skeleton, this.bindPose, this.library,
                        Map.of(), codedDefs, coreFunctions, hooks));
            } catch (RuntimeException ignored) {
                bundle = null;
            }
        }
        this.preanalysisBundle = bundle;
        if (freshModelInit && bundle != null) {
            this.sharedVariables = bundle.createVariableScope();
        }
        this.codedCollection = (bundle != null
                ? bundle.createCodedCollection(codedDefs, 12, seed, hooks, this.sharedVariables)
                : new CodedAnimationCollection(
                        this.library,
                        this.bindPose,
                        codedDefs,
                        12,
                        seed,
                        coreFunctions,
                        hooks,
                        this.sharedVariables))
                .renderRatePhysics(RENDER_RATE_PHYSICS);
    }

    @SuppressWarnings("unchecked")
    public synchronized void tickAnimation(
            HostActionEvent<HostAnimatable<TEntity>> event,
            boolean active,
            boolean shouldRenderOverlay) {
        if (!this.initialized || this.codedCollection == null || this.bindPose == null || this.skeleton == null) {
            return;
        }
        ModelScenePose scenePose = this.animatable.getCurrentModel();
        if (scenePose == null) {
            return;
        }
        boolean isPreviewAnimatable = this.animatable instanceof com.micaftic.morpher.client.entity.IPreviewAnimatable;
        if (!this.recoveryPolicy.canEvaluate(isPreviewAnimatable)) {
            return;
        }
        // Core can commit a frame while quarantining the controller that assembles
        // the mesh. Retry on the next scheduled refresh, once per model binding.
        if (isCardPreview() && !recoveringCard && this.codedCollection.controllerFailures() > 0) {
            recoveringCard = true;
            rebuildRuntimeControllers();
            this.previousPose = null;
            this.lastPose = null;
        }
        if (!isPreviewAnimatable && this.recoveryPolicy.consumeCollectionRebuild()) {
            // A STEPS failure never committed the core clock. Recreate the transaction state, keep
            // the last valid pose as the static fallback, and anchor the new clock at this frame.
            rebuildRuntimeControllers();
            this.previousPose = null;
            this.lastPose = null;
        }
        boolean cardPreview = isCardPreview();
        largeAuthoredCard = cardPreview && this.skeleton.boneCount() > CardPreviewIsolationPolicy.MAX_LIVE_PREVIEW_BONES
                && this.animatable instanceof com.micaftic.morpher.client.entity.PlayerPreviewEntity player
                && CardPreviewIsolationPolicy.largeAuthoredPreviewAllowed(this.skeleton.boneCount(), player.isLocalCard(),
                        player.getAnimationStateMachine().getQueuedAnimation(), scenePose.hasDualRigCardLayout());
        if (cardPreview && !largeAuthoredCard && !CardPreviewIsolationPolicy.liveCardPreviewAllowed(this.skeleton.boneCount())) {
            // Default card covers are static: no timeline/physics/effects, no PIP animation work.
            BonePose coverPose = this.lastPose != null ? this.lastPose : this.bindPose;
            if (coverPose != null) {
                scenePose.writeBonePose(coverPose);
                scenePose.hideStaticCardProps();
            }
            return;
        }

        Object world = this.animatable.entity.level();
        if (this.programWorld != null && this.programWorld != world) {
            this.programGeneration++;
            this.programs.values().forEach(AnimationProgramRuntime::close);
            this.programs.clear();
            this.activeSlotPrograms.clear();
            this.mirrorClockStarted = false;
            this.mirrorClockPhase = 0L;
            this.droppedClockOffsetNanos = 0L;
            this.lastPose = null;
            this.previousPose = null;
            this.hostPhysics.clear();
            this.animatable.getPositionTracker().reset();
        }
        this.programWorld = world;

        float seekTime = event.currentTick;
        if (seekTime - this.lastAudioTickTime >= 1200.0f || this.lastAudioTickTime > seekTime) {
            this.audioPlayerManager.tick();
            GLOBAL_AUDIO.tick();
            this.lastAudioTickTime = seekTime;
        }

        double seekSeconds = Math.max(0.0, seekTime / 20.0);
        this.lastSeekSeconds = seekSeconds;
        long rawNowNanos = (long) (seekSeconds * 1_000_000_000.0);
        if (rawNowNanos < this.droppedClockOffsetNanos) {
            // Entity tickCount / seekTime reset (respawn or dimension change): discard stale offset.
            this.droppedClockOffsetNanos = 0L;
        }
        long nowNanos = rawNowNanos - this.droppedClockOffsetNanos;
        long pendingDiscardedNanos = 0L;
        long frameId = ++this.frameCounter;
        this.phaseTickStartNanos = System.nanoTime();
        // Per-render-frame 60Hz step ceiling (ANIMATION_STEP_BUDGET, default off). Without a budget the
        // live clock is handed to spm-core verbatim, i.e. the pre-existing full catch-up: at 10 FPS that
        // is ~6 steps (6 full MoLang/controller evaluations) inside one render frame. With a budget the
        // clock is clamped to maxSteps and the rest of the frame's steps are DROPPED — the base moves to
        // target - maxSteps, so no debt survives into the next frame and no step range is ever replayed.
        // GUI previews do NOT re-evaluate once per render frame: the detail pane does, but a model-list
        // card only re-renders its cached texture when CardPreviewRefreshBudget admits it — the animation
        // revision is `now / ANIMATION_INTERVAL` (100 ms, i.e. ~10 Hz). A constant one-step ceiling
        // (1c094804 "lighten card previews") therefore advanced the 60 Hz clock by 1/60 s per *refresh*
        // and dropped the other five steps: HostAnimationStepBudget moves the clock base forward to
        // target - maxSteps, so the remainder is lost, not deferred. Ten refreshes per second then
        // advanced 0.167 s of animation per real second — the 6x slow motion users reported.
        // Fix the time base instead of the refresh rate: ask for the steps the elapsed *wall* time
        // requires and keep the measured-cost policy as the cap, so a cheap preview tracks real time
        // while an expensive one stays inside the frame budget. The anchor is System.nanoTime() rather
        // than the mirrored clock: the mirror is moved by the core and by the cost policy, so an
        // evaluation that happens twice inside one refresh window could be handed the same catch-up
        // twice and play at double speed — which is what a wall-clock anchor cannot do.
        dev.spm.core.scene.PreviewLimitMode limitMode = isPreviewAnimatable
                ? com.micaftic.morpher.core.config.ConfigPolicies.cardPreviewLimitMode()
                : dev.spm.core.scene.PreviewLimitMode.DEFAULT;
        int maxStepsPerFrame;
        long requestedTargetNanos;
        if (isPreviewAnimatable) {
            long wallNow = this.phaseTickStartNanos;
            if (this.previewWallOriginNanos < 0L || wallNow < this.previewWallOriginNanos) {
                this.previewWallOriginNanos = wallNow;
                this.previewClock.reset();
            }
            long relWallNanos = Math.max(0L, wallNow - this.previewWallOriginNanos);
            this.lastPreviewWallNanos = wallNow;
            var advance = this.previewClock.beginEvaluation(relWallNanos, limitMode);
            nowNanos = advance.targetNanos();
            requestedTargetNanos = advance.targetNanos();
            maxStepsPerFrame = advance.maxSteps();
            if (advance.reanchored()) {
                this.stepBudget.reanchor(nowNanos, frameId);
            }
        } else {
            maxStepsPerFrame = HostAnimatable.configuredAnimationStepBudget();
            requestedTargetNanos = nowNanos;
        }
        if ((frameId & 63L) == 0L) {
            // The timeline ceiling is a global cost policy inside spm-core (TimelineBudget): read it a
            // few times a second so a settings change applies without a restart. The bridge resolves
            // the reflective handle once and skips an unchanged value, so this is not a per-frame cost.
            TimelineBudgetBridge.apply(HostAnimatable.configuredTimelineInstructionBudget());
        }
        // A GUI preview already knows exactly how many steps real time needs, so the measured cost may
        // NOT cap it: capping would take steps away from a clock that is otherwise on real time, which
        // is the "starts normal, then slows down" report (the cost estimate only settles after the
        // first frames). If a preview is too expensive, its own refresh budget lowers how often it runs.
        if (!isPreviewAnimatable && this.mirrorClockStarted && maxStepsPerFrame <= 0) {
            // No explicit setting: derive the ceiling from this animatable's measured cost per 60 Hz
            // step. A cheap model measures a small cost and keeps the full catch-up, so this changes
            // nothing for it; an expensive one (火花v1.0: ~5.7 ms/step) stops asking for 12 steps it
            // cannot afford, which is what produced the 70–203 ms frames and the STEPS budget failure.
            long interval = Math.max(0L, nowNanos - this.mirrorClockLastNanos);
            int affordable = this.frameCost.ceilingFor(interval, this.lastFrameCoreNanos,
                    this.lastFrameExecutedSteps, this.lastFrameBudgetUsed, FRAME_BUDGET_STEPS, 0);
            maxStepsPerFrame = maxStepsPerFrame <= 0 ? affordable : Math.min(maxStepsPerFrame, affordable);
        }
        if (!isPreviewAnimatable && this.mirrorClockStarted
                && nowNanos - this.mirrorClockLastNanos > 1_000_000_000L) {
            // Window focus loss / pause / long stall: never replay >1s of accumulated tick time.
            maxStepsPerFrame = 1;
        }
        if (!isPreviewAnimatable && !this.mirrorClockStarted) {
            // First frame after model switch / rebuild: lastNanos=now, zero catch-up. The new core
            // collection anchors its FixedStepClock at this same value on its first evaluate().
            this.stepBudget.reanchor(nowNanos, frameId);
        } else if (!isPreviewAnimatable && maxStepsPerFrame > 0) {
            HostAnimationStepBudget.Clamp clamp = this.stepBudget.clamp(
                    nowNanos, this.mirrorClockLastNanos, this.mirrorClockPhase, maxStepsPerFrame, frameId,
                    true);
            if (clamp.overBudget() && clamp.droppedSteps() > 0L && nowNanos > clamp.nanos()) {
                pendingDiscardedNanos = nowNanos - clamp.nanos();
            }
            nowNanos = clamp.nanos();
            if (clamp.report()) {
                reportDroppedAnimationSteps(clamp.droppedSteps());
            }
        } else if (isPreviewAnimatable && this.mirrorClockStarted && maxStepsPerFrame > 0) {
            HostAnimationStepBudget.Clamp clamp = this.stepBudget.clamp(
                    nowNanos, this.mirrorClockLastNanos, this.mirrorClockPhase, maxStepsPerFrame, frameId,
                    false);
            nowNanos = clamp.nanos();
        }

        var attachment = this.animatable.getAnimation(com.micaftic.morpher.resource.bundle.KipfelCompatibility.HAIR);
        boolean hasKipfel = active && !cardPreview && attachment != null && attachment.isStableKipfelAttachments() && this.library != null;

        // Exact 60Hz zero-step sub-frame fast-path: mirrors spm-core FixedStepClock.
        // Between 60Hz steps (e.g. 120-500Hz render frames), CodedAnimationCollection.evaluate()
        // ignores inputs and returns lastFrame.pose() unchanged. Skipping full MoLang sampling,
        // world queries, and controller evaluation here eliminates ~70-85% of per-frame 3rd-person CPU cost
        // while keeping head tracking and procedural overrides at full render FPS.
        if (active
                && this.lastPose != null
                && this.mirrorClockStarted
                && !this.hasAfterFrameHooks
                && !this.pendingRoamingSync
                && !this.pendingScalarSync
                && this.pendingExpressions.isEmpty()
                && this.watchRegistry == null
                && (!hasKipfel || this.kipfelRuntime != null)
                && !this.codedCollection.renderRatePhysics()
                && wouldProduceZeroSteps(nowNanos)) {
            writeSubStepPose(scenePose, nowNanos);
            if (isCardPreview()) scenePose.hideCardProps();
            if (!this.cachedDrivenRotationBones.isEmpty()) {
                scenePose.markDrivenRotationBones(this.cachedDrivenRotationBones);
            }
            List<HostControllerSlot<?>> fastSlots = this.animatable.getControllerSlots();
            for (int i = 0, n = fastSlots.size(); i < n; i++) {
                HostControllerSlot<HostAnimatable<TEntity>> typedSlot =
                        (HostControllerSlot<HostAnimatable<TEntity>>) fastSlots.get(i);
                typedSlot.applyProceduralPose(event, scenePose);
            }
            if (hasKipfel && this.kipfelRuntime != null) {
                this.kipfelRuntime.update(event, scenePose, buildDirectContext(event, Map.of()));
            }
            if (this.ribbonPhysicsRuntime != null) {
                this.ribbonPhysicsRuntime.update(event, scenePose, ribbonAuthoredVariables());
            }
            return;
        }

        // 1. Run pre-animation pending GUI / watch scripts
        runPending(event, true);
        if (this.watchRegistry != null) {
            this.watchRegistry.evaluatePreAnimation(buildDirectContext(event, Map.of()));
        }

        // 2. Evaluate controller predicates (JSON slots execute natively inside CodedAnimationCollection)
        List<HostControllerSlot<?>> slots = this.animatable.getControllerSlots();
        Map<String, CodedControllerCommand> commands = new LinkedHashMap<>(slots.size() * 2);
        HostMolangBindings.FrameCallCache callCache = HostMolangBindings.createCallCache(event);
        // One physics step per animation frame; PhysicsManager treats a backwards jump or a gap
        // wider than RECOVERY_SECONDS as a reset, so model reloads / timeline seeks re-seed the
        // filters instead of integrating across the discontinuity.
        this.hostPhysics.update(seekTime);
        callCache.bindPhysics(this.hostPhysics);
        Map<MolangBindings.Call, MolangValue> sampledCalls = new HashMap<>(Math.max(16, this.knownCallRequests.size() * 2));
        for (MolangBindings.Call known : this.knownCallRequests) {
            sampledCalls.put(known, HostMolangBindings.resolveCall(event, known, callCache));
        }

        if (active) {
            for (int slotIndex = 0, n = slots.size(); slotIndex < n; slotIndex++) {
                HostControllerSlot<?> slot = slots.get(slotIndex);
                HostControllerSlot<HostAnimatable<TEntity>> typedSlot =
                        (HostControllerSlot<HostAnimatable<TEntity>>) slot;
                try {
                    CodedControllerCommand scriptCmd = null;
                    boolean soundOverride = false;
                    if (this.hasSoundOverrideScripts) {
                        String soundEventKey = slot.getName().replace(".", "_ctrl_");
                        List<HostMolangScript> soundScripts = this.eventScripts.get(soundEventKey);
                        if (soundScripts != null && !soundScripts.isEmpty()) {
                            ControllerScriptOutcome outcome = evaluateControllerScript(
                                    slot, soundEventKey, event, sampledCalls, callCache);
                            scriptCmd = outcome.command;
                            soundOverride = outcome.soundOverride;
                        }
                    }
                    CodedControllerCommand cmd = scriptCmd != null
                            ? scriptCmd
                            : typedSlot.evaluateCommand(
                                    (HostActionEvent<HostAnimatable<TEntity>>) event,
                                    soundOverride);
                    commands.put(slot.getName(), cmd);
                } catch (RuntimeException ex) {
                    reportFailure(slot.getName(), ex);
                }
            }
            // Drive adaptive AnimationProgramRuntime instances for active clips carrying a verified programPlan,
            // publishing stabilized fixed-step outputs before CodedAnimationCollection evaluates the frame.
            syncActiveSlotPrograms(slots, commands, event);
        }

        long phaseCommandsDone = System.nanoTime();
        boolean isFirstCodedEval = this.lastEvaluatedCodedStep < 0L;
        boolean deferRoamingSyncForInit = isFirstCodedEval
                && this.hasPlayerInitScripts
                && this.pendingRoamingSync
                && this.roamingStruct != null;
        Map<String, Float> initRoamingOverlay = deferRoamingSyncForInit
                ? snapshotAllRoaming(this.roamingStruct)
                : Map.of();
        Map<MolangHooks.Phase, List<MolangValue>> hookArgs = buildHookArguments(isFirstCodedEval, deferRoamingSyncForInit);
        SceneInputs baseInputs = HostMolangBindings.buildInputs(event, sampledCalls, active, commands, hookArgs, callCache);
        int baseInputsCallCount = sampledCalls.size();
        long phaseInputsDone = System.nanoTime();

        // 3. Evaluate unified CodedAnimationCollection (coded + hybrid JSON controllers) in spm-core 1.3.1
        boolean interpolate = false;
        BonePose pose = this.lastPose != null ? this.lastPose : this.bindPose;
        boolean advancedStep = false;
        if (active) {
            CodedPoseFrame frame = evaluateCodedWithRetry(frameId, nowNanos, event, baseInputs, baseInputsCallCount,
                    sampledCalls, callCache, commands, hookArgs, isPreviewAnimatable, maxStepsPerFrame, limitMode);
            long phaseCoreDone = System.nanoTime();
            // Feed the cost guard with what this frame really cost, so the next frame's ceiling is a
            // measurement instead of an assumption. `lastFrameBudgetUsed` is the same charge the
            // [SM-PHASE] line prints as stepsUsed.
            this.lastFrameCoreNanos = Math.max(0L, phaseCoreDone - phaseInputsDone);
            this.lastFrameExecutedSteps = frame != null && this.lastEvaluatedCodedStep >= 0L
                    ? (int) Math.min(Integer.MAX_VALUE, Math.max(0L, frame.step() - this.lastEvaluatedCodedStep))
                    : 0;
            logPhaseCosts(phaseCommandsDone, phaseInputsDone, phaseCoreDone, sampledCalls.size(), slots.size());
            if (frame != null) {
                this.recoveryPolicy.onFrameSuccess();
                long executedNanos = this.lastExecutedAttemptNanos;
                advanceMirrorClock(executedNanos);
                if (isPreviewAnimatable) {
                    this.previewClock.commitExecuted(requestedTargetNanos, executedNanos);
                } else {
                    long retryDropped = Math.max(0L, nowNanos - executedNanos);
                    long totalDropped = pendingDiscardedNanos + retryDropped;
                    if (totalDropped > 0L) {
                        this.droppedClockOffsetNanos += totalDropped;
                    }
                }
                long previousStep = this.lastEvaluatedCodedStep;
                advancedStep = frame.step() != previousStep;
                boolean renderPhysicsApplied = this.codedCollection.lastEvaluationAppliedRenderPhysics();
                this.lastEvaluatedCodedStep = frame.step();
                if (advancedStep) {
                    // Only clear pending GUI/script variable sync flags once a real 60Hz core step
                    // has executed BEFORE_STEP; clearing them on zero-step high-FPS frames silently
                    // drops wheel clicks and lets syncRoamingFromCore() revert them on the next step.
                    this.pendingRoamingSync = false;
                    this.pendingScalarSync = false;
                    this.pendingScalarVars.clear();
                }
                if (!advancedStep && !renderPhysicsApplied && this.lastPose != null && frame.effects().isEmpty()) {
                    // Zero-step frame (e.g. 120-240Hz render frame between 60Hz animation ticks):
                    // reuse the already-evaluated pose without re-allocating.
                    interpolate = true;
                } else {
                    pose = frame.pose();
                    Map<String, CodedControllerSnapshot> snapByName = new HashMap<>(frame.controllers().size() * 2);
                    for (CodedControllerSnapshot s : frame.controllers()) {
                        snapByName.put(s.name(), s);
                    }
                    for (int slotIndex = 0, n = slots.size(); slotIndex < n; slotIndex++) {
                        HostControllerSlot<?> slot = slots.get(slotIndex);
                        if (advancedStep) {
                            slot.acknowledgeCommandDelivery();
                        }
                        CodedControllerSnapshot snap = snapByName.get(slot.getName());
                        if (snap != null) {
                            boolean finished = !snap.contributing()
                                    || (snap.selectedClip().isEmpty() && slot.isPlaying());
                            slot.updateFeedback(snap.selectedClip(), snap.animationTimeSeconds(), snap.contributing(), finished);
                            this.animatable.setAnimationState(slot.getName(),
                                    snap.contributing() ? HostPlayState.State.RUNNING : HostPlayState.State.IDLE);
                            if (!snap.contributing()) {
                                releaseSlotProgram(slot.getName());
                            }
                            if (advancedStep) {
                                diagnoseZeroWeightState(slot, event, sampledCalls, frame.step());
                            }
                        }
                    }
                    if (this.coreClipRuntime != null) {
                        pose = applyCoreClipPosesAndCues(
                                pose, slots, snapByName, nowNanos, advancedStep, event, scenePose, sampledCalls, callCache);
                    }
                    if (advancedStep) {
                        dispatchExtraSameTickSounds(slots, snapByName);
                    }
                    // Apply bone color / transparency / glow effects
                    try {
                        pose = this.boneEffects.apply(this.skeleton, pose, frame.effects());
                    } catch (RuntimeException ex) {
                        reportFailure("bone_effects", ex);
                    }
                    // Dispatch effects (sounds, particles)
                    if (!frame.effects().isEmpty()) {
                        HostMolangBindings.dispatchEffects(this.animatable, event, this.audioPlayerManager, GLOBAL_AUDIO, scenePose, frame.effects());
                    }
                    // Propagate roaming variable writes back into RoamingStruct for server sync
                    if (advancedStep) {
                        syncRoamingFromCore();
                        if (!initRoamingOverlay.isEmpty() && this.roamingStruct != null) {
                            initRoamingOverlay.forEach(this.roamingStruct::putFloat);
                            this.adhocVariables.put("roaming", this.roamingStruct.toMolangStruct());
                            this.lastRoamingRevision = this.roamingStruct.revision();
                            this.pendingRoamingSync = true;
                        }
                        long stepDelta = previousStep >= 0L ? (frame.step() - previousStep) : 0L;
                        this.previousPose = (stepDelta == 1L && this.lastPose != null) ? this.lastPose : pose;
                        // 只读探针（-Dsm.hair.debug=true）：Trissy 这类模型把弹簧积分器手写进 v.*，
                        // AnimationProgramAnalyzer 的 physicsNodes 收集不到（日志里是 nodes=[]），
                        // 所以这里在「真实 60Hz 步之后」的 codedCollection 变量出口 dump 累加器实值，
                        // 用来区分 frozen / diverged / jitter 三种乱观感（见 HairPhysicsProbe KDoc）。
                        // 只在 advancedStep 采样：零步帧的变量快照与上一步完全相同，重复采样没有信息。
                        if (HairPhysicsProbe.enabled()) {
                            // Only SpmEntity carries the model id; other HostAnimatable subclasses (the
                            // synthetic sample animatable) have no identity and stay silent.
                            HairPhysicsProbe.sample(
                                    this.animatable instanceof com.micaftic.morpher.client.entity.SpmEntity<?> identified
                                            ? identified.getModelId() : null,
                                    this.codedCollection.typedVariables());
                        }
                    }
                    this.lastPose = pose;
                    if (advancedStep && !renderPhysicsApplied) {
                        // Also interpolate on step frames using the remainder phase after the step;
                        // writing lastPose directly on step frames and previousPose on the next
                        // zero-step frame produced a 60Hz forward-then-backward sawtooth snap.
                        // Skip legacy sub-step blending when Core already produced a render-rate pose.
                        interpolate = true;
                    }
                }
            }
        }

        // 4. Write pose into ModelScenePose
        if (interpolate) {
            writeSubStepPose(scenePose, nowNanos);
        } else {
            scenePose.writeBonePose(pose);
        }
        if (isCardPreview()) scenePose.hideCardProps();
        if (active && this.library != null) {
            if (advancedStep || this.cachedDrivenRotationBones.isEmpty()) {
                this.cachedDrivenRotationBones.clear();
                for (int i = 0, n = slots.size(); i < n; i++) {
                    HostControllerSlot<?> slot = slots.get(i);
                    String clip = slot.getActiveClipName();
                    if (slot.isPlaying() && !clip.isEmpty()) {
                        ClipDrivenCache driven = resolveStateDrivenCache(slot.getName(), clip);
                        if (driven != null && !driven.rotationBones().isEmpty()) {
                            this.cachedDrivenRotationBones.addAll(driven.rotationBones());
                        }
                    }
                }
            }
            if (!this.cachedDrivenRotationBones.isEmpty()) {
                scenePose.markDrivenRotationBones(this.cachedDrivenRotationBones);
            }
        }

        // 5. Run procedural slot overrides (VehicleRotationController, VanillaHumanoidPoseSampler, etc.)
        for (int i = 0, n = slots.size(); i < n; i++) {
            HostControllerSlot<HostAnimatable<TEntity>> typedSlot =
                    (HostControllerSlot<HostAnimatable<TEntity>>) slots.get(i);
            typedSlot.applyProceduralPose(event, scenePose);
        }

        // 6. Kipfel runtime physics post-pass if active on this model
        if (hasKipfel) {
            if (this.kipfelRuntime == null) {
                this.kipfelRuntime = new KipfelRuntime(this.animatable, this.library, this.skeleton, this.bindPose);
            }
            this.kipfelRuntime.update(event, scenePose, buildDirectContext(event, sampledCalls));
        }

        // 6b. YSM 原生丝带 / 发丝物理：作者只写参数（v.ribbonphy_* / v.L*），宿主弹簧求解器补上角度。
        // 放在 Kipfel 之后，它是这批骨骼的最后一道写入；只对「作者写了物理公式」的骨骼生效。
        // 第三个参数是内核的变量表：作者把整条求解器写在 timeline 里时（v.ribbonphy_X_rot = …），
        // 宿主按通道读到非零就让位，不再叠加。
        if (this.ribbonPhysicsRuntime != null) {
            this.ribbonPhysicsRuntime.update(event, scenePose, ribbonAuthoredVariables());
        }

        // 7. Run post-animation GUI / watch scripts
        runPending(event, false);
        if (this.watchRegistry != null) {
            this.watchRegistry.evaluatePostAnimation(buildDirectContext(event, sampledCalls));
        }
    }

    /**
     * 内核当前变量表（作者 timeline / controller 写的 {@code v.*}），供丝带物理判定「作者在不在算」。
     *
     * <p>{@link CodedAnimationCollection#typedVariables()} 返回的是内核持有的那个不可变 Map 本身
     * （不是拷贝，已经核对过 1.3.12 字节码），所以这里只做一次取引用，不分配、不复制；
     * 丝带侧每个通道每步只查几个 key。</p>
     */
    private @Nullable Map<String, MolangValue> ribbonAuthoredVariables() {
        CodedAnimationCollection collection = this.codedCollection;
        return collection == null ? null : collection.typedVariables();
    }

    public synchronized void setWatchRegistry(@Nullable com.micaftic.morpher.client.animation.molang.MolangWatchRegistry watchRegistry) {
        this.watchRegistry = watchRegistry;
    }

    /**
     * One DEBUG line per {@link HostAnimationStepBudget#REPORT_EVERY_DROPS} throttled frame, naming the
     * model so a pack that keeps hitting the ceiling is identifiable from a log alone. The line carries
     * the per-frame numbers the plan asks for (dropped steps of that frame, the ceiling in force, the
     * steps the clock demanded) plus the running totals, because "the animation is slow" is otherwise
     * not attributable from a log.
     */
    /**
     * One {@code [SM-PHASE]} line per second under {@code AnimationDebugLog}: how much of the animation
     * tick went to controller commands (predicates + host scripts) versus the core's frame evaluation.
     *
     * <p>The profiler's {@code costMs} answers "how much", not "where": a 645-bone pack measured 69 ms
     * per frame in game and 3.9 ms in the headless harness, and the difference can only be attributed by
     * splitting the tick.</p>
     */
    private void logPhaseCosts(long commandsDoneNanos, long inputsDoneNanos, long coreDoneNanos,
                               int sampledCalls, int slotCount) {
        if ((this.animatable.getEntity().tickCount % 20) != 0) {
            return;
        }
        if (!com.micaftic.morpher.core.config.ConfigPolicies.diagnostics().animationDebugLog()) {
            return;
        }
        double commandsMs = (commandsDoneNanos - this.phaseTickStartNanos) / 1_000_000.0;
        double inputsMs = (inputsDoneNanos - commandsDoneNanos) / 1_000_000.0;
        double coreMs = (coreDoneNanos - inputsDoneNanos) / 1_000_000.0;
        YesSteveModel.LOGGER.info("[SM-PHASE] model={} slots={} sampledCalls={} commandsMs={} inputsMs={} coreMs={} stepsUsed={} attempts={} step={} steps={} ceiling={} msPerStep={}",
                animationBudgetSubject(), slotCount, sampledCalls,
                String.format(java.util.Locale.ROOT, "%.2f", commandsMs),
                String.format(java.util.Locale.ROOT, "%.2f", inputsMs),
                String.format(java.util.Locale.ROOT, "%.2f", coreMs),
                this.lastFrameBudgetUsed, this.lastFrameAttempts, this.lastEvaluatedCodedStep,
                this.lastFrameExecutedSteps, this.frameCost.lastCeiling(),
                String.format(java.util.Locale.ROOT, "%.2f", this.frameCost.measuredMsPerStep()));
    }

    private void reportDroppedAnimationSteps(long droppedSteps) {
        YesSteveModel.LOGGER.debug("[SM-ANIM] dropped {}/frame of {} requested steps for {} (ceiling={}, executed={}, totalDropped={}, dropFrames={})",
                droppedSteps, this.stepBudget.lastTargetSteps(), animationBudgetSubject(),
                this.stepBudget.effectiveCeiling(), this.stepBudget.lastExecutedSteps(),
                this.stepBudget.droppedSteps(), this.stepBudget.dropEvents());
    }

    private String animationBudgetSubject() {
        if (this.animatable instanceof com.micaftic.morpher.client.entity.SpmEntity<?> identified) {
            String modelId = identified.getModelId();
            if (modelId != null && !modelId.isBlank()) {
                return modelId;
            }
        }
        return this.animatable.getEntity().getUUID().toString();
    }

    private @Nullable CodedPoseFrame evaluateCodedWithRetry(
            long frameId,
            long nowNanos,
            HostActionEvent<?> event,
            SceneInputs baseInputs,
            int baseInputsCallCount,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            HostMolangBindings.FrameCallCache callCache,
            Map<String, CodedControllerCommand> commands,
            Map<MolangHooks.Phase, List<MolangValue>> hookArgs,
            boolean preview,
            int expectedSteps,
            dev.spm.core.scene.PreviewLimitMode limitMode) {
        // Lazily built: a frame that resolves everything costs no allocation here.
        Set<String> unresolved = null;
        // One retry at a single step: see the STEPS branch below. Never more, so a pack that cannot fit
        // one step into the whole frame budget fails once instead of burning the budget twice.
        boolean stepRetryUsed = false;
        long attemptNanos = nowNanos;
        this.lastExecutedAttemptNanos = nowNanos;
        this.lastFrameBudgetUsed = 0L;
        int maxAttempts = HostAnimationRecoveryPolicy.maxAttempts(preview);
        boolean cardPreview = isCardPreview();
        int frameBudgetSteps = cardPreview && !recoveringCard
                ? dev.spm.core.scene.CardScriptBudgetPolicy.resolveBudgetSteps(
                        expectedSteps, !this.mirrorClockStarted, largeAuthoredCard, limitMode)
                : FRAME_BUDGET_STEPS;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            ScriptBudget budget = new ScriptBudget(frameBudgetSteps, FRAME_BUDGET_DEPTH, new CancellationToken());
            this.lastFrameAttempts = attempt + 1;
            try {
                // First attempt reuses this frame's host sample directly (already includes commands).
                SceneInputs inputs = (attempt == 0 && sampledCalls.size() == baseInputsCallCount)
                        ? baseInputs
                        : HostMolangBindings.buildInputs(event, sampledCalls, true, commands, hookArgs, callCache);
                CodedPoseFrame evaluated = this.codedCollection.evaluate(frameId, attemptNanos, inputs, budget);
                this.lastExecutedAttemptNanos = attemptNanos;
                this.lastFrameBudgetUsed += frameBudgetSteps - budget.remainingSteps();
                return evaluated;
            } catch (MolangException missing) {
                this.lastFrameBudgetUsed += frameBudgetSteps - budget.remainingSteps();
                var req = missing.bindingRequest().orElse(null);
                if (req == null || sampledCalls.containsKey(req)) {
                    if (req == null && missing.reason() == MolangException.Reason.STEPS
                            && !stepRetryUsed && this.mirrorClockStarted) {
                        // The frame wanted more than the whole script budget: at 12 FPS the core's
                        // 12-step catch-up can exceed 4 M steps. Retrying the SAME frame at exactly
                        // one step advances the clock and keeps the pose — unless this attempt was
                        // ALREADY clamped to <= 1 step, in which case retrying the identical clock
                        // would only burn the entire budget a second time for nothing.
                        this.frameCost.noteBudgetExhausted();
                        long oneStepNanos = clampedClockForOneStep(attemptNanos);
                        if (oneStepNanos < attemptNanos) {
                            stepRetryUsed = true;
                            attemptNanos = oneStepNanos;
                            continue;
                        }
                    }
                    reportFailure("coded_collection", missing);
                    this.recoveryPolicy.onFrameAborted(
                            req == null && missing.reason() == MolangException.Reason.STEPS
                                    ? HostAnimationRecoveryPolicy.FailureKind.STEPS
                                    : HostAnimationRecoveryPolicy.FailureKind.UNRESOLVED_HOST_CALL,
                            preview);
                    return null;
                }
                if (unresolved == null) {
                    unresolved = new LinkedHashSet<>();
                }
                unresolved.add(req.name());
                registerKnownCall(req);
                sampledCalls.put(req, HostMolangBindings.resolveCall(event, req, callCache));
            } catch (RuntimeException ex) {
                reportFailure("coded_collection", ex);
                this.recoveryPolicy.onFrameAborted(HostAnimationRecoveryPolicy.FailureKind.RUNTIME, preview);
                return null;
            }
        }
        reportUnresolvedCalls(unresolved);
        this.recoveryPolicy.onFrameAborted(HostAnimationRecoveryPolicy.FailureKind.UNRESOLVED_HOST_CALL, preview);
        return null;
    }

    /**
     * The clock value that makes spm-core's {@code FixedStepClock} execute exactly <b>one</b> 60 Hz
     * step from the position the core is currently at (the host mirror), whatever delta the render
     * frame asked for.
     *
     * <p>Arithmetic mirrors {@link HostAnimationStepBudget} exactly ({@code
     * ceil((steps * 1s - phase) / 60)}), but it is computed here instead of through the budget object
     * so a one-off emergency retry cannot disturb the budget's per-frame state (its same-frame guard
     * and its drop counters belong to the normal path).</p>
     */
    private long clampedClockForOneStep(long nowNanos) {
        long numerator = HostAnimationStepBudget.NANOS_PER_SECOND - this.mirrorClockPhase;
        long delta = (numerator + HostAnimationStepBudget.STEPS_PER_SECOND - 1L)
                / HostAnimationStepBudget.STEPS_PER_SECOND;
        long clamped = this.mirrorClockLastNanos + delta;
        return Math.min(nowNanos, clamped);
    }

    /**
     * One WARN when a frame burned every retry: the names are what the host could not resolve, so the
     * operator can tell "pack uses an unimplemented call" from "host binding regressed".
     */
    private static void reportUnresolvedCalls(@Nullable Set<String> unresolved) {
        if (unresolved == null || unresolved.isEmpty()) {
            return;
        }
        String key = String.join(",", unresolved);
        if (REPORTED_UNRESOLVED_CALLS.size() > REPORTED_UNRESOLVED_CALLS_LIMIT) {
            REPORTED_UNRESOLVED_CALLS.clear();
        }
        if (!REPORTED_UNRESOLVED_CALLS.add(key)) {
            return;
        }
        YesSteveModel.LOGGER.warn(
                "[SM-ANIM] animation frame dropped after {} full re-evaluations; unresolved host calls: {}",
                MAX_FRAME_CALL_ATTEMPTS, unresolved);
    }


    private record ControllerScriptOutcome(@Nullable CodedControllerCommand command, boolean soundOverride) {
        static final ControllerScriptOutcome NONE = new ControllerScriptOutcome(null, false);
    }

    private ControllerScriptOutcome evaluateControllerScript(
            HostControllerSlot<?> slot,
            String eventKey,
            HostActionEvent<?> event,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            HostMolangBindings.FrameCallCache callCache) {
        List<HostMolangScript> list = this.eventScripts.get(eventKey);
        if (list == null || list.isEmpty()) {
            return ControllerScriptOutcome.NONE;
        }
        HostMolangScript script = list.getFirst();
        if (script == null || !script.parsedSuccessfully()) {
            return ControllerScriptOutcome.NONE;
        }
        Map<MolangBindings.Call, MolangValue> scriptCalls = new HashMap<>(sampledCalls);
        Map<String, MolangValue> beforeVars = snapshotHostAndCoreVariables();
        Map<String, MolangValue> afterVars = new LinkedHashMap<>();

        String requestedAnimation = null;
        CodedLoopMode requestedLoopMode = null;
        double transitionTicks = slot.defaultTransitionTicks();
        double speed = 1.0;
        boolean reset = false;

        MolangValue result = MolangValue.missing();
        if (script.isConstant()) {
            result = MolangValue.number(script.constantValue());
        } else {
            for (int attempt = 0; attempt < 32; attempt++) {
                try {
                    MolangContext ctx = buildDirectContext(event, scriptCalls);
                    result = script.evaluateValue(ctx);
                    afterVars.clear();
                    afterVars.putAll(ctx.typedVariables());
                    break;
                } catch (MolangException missing) {
                    var req = missing.bindingRequest().orElse(null);
                    if (req == null || scriptCalls.containsKey(req)) {
                        result = MolangValue.missing();
                        break;
                    }
                    String callName = req.name();
                    List<MolangValue> callArgs = req.arguments();
                    if ("ctrl.set_animation".equals(callName)) {
                        if (!callArgs.isEmpty()) {
                            MolangValue first = callArgs.getFirst();
                            if (first instanceof MolangValue.TextValue tv && !tv.value().isBlank()) {
                                requestedAnimation = tv.value();
                            }
                        }
                        if (callArgs.size() >= 2) {
                            requestedLoopMode = parseControllerLoopMode(callArgs.get(1));
                        }
                        scriptCalls.put(req, MolangValue.number(0.0));
                        continue;
                    }
                    if ("ctrl.set_beginning_transition_length".equals(callName)) {
                        if (!callArgs.isEmpty()) {
                            double sec = callArgs.getFirst().number();
                            if (Double.isFinite(sec) && sec >= 0.0) {
                                transitionTicks = sec * 20.0;
                            }
                        }
                        scriptCalls.put(req, MolangValue.number(0.0));
                        continue;
                    }
                    if ("ctrl.set_animation_speed".equals(callName)) {
                        if (!callArgs.isEmpty()) {
                            double sp = callArgs.getFirst().number();
                            if (Double.isFinite(sp) && sp >= 0.0) {
                                speed = sp;
                            }
                        }
                        scriptCalls.put(req, MolangValue.number(0.0));
                        continue;
                    }
                    if ("ctrl.stop_transition".equals(callName)) {
                        transitionTicks = 0.0;
                        scriptCalls.put(req, MolangValue.number(0.0));
                        continue;
                    }
                    if ("ctrl.reset_animation".equals(callName)) {
                        reset = true;
                        scriptCalls.put(req, MolangValue.number(0.0));
                        continue;
                    }
                    registerKnownCall(req);
                    MolangValue resolved = HostMolangBindings.resolveCall(event, req, callCache);
                    sampledCalls.put(req, resolved);
                    scriptCalls.put(req, resolved);
                } catch (RuntimeException ex) {
                    result = MolangValue.missing();
                    break;
                }
            }
        }

        if (!afterVars.isEmpty()) {
            recordVariableMutations(beforeVars, afterVars, false, false);
        }

        // Matches HostMolangBindings ctrl.state_* constants (continue=2, stop=3, pause=4, bypass=5)
        // so an implicit boolean 0.0/1.0 return from an assignment statement (e.g. 21_saint's
        // ArrowShoot@player_ctrl_use.molang ending with `v.BowLastUse = ctrl.use('mainhand',':bow');`)
        // can never be mistaken for ctrl.state_stop.
        int code = (int) Math.round(result.number());
        if (requestedAnimation != null && !requestedAnimation.isEmpty()) {
            String resolvedAnim = resolveSlotAnimationName(requestedAnimation);
            CodedLoopMode loopMode = requestedLoopMode != null
                    ? requestedLoopMode
                    : resolveClipDefaultLoopMode(resolvedAnim);
            if (code == 2) {
                return new ControllerScriptOutcome(
                        new CodedControllerCommand(
                                CodedPlayDecision.CONTINUE,
                                resolvedAnim,
                                loopMode,
                                transitionTicks,
                                speed,
                                reset,
                                false),
                        false);
            }
            if (code == 4) {
                return new ControllerScriptOutcome(
                        new CodedControllerCommand(
                                CodedPlayDecision.PAUSE,
                                resolvedAnim,
                                loopMode,
                                transitionTicks,
                                speed,
                                reset,
                                false),
                        false);
            }
        }
        if (code == 3) {
            return new ControllerScriptOutcome(
                    new CodedControllerCommand(
                            CodedPlayDecision.STOP, "", CodedLoopMode.PLAY_ONCE, 0.0, 1.0, false, false),
                    false);
        }
        if (code == 5 && isAuxiliaryScriptSlot(slot.getName())) {
            return new ControllerScriptOutcome(
                    new CodedControllerCommand(
                            CodedPlayDecision.STOP, "", CodedLoopMode.PLAY_ONCE, 0.0, 1.0, false, false),
                    false);
        }
        return new ControllerScriptOutcome(null, code == 2 || code == 4 || code == 5);
    }

    private static boolean isAuxiliaryScriptSlot(String slotName) {
        return slotName != null && (slotName.contains(".pre_") || slotName.contains(".post_"));
    }

    private String resolveSlotAnimationName(String requested) {
        if (this.library != null && this.library.hasClip(requested)) {
            return requested;
        }
        var clip = this.animatable.getAnimation(requested);
        if (clip != null && clip.name() != null && this.library != null && this.library.hasClip(clip.name())) {
            return clip.name();
        }
        return requested;
    }

    private CodedLoopMode resolveClipDefaultLoopMode(String clipName) {
        var clip = this.animatable.getAnimation(clipName);
        return clip != null ? clip.loopMode() : CodedLoopMode.LOOP;
    }

    /**
     * 解析脚本调用参数里的循环模式（{@code ctrl.play_animation('x', 'loop')}）。
     *
     * <p><b>为什么不改成读 {@code AnimationCapabilities}</b>：这不是「这个模型的动画文件里有没有
     * 某种数据」的猜测，而是宿主运行时对一个**脚本实参**的解释（Molang 调用传进来的字符串/数字）。
     * 内核能力摘要描述的是文档的动画能力，与「某一行脚本要求这次播放怎么循环」是两件事，
     * 也不存在第二个真相来源。文档级的循环语义仍然只有一处：{@code ClipSpec.loopMode()}（来自
     * 内核 {@code BbmodelAnimationLibrary.loop(name)}）。</p>
     */
    private static @Nullable CodedLoopMode parseControllerLoopMode(MolangValue value) {
        if (value instanceof MolangValue.TextValue tv) {
            return switch (tv.value().trim().toLowerCase(Locale.ROOT)) {
                case "loop", "true" -> CodedLoopMode.LOOP;
                case "hold_on_last_frame" -> CodedLoopMode.HOLD_ON_LAST_FRAME;
                case "play_once", "false" -> CodedLoopMode.PLAY_ONCE;
                default -> null;
            };
        }
        double n = value.number();
        if (Double.isFinite(n)) {
            int code = (int) Math.round(n);
            return switch (code) {
                case 1 -> CodedLoopMode.LOOP;
                case 3 -> CodedLoopMode.HOLD_ON_LAST_FRAME;
                case 0 -> CodedLoopMode.PLAY_ONCE;
                default -> null;
            };
        }
        return null;
    }

    private MolangValue evaluateScriptWithRetry(
            HostMolangScript script,
            HostActionEvent<?> event,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            @Nullable HostMolangBindings.FrameCallCache callCache,
            @Nullable Map<String, MolangValue> outVars) {
        if (script == null || !script.parsedSuccessfully()) {
            return MolangValue.missing();
        }
        if (script.isConstant()) {
            return MolangValue.number(script.constantValue());
        }
        for (int attempt = 0; attempt < 32; attempt++) {
            try {
                MolangContext ctx = buildDirectContext(event, sampledCalls);
                MolangValue value = script.evaluateValue(ctx);
                if (outVars != null) {
                    outVars.putAll(ctx.typedVariables());
                }
                return value;
            } catch (MolangException missing) {
                var req = missing.bindingRequest().orElse(null);
                if (req == null || sampledCalls.containsKey(req)) {
                    return MolangValue.missing();
                }
                registerKnownCall(req);
                sampledCalls.put(req, HostMolangBindings.resolveCall(event, req, callCache));
            } catch (RuntimeException ex) {
                return MolangValue.missing();
            }
        }
        return MolangValue.missing();
    }

    private MolangContext buildDirectContext(
            HostActionEvent<?> event,
            Map<MolangBindings.Call, MolangValue> sampledCalls) {
        SceneInputs inputs = HostMolangBindings.buildInputs(event, sampledCalls, false, Map.of());
        Map<String, MolangValue> vars = snapshotHostAndCoreVariables();
        ScriptBudget budget = new ScriptBudget(FRAME_BUDGET_STEPS, FRAME_BUDGET_DEPTH, new CancellationToken());
        return new MolangContext(inputs, vars, toCorePrograms(this.extraFunctions), budget);
    }

    private Map<String, MolangValue> snapshotHostAndCoreVariables() {
        Map<String, MolangValue> vars = new LinkedHashMap<>();
        if (this.codedCollection != null) {
            vars.putAll(this.codedCollection.typedVariables());
        }
        vars.putAll(this.adhocVariables);
        this.pendingScalarVars.forEach((k, v) -> vars.put(k, MolangValue.number(v)));
        if (this.roamingStruct != null) {
            vars.put("roaming", this.roamingStruct.toMolangStruct());
        }
        return vars;
    }

    private void runPending(HostActionEvent<?> event, boolean before) {
        if (this.pendingExpressions.isEmpty()) {
            return;
        }
        var it = this.pendingExpressions.iterator();
        Map<MolangBindings.Call, MolangValue> calls = new HashMap<>(Math.max(8, this.knownCallRequests.size() * 2));
        for (MolangBindings.Call known : this.knownCallRequests) {
            calls.put(known, HostMolangBindings.resolveCall(event, known));
        }
        while (it.hasNext()) {
            PendingExpression next = it.next();
            if (next.executeBeforeAnimation != before) {
                continue;
            }
            it.remove();
            String result;
            try {
                Map<String, MolangValue> beforeVars = snapshotHostAndCoreVariables();
                Map<String, MolangValue> afterVars = new LinkedHashMap<>();
                MolangValue val = evaluateScriptWithRetry(next.script, event, calls, null, afterVars);
                boolean roamingTouched = false;
                if (this.roamingStruct != null && HostMolangRegistry.isRoamingVariableAssignment(next.script.source())) {
                    MolangValue beforeRoaming = beforeVars.get("roaming");
                    MolangValue afterRoaming = afterVars.get("roaming");
                    if (afterRoaming == null || afterRoaming.equals(beforeRoaming)) {
                        // Fallback if direct evaluation did not mutate the roaming struct (e.g. non-standard syntax)
                        applyDirectRoamingAssignment(next.script.source());
                        this.adhocVariables.put("roaming", this.roamingStruct.toMolangStruct());
                        this.pendingRoamingSync = true;
                        roamingTouched = true;
                    }
                }
                recordVariableMutations(beforeVars, afterVars, roamingTouched, true);
                if (val == null || val == MolangValue.missing()) {
                    result = "null";
                } else if (val instanceof MolangValue.TextValue text) {
                    result = "'" + text.value() + "'";
                } else if (val instanceof MolangValue.BooleanValue bool) {
                    result = Boolean.toString(bool.value());
                } else {
                    result = Double.toString(val.number());
                }
            } catch (Throwable th) {
                result = "Error: " + th.getMessage();
            }
            if (next.callback != null) {
                next.callback.accept(result);
            }
        }
    }

    private void recordVariableMutations(
            Map<String, MolangValue> beforeVars,
            Map<String, MolangValue> afterVars,
            boolean roamingAlreadyTouched,
            boolean allowRebuild) {
        if (afterVars.isEmpty()) {
            return;
        }
        boolean unknownHookKey = false;
        for (Map.Entry<String, MolangValue> entry : afterVars.entrySet()) {
            String key = entry.getKey();
            MolangValue afterVal = entry.getValue();
            if ("roaming".equals(key)) {
                MolangValue beforeVal = beforeVars.get("roaming");
                if (afterVal != null && !afterVal.equals(beforeVal)) {
                    if (this.roamingStruct != null) {
                        this.roamingStruct.applyMolangDiff(afterVal);
                        this.adhocVariables.put("roaming", this.roamingStruct.toMolangStruct());
                    } else {
                        this.adhocVariables.put("roaming", afterVal);
                    }
                    this.pendingRoamingSync = true;
                }
                continue;
            }
            MolangValue beforeVal = beforeVars.get(key);
            if (afterVal == null || afterVal.equals(beforeVal)) {
                continue;
            }
            double num = afterVal.number();
            if (Double.isFinite(num)) {
                this.adhocVariables.put(key, MolangValue.number(num));
                this.pendingScalarVars.put(key, num);
                this.pendingScalarSync = true;
                if (key.matches("[a-z_][a-z0-9_]*") && this.registeredHookVarNames.add(key)) {
                    unknownHookKey = true;
                }
            }
        }
        if (roamingAlreadyTouched && this.roamingStruct != null) {
            this.adhocVariables.put("roaming", this.roamingStruct.toMolangStruct());
            this.pendingRoamingSync = true;
        }
        if (allowRebuild && unknownHookKey && this.initialized && this.codedCollection != null) {
            // Preserve live Core variables and rebuild hook program so the newly discovered key syncs cleanly.
            this.codedCollection.typedVariables().forEach((k, v) -> {
                if (!"roaming".equals(k) && !this.pendingScalarVars.containsKey(k)) {
                    double n = v.number();
                    if (Double.isFinite(n)) {
                        this.pendingScalarVars.put(k, n);
                    }
                }
            });
            rebuildRuntimeControllers();
        }
    }

    private void applyDirectRoamingAssignment(String source) {
        if (this.roamingStruct == null || source == null) {
            return;
        }
        for (String stmt : source.split(";")) {
            String trimmed = stmt.trim();
            int eq = trimmed.indexOf('=');
            if (eq <= 0) continue;
            String lhs = trimmed.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String rhs = trimmed.substring(eq + 1).trim();
            String prefix = lhs.startsWith("v.roaming.") ? "v.roaming." : lhs.startsWith("variable.roaming.") ? "variable.roaming." : null;
            if (prefix == null) continue;
            String varName = lhs.substring(prefix.length());
            if ("true".equalsIgnoreCase(rhs)) {
                this.roamingStruct.putFloat(varName, 1.0f);
                continue;
            }
            if ("false".equalsIgnoreCase(rhs)) {
                this.roamingStruct.putFloat(varName, 0.0f);
                continue;
            }
            try {
                float value = Float.parseFloat(rhs);
                this.roamingStruct.putFloat(varName, value);
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private void syncRoamingFromCore() {
        if (this.roamingStruct == null || this.codedCollection == null) {
            return;
        }
        MolangValue roaming = this.codedCollection.typedVariables().get("roaming");
        if (roaming != null) {
            this.roamingStruct.applyMolangDiff(roaming);
            this.lastRoamingRevision = this.roamingStruct.revision();
        }
    }

    public synchronized void execute(
            HostMolangScript script,
            boolean isClientPlayer,
            boolean executeBeforeAnimation,
            @Nullable Consumer<String> resultConsumer) {
        if (script == null) {
            return;
        }
        var facts = AnimationProgramAnalyzer.inspect(script);
        if (facts.unknownEffect() || !facts.physicsNodes().isEmpty()) {
            this.programExternalWrites = true;
            this.programs.values().forEach(AnimationProgramRuntime::close);
            this.programs.clear();
            this.activeSlotPrograms.clear();
        } else if (!facts.writes().isEmpty()) {
            boolean touchesNonRoaming = false;
            for (String w : facts.writes()) {
                if (!"roaming".equals(w) && !w.startsWith("roaming.")) {
                    touchesNonRoaming = true;
                    break;
                }
            }
            if (touchesNonRoaming) {
                if (this.programs.isEmpty()) {
                    this.programExternalWrites = true;
                } else {
                    var it = this.programs.entrySet().iterator();
                    while (it.hasNext()) {
                        var entry = it.next();
                        AnimationProgramPlan plan = entry.getKey();
                        boolean overlaps = false;
                        for (String w : facts.writes()) {
                            if (plan.reads().contains(w) || plan.writes().contains(w)) {
                                overlaps = true;
                                break;
                            }
                        }
                        if (overlaps) {
                            entry.getValue().close();
                            it.remove();
                            this.programExternalWrites = true;
                        }
                    }
                    if (this.programExternalWrites) {
                        this.activeSlotPrograms.clear();
                    }
                }
            }
        }
        this.pendingExpressions.add(new PendingExpression(script, isClientPlayer, executeBeforeAnimation, resultConsumer));
    }

    public synchronized void setRoamingProperties(@Nullable RoamingStruct struct) {
        int rev = struct == null ? -1 : struct.revision();
        if (this.roamingStruct == struct && this.lastRoamingRevision == rev) {
            return;
        }
        this.roamingStruct = struct;
        this.lastRoamingRevision = rev;
        if (struct != null) {
            this.adhocVariables.put("roaming", struct.toMolangStruct());
            this.pendingRoamingSync = true;
        } else {
            this.adhocVariables.remove("roaming");
            this.pendingRoamingSync = false;
        }
    }

    public synchronized void forEachPropertyName(Consumer<String> consumer) {
        if (this.codedCollection != null) {
            this.codedCollection.typedVariables().keySet().forEach(consumer);
        }
        if (this.roamingStruct != null) {
            this.roamingStruct.forEachVar(consumer);
        }
    }

    public synchronized Map<String, MolangValue> typedVariables() {
        return this.codedCollection != null ? this.codedCollection.typedVariables() : Map.of();
    }

    public synchronized boolean runProgram(AnimationProgramPlan plan, HostActionEvent<?> event) {
        if (this.programExternalWrites) {
            return false;
        }
        var current = this.animatable.getAnimation(plan.animationName());
        if (current == null || current.programPlan() != plan) {
            return true;
        }
        var runtime = this.programs.computeIfAbsent(plan, key -> new AnimationProgramRuntime(key, this.programGeneration));
        runtime.update(this.animatable, event, this.programGeneration, this.adhocVariables);
        publishProgramScalars(runtime);
        return true;
    }

    public synchronized void releaseProgram(AnimationProgramPlan plan) {
        var runtime = this.programs.remove(plan);
        if (runtime != null) runtime.close();
    }

    synchronized int activeProgramCount() {
        return this.programs.size();
    }

    private void syncActiveSlotPrograms(
            List<HostControllerSlot<?>> slots,
            Map<String, CodedControllerCommand> commands,
            HostActionEvent<HostAnimatable<TEntity>> event) {
        if (this.programExternalWrites) {
            if (!this.activeSlotPrograms.isEmpty()) {
                this.activeSlotPrograms.clear();
            }
            return;
        }
        for (int i = 0, n = slots.size(); i < n; i++) {
            HostControllerSlot<?> slot = slots.get(i);
            String slotName = slot.getName();
            CodedControllerCommand cmd = commands.get(slotName);
            String clipName;
            if (cmd != null && cmd.decision() == CodedPlayDecision.STOP) {
                clipName = "";
            } else if (cmd != null && !cmd.animation().isEmpty()) {
                clipName = cmd.animation();
            } else if (slot.isPlaying()) {
                clipName = slot.getActiveClipName();
            } else {
                clipName = "";
            }
            HostAnimationAssets.ClipSpec clip = clipName.isEmpty() ? null : this.animatable.getAnimation(clipName);
            AnimationProgramPlan plan = clip != null ? clip.programPlan() : null;
            AnimationProgramPlan prev = this.activeSlotPrograms.get(slotName);
            if (prev != null && prev != plan) {
                this.activeSlotPrograms.remove(slotName);
                if (!this.activeSlotPrograms.containsValue(prev)) {
                    releaseProgram(prev);
                }
            }
            if (plan != null) {
                this.activeSlotPrograms.put(slotName, plan);
                runProgram(plan, event);
            }
        }
    }

    private void releaseSlotProgram(String slotName) {
        AnimationProgramPlan prev = this.activeSlotPrograms.remove(slotName);
        if (prev != null && !this.activeSlotPrograms.containsValue(prev)) {
            releaseProgram(prev);
        }
    }

    private void publishProgramScalars(AnimationProgramRuntime runtime) {
        AnimationProgramRuntime.Snapshot snap = runtime.snapshot();
        if (snap == null || snap.variables().isEmpty()) {
            return;
        }
        boolean unknownHookKey = false;
        Map<String, MolangValue> live = this.codedCollection != null ? this.codedCollection.typedVariables() : Map.of();
        for (Map.Entry<String, MolangValue> entry : snap.variables().entrySet()) {
            String key = entry.getKey().toLowerCase(Locale.ROOT);
            if ("roaming".equals(key) || !key.matches("[a-z_][a-z0-9_]*")) {
                continue;
            }
            MolangValue value = entry.getValue();
            if (value == null) {
                continue;
            }
            double num = value.number();
            if (!Double.isFinite(num)) {
                continue;
            }
            this.adhocVariables.put(key, MolangValue.number(num));
            MolangValue existing = live.get(key);
            if (existing == null || Double.compare(existing.number(), num) != 0) {
                this.pendingScalarVars.put(key, num);
                this.pendingScalarSync = true;
            }
            if (this.registeredHookVarNames.add(key)) {
                unknownHookKey = true;
            }
        }
        if (unknownHookKey && this.initialized && this.codedCollection != null) {
            this.codedCollection.typedVariables().forEach((k, v) -> {
                if (!"roaming".equals(k) && !this.pendingScalarVars.containsKey(k)) {
                    double n = v.number();
                    if (Double.isFinite(n)) {
                        this.pendingScalarVars.put(k, n);
                    }
                }
            });
            rebuildRuntimeControllers();
        }
    }

    public synchronized void reset() {
        this.kipfelRuntime = null;
        this.ribbonPhysicsRuntime = null;
        this.programWorld = null;
        this.programExternalWrites = false;
        this.programGeneration++;
        this.programs.values().forEach(AnimationProgramRuntime::close);
        this.programs.clear();
        this.activeSlotPrograms.clear();
        this.pendingExpressions.clear();
        this.extraFunctions.clear();
        this.eventScripts.clear();
        this.adhocVariables.clear();
        this.sharedVariables.clear();
        this.knownCallRequests.clear();
        this.callsPrefetched = false;
        this.hostPhysics.clear();
        this.registeredHookVarNames.clear();
        this.pendingScalarVars.clear();
        this.pendingRoamingSync = false;
        this.lastRoamingRevision = -1;
        this.pendingScalarSync = false;
        this.activeControllerSpecs.clear();
        this.codedCollection = null;
        this.coreClipRuntime = null;
        this.library = null;
        this.skeleton = null;
        this.bindPose = null;
        this.boneIndexByName.clear();
        this.clipDrivenCache.clear();
        this.stateDrivenCache.clear();
        this.diagnosedControllerStates.clear();
        this.reportedZeroWeightStates.clear();
        this.lastZeroWeightWarnStep.clear();
        this.lastPose = null;
        this.previousPose = null;
        this.fromVectors = this.targetVectors = null;
        this.blendRotation = this.blendPosition = this.blendScale = null;
        this.initialized = false;
        this.frameCounter = 0;
        this.stepBudget.reset();
        this.recoveryPolicy.reset();
        this.recoveringCard = false;
        this.frameCost.reset();
        this.lastPreviewWallNanos = -1L;
        this.previewWallOriginNanos = -1L;
        this.previewClock.reset();
        this.lastExecutedAttemptNanos = 0L;
        this.lastEvaluatedCodedStep = -1L;
        this.mirrorClockStarted = false;
        this.mirrorClockLastNanos = 0L;
        this.mirrorClockPhase = 0L;
        this.droppedClockOffsetNanos = 0L;
        this.hasAfterFrameHooks = false;
        this.hasPlayerInitScripts = false;
        this.hasSoundOverrideScripts = false;
        this.cachedDrivenRotationBones.clear();
        this.lastSeekSeconds = -1.0;
        this.lastCoreSampleNanos = -1L;
        this.coreSlotCueCursors.clear();
        this.extraSameTickSoundCursors.clear();
        this.compiledTimelineCueCache.clear();
        this.slotStates.clear();
        this.audioPlayerManager.stopAll();
    }

    private boolean wouldProduceZeroSteps(long nowNanos) {
        if (nowNanos < this.mirrorClockLastNanos) {
            return false;
        }
        long delta = nowNanos - this.mirrorClockLastNanos;
        if (delta >= 1_000_000_000L) {
            return false;
        }
        return delta * 60L + this.mirrorClockPhase < 1_000_000_000L;
    }

    /**
     * Pose for a render frame that executes no 60Hz step: blend between the two most recent stepped
     * poses by how far this frame sits into the current step, instead of freezing on the newest one.
     *
     * <p>Without this the model advances in 60Hz jumps while the camera, entity interpolation and
     * block animation advance at render rate — the "model jitters/shudders while walking, worst on
     * start / turn / jump" report. It costs up to one 60Hz step of pose latency in exchange for
     * motion that is continuous at any frame rate.</p>
     */
    private void writeSubStepPose(ModelScenePose scenePose, long nowNanos) {
        BonePose target = this.lastPose;
        BonePose from = this.previousPose;
        if (!SUB_STEP_POSE_INTERPOLATION
                || target == null
                || from == null
                || from == target
                || !this.mirrorClockStarted
                || nowNanos < this.mirrorClockLastNanos
                || from.boneCount() != target.boneCount()) {
            scenePose.writeBonePose(target);
            return;
        }
        long delta = nowNanos - this.mirrorClockLastNanos;
        if (delta >= 1_000_000_000L) {
            scenePose.writeBonePose(target);
            return;
        }
        double progress = (delta * 60L + this.mirrorClockPhase) / 1_000_000_000.0;
        if (progress >= 0.995) {
            scenePose.writeBonePose(target);
            return;
        }
        if (progress <= 0.005) {
            scenePose.writeBonePose(from);
            return;
        }
        float alpha = (float) progress;
        if (fromVectors == null || fromVectors.source() != from) {
            fromVectors = targetVectors != null && targetVectors.source() == from
                    ? targetVectors : new PoseVectors(from);
        }
        if (targetVectors == null || targetVectors.source() != target) {
            targetVectors = new PoseVectors(target);
        }
        float[] fromRotations = fromVectors.rotation();
        float[] fromTranslations = fromVectors.position();
        float[] fromScales = fromVectors.scale();
        float[] targetRotations = targetVectors.rotation();
        float[] targetTranslations = targetVectors.position();
        float[] targetScales = targetVectors.scale();
        int components = targetRotations.length;
        if (blendRotation == null || blendRotation.length != components) {
            blendRotation = new float[components];
            blendPosition = new float[components];
            blendScale = new float[components];
        }
        float[] rotations = blendRotation;
        float[] translations = blendPosition;
        float[] scales = blendScale;
        for (int offset = 0; offset + 2 < components; offset += 3) {
            float fx = fromRotations[offset], fy = fromRotations[offset + 1], fz = fromRotations[offset + 2];
            float tx = targetRotations[offset], ty = targetRotations[offset + 1], tz = targetRotations[offset + 2];
            if (fx == tx && fy == ty && fz == tz) {
                rotations[offset] = fx;
                rotations[offset + 1] = fy;
                rotations[offset + 2] = fz;
            } else {
                nlerpEuler(fx, fy, fz, tx, ty, tz, alpha, rotations, offset);
            }
        }
        for (int i = 0; i < components; i++) {
            float ft = fromTranslations[i], tt = targetTranslations[i];
            if (ft == tt) {
                translations[i] = ft;
            } else {
                translations[i] = ft + (tt - ft) * alpha;
            }
            float fs = fromScales[i], ts = targetScales[i];
            if (fs == ts) {
                scales[i] = fs;
            } else {
                scales[i] = fs + (ts - fs) * alpha;
            }
        }
        scenePose.writePoseVectors(target, rotations, translations, scales);
    }

    /**
     * Normalised quaternion lerp of one Euler triple (ZYX order), written back as Euler.
     * Mirrors {@code dev.spm.core.scene.PoseRotation.blend} so host-side sub-step interpolation and the
     * core's BEGINNING transition describe the same arc.
     */
    private static void nlerpEuler(float sx0, float sy0, float sz0, float ex0, float ey0, float ez0,
                                   float alpha, float[] result, int offset) {
        if (alpha <= 0.0f) {
            result[offset] = sx0;
            result[offset + 1] = sy0;
            result[offset + 2] = sz0;
            return;
        }
        if (alpha >= 1.0f) {
            result[offset] = ex0;
            result[offset + 1] = ey0;
            result[offset + 2] = ez0;
            return;
        }
        double hxA = sx0 * 0.5, hyA = sy0 * 0.5, hzA = sz0 * 0.5;
        double cxA = Math.cos(hxA), sinxA = Math.sin(hxA);
        double cyA = Math.cos(hyA), sinyA = Math.sin(hyA);
        double czA = Math.cos(hzA), sinzA = Math.sin(hzA);
        double ax = czA * cyA * sinxA - sinzA * sinyA * cxA;
        double ay = czA * sinyA * cxA + sinzA * cyA * sinxA;
        double az = sinzA * cyA * cxA - czA * sinyA * sinxA;
        double aw = czA * cyA * cxA + sinzA * sinyA * sinxA;

        double hxB = ex0 * 0.5, hyB = ey0 * 0.5, hzB = ez0 * 0.5;
        double cxB = Math.cos(hxB), sinxB = Math.sin(hxB);
        double cyB = Math.cos(hyB), sinyB = Math.sin(hyB);
        double czB = Math.cos(hzB), sinzB = Math.sin(hzB);
        double bx = czB * cyB * sinxB - sinzB * sinyB * cxB;
        double by = czB * sinyB * cxB + sinzB * cyB * sinxB;
        double bz = sinzB * cyB * cxB - czB * sinyB * sinxB;
        double bw = czB * cyB * cxB + sinzB * sinyB * sinxB;

        double dot = ax * bx + ay * by + az * bz + aw * bw;
        double sign = dot < 0.0 ? -1.0 : 1.0;
        double x = ax * (1.0 - alpha) + bx * alpha * sign;
        double y = ay * (1.0 - alpha) + by * alpha * sign;
        double z = az * (1.0 - alpha) + bz * alpha * sign;
        double w = aw * (1.0 - alpha) + bw * alpha * sign;
        double norm = Math.sqrt(x * x + y * y + z * z + w * w);
        if (norm < 1.0e-12) {
            result[offset] = sx0;
            result[offset + 1] = sy0;
            result[offset + 2] = sz0;
            return;
        }
        x /= norm;
        y /= norm;
        z /= norm;
        w /= norm;
        result[offset] = (float) Math.atan2(2.0 * (y * z + w * x), 1.0 - 2.0 * (x * x + y * y));
        result[offset + 1] = (float) Math.asin(Math.max(-1.0, Math.min(1.0, 2.0 * (w * y - x * z))));
        result[offset + 2] = (float) Math.atan2(2.0 * (x * y + w * z), 1.0 - 2.0 * (y * y + z * z));
    }

    private void advanceMirrorClock(long nowNanos) {
        if (!this.mirrorClockStarted) {
            this.mirrorClockStarted = true;
            this.mirrorClockLastNanos = nowNanos;
            this.mirrorClockPhase = 0L;
            return;
        }
        if (nowNanos < this.mirrorClockLastNanos) {
            return;
        }
        long delta = nowNanos - this.mirrorClockLastNanos;
        long phaseSum = (delta % 1_000_000_000L) * 60L + this.mirrorClockPhase;
        this.mirrorClockPhase = phaseSum % 1_000_000_000L;
        this.mirrorClockLastNanos = nowNanos;
    }

    private static boolean detectSoundOverrideScripts(Map<String, List<HostMolangScript>> scripts) {
        for (Map.Entry<String, List<HostMolangScript>> entry : scripts.entrySet()) {
            if (entry.getKey().contains("_ctrl_") && entry.getValue() != null && !entry.getValue().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public boolean hasPendingExpressions() {
        return !this.pendingExpressions.isEmpty();
    }

    public boolean isDisabled() {
        return !this.initialized || this.codedCollection == null;
    }

    public int getBoneCount() {
        return this.skeleton != null ? this.skeleton.boneCount() : 0;
    }

    private void collectButtonHookVariableNames() {
        var assignMatcher = java.util.regex.Pattern.compile("(?:v|variable)\\.([a-zA-Z_][a-zA-Z0-9_]*)\\s*=").matcher("");
        var refMatcher = java.util.regex.Pattern.compile("(?:v|variable)\\.([a-zA-Z_][a-zA-Z0-9_]*)").matcher("");
        for (List<HostMolangScript> scripts : this.eventScripts.values()) {
            if (scripts == null) continue;
            for (HostMolangScript script : scripts) {
                if (script != null) {
                    scanHookVarNames(assignMatcher, script.source(), this.registeredHookVarNames);
                }
            }
        }
        var props = this.animatable.resolveModelProperties();
        if (props == null) {
            return;
        }
        var buttons = props.getExtraAnimationButtons();
        if (buttons == null) {
            return;
        }
        for (var btn : buttons.values()) {
            if (btn == null || btn.getConfigForms() == null) {
                continue;
            }
            for (var form : btn.getConfigForms()) {
                if (form == null) {
                    continue;
                }
                // CheckboxConfig / RangeConfig store bare variable names ("v.foo") without '='.
                scanHookVarNames(refMatcher, form.getValue(), this.registeredHookVarNames);
                scanHookVarNames(assignMatcher, form.getWriteProgram(), this.registeredHookVarNames);
                if (form instanceof com.micaftic.morpher.client.gui.custom.configs.RadioConfig radio && radio.getLabels() != null) {
                    for (String expr : radio.getLabels().values()) {
                        scanHookVarNames(assignMatcher, expr, this.registeredHookVarNames);
                    }
                }
            }
        }
    }

    private static void scanHookVarNames(java.util.regex.Matcher matcher, @Nullable String script, Set<String> out) {
        if (script == null || script.isEmpty()) {
            return;
        }
        matcher.reset(script);
        while (matcher.find()) {
            String key = matcher.group(1).toLowerCase(Locale.ROOT);
            if (!"roaming".equals(key) && key.matches("[a-z_][a-z0-9_]*")) {
                out.add(key);
            }
        }
    }

    private static Map<String, Float> snapshotAllRoaming(@Nullable RoamingStruct struct) {
        if (struct == null) {
            return Map.of();
        }
        Map<String, Float> out = new LinkedHashMap<>();
        struct.forEachVar(name -> {
            if (!name.isBlank() && name.length() <= RoamingStruct.MAX_VAR_NAME_LENGTH) {
                float value = struct.getFloat(name);
                if (Float.isFinite(value)) {
                    out.put(name, value);
                }
            }
        });
        return out.isEmpty() ? Map.of() : out;
    }

    private Map<MolangHooks.Phase, List<MolangValue>> buildHookArguments(
            boolean isFirstCodedEval,
            boolean deferRoamingSyncForInit) {
        if (!this.pendingRoamingSync && !this.pendingScalarSync) {
            return Map.of();
        }
        MolangValue roamingVal = this.adhocVariables.get("roaming");
        boolean syncRoaming = !deferRoamingSyncForInit && this.pendingRoamingSync && roamingVal != null;
        boolean syncScalar = this.pendingScalarSync && !this.pendingScalarVars.isEmpty();
        if (!syncRoaming && !syncScalar) {
            return Map.of();
        }
        MolangValue scalarStruct = MolangValue.missing();
        if (syncScalar) {
            Map<String, MolangValue> fields = new LinkedHashMap<>();
            this.pendingScalarVars.forEach((k, v) -> fields.put(k, MolangValue.number(v)));
            scalarStruct = fields.isEmpty() ? MolangValue.missing() : new MolangValue.StructValue(fields);
        }
        List<MolangValue> args = List.of(
                MolangValue.number(syncRoaming ? 1.0 : 0.0),
                syncRoaming ? roamingVal : MolangValue.missing(),
                MolangValue.number(syncScalar && scalarStruct != MolangValue.missing() ? 1.0 : 0.0),
                scalarStruct);
        if (isFirstCodedEval && !this.hasPlayerInitScripts) {
            // No player_init scripts: seed v.roaming and scalar overrides once during INITIALIZE
            // without running syncProgram a second time in BEFORE_STEP on step 0.
            return Map.of(MolangHooks.Phase.INITIALIZE, args);
        }
        // When player_init exists on step 0, INITIALIZE runs player_init first so defaults are
        // established, and BEFORE_STEP overlays scalar overrides (null-coalescing) while restored
        // v.roaming.* entries are merged via initRoamingOverlay without wiping untouched defaults.
        return Map.of(MolangHooks.Phase.BEFORE_STEP, args);
    }

    private static Map<String, MolangProgram> toCorePrograms(Map<String, HostMolangScript> scripts) {
        if (scripts == null || scripts.isEmpty()) {
            return Map.of();
        }
        Map<String, MolangProgram> out = new LinkedHashMap<>(scripts.size());
        scripts.forEach((k, v) -> {
            if (v != null && v.coreProgram() != null) {
                out.put(k, v.coreProgram());
            }
        });
        return out;
    }

    private static MolangHooks buildHooks(Map<String, List<HostMolangScript>> events, Set<String> hookVarNames) {
        StringBuilder syncSrc = new StringBuilder("args[0]?{v.roaming=args[1];}:0;");
        if (hookVarNames != null && !hookVarNames.isEmpty()) {
            syncSrc.append("args[2]?{");
            for (String key : hookVarNames) {
                syncSrc.append("v.").append(key).append("=args[3].").append(key).append("??v.").append(key).append(';');
            }
            syncSrc.append("}:0;");
        }
        MolangProgram syncProgram = MolangProgram.compile(syncSrc.toString());

        List<MolangProgram> initList = new ArrayList<>();
        initList.add(syncProgram);
        if (events != null) {
            initList.addAll(toProgramList(events.get("player_init")));
        }
        List<MolangProgram> updateList = new ArrayList<>();
        updateList.add(syncProgram);
        if (events != null) {
            updateList.addAll(toProgramList(events.get("player_update")));
        }
        return new MolangHooks(
                initList,
                updateList,
                List.of(),
                List.of(),
                events != null ? toProgramList(events.get("defer")) : List.of(),
                events != null ? toProgramList(events.get("sync")) : List.of());
    }

    private static List<MolangProgram> toProgramList(@Nullable List<HostMolangScript> scripts) {
        if (scripts == null || scripts.isEmpty()) {
            return List.of();
        }
        List<MolangProgram> out = new ArrayList<>(scripts.size());
        for (HostMolangScript s : scripts) {
            if (s != null && s.coreProgram() != null) {
                out.add(s.coreProgram());
            }
        }
        return out;
    }

    public record OrderedJsonLayer(
            int slotIndex,
            String slotName,
            PoseFrame frame,
            int @Nullable [] drivenRotIndices,
            int @Nullable [] drivenPosIndices,
            int @Nullable [] drivenScaleIndices) {
        public OrderedJsonLayer(int slotIndex, String slotName, PoseFrame frame) {
            this(slotIndex, slotName, frame, null, null, null);
        }
    }

    /**
     * 「某个 controller 的某个 state，所有 blend 权重都求值为 0」的可见性。
     *
     * <p>背景：YSM 控制器里常见「整个状态只挂 Molang 条件、没有无条件条目」的写法，例如
     * Aly-Deepseek 的 {@code 奔跑} 只有 {@code 奔跑 ← v.roaming.run==0} 与
     * {@code 奔跑-飞 ← v.roaming.run==1}。核心对权重 0 的处理是「这一条不参与采样」，于是整个状态
     * 一条骨骼都不产出 —— 视觉上就是「跑步动作消失」，而 SPM 过去对此<b>没有任何日志</b>，
     * 只能靠肉眼发现。这里在状态<b>进入时</b>求值一次该状态的权重：全 0 就打一条 WARN，
     * 带上 controller/state 名、各条权重、权重源码以及 {@code v.roaming} 的前 16 个数值
     * （就是模型 GUI「整体设置」写进去的配置变量，直接能看出是哪个开关没落在作者预期的取值上）。</p>
     *
     * <p>去重与代价：只在状态发生切换时求值（不是每帧每状态），每个 controller+state 只报一次；
     * 切到别的状态会清掉该 slot 的「已报」标记（切换状态即重置），同时用
     * {@link #ZERO_WEIGHT_WARN_COOLDOWN_STEPS} 给每个 slot 兜一个 40 步的冷却，
     * 避免两个全 0 状态来回抖时把日志刷爆。</p>
     */
    private void diagnoseZeroWeightState(
            HostControllerSlot<?> slot,
            HostActionEvent<?> event,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            long step) {
        ControllerSpec spec = this.activeControllerSpecs.get(slot.getName());
        if (spec == null) {
            return;
        }
        String stateName = slot.getActiveClipName();
        if (stateName == null || stateName.isEmpty()) {
            return;
        }
        if (stateName.equals(this.diagnosedControllerStates.get(slot.getName()))) {
            return;
        }
        this.diagnosedControllerStates.put(slot.getName(), stateName);
        // 切换状态 = 重置该 slot 的「已报」标记。
        String slotPrefix = slot.getName() + '\u0000';
        this.reportedZeroWeightStates.removeIf(key -> key.startsWith(slotPrefix));
        HostAnimationAssets.ControllerStateSpec state = spec.states().get(stateName);
        if (state == null || state.animations().isEmpty()) {
            return;
        }
        for (HostAnimationAssets.BlendEntry entry : state.animations()) {
            if (entry.weight() == null) {
                // 无条件条目（空条件）权重恒为 1，这个状态不可能整段空白。
                return;
            }
        }
        String stateKey = slotPrefix + stateName;
        if (this.reportedZeroWeightStates.contains(stateKey)) {
            return;
        }
        Long lastWarnStep = this.lastZeroWeightWarnStep.get(slot.getName());
        if (lastWarnStep != null && step - lastWarnStep < ZERO_WEIGHT_WARN_COOLDOWN_STEPS) {
            return;
        }
        MolangContext context;
        try {
            context = buildDirectContext(event, sampledCalls);
        } catch (RuntimeException failure) {
            return;
        }
        StringBuilder weights = new StringBuilder();
        StringBuilder sources = new StringBuilder();
        boolean allZero = true;
        int described = 0;
        for (HostAnimationAssets.BlendEntry entry : state.animations()) {
            double weight = entry.weight().evaluate(context);
            if (weight > 0.0d) {
                allZero = false;
            }
            if (described < ZERO_WEIGHT_WARN_MAX_ENTRIES) {
                if (described > 0) {
                    weights.append(", ");
                    sources.append(" | ");
                }
                weights.append(entry.animationName()).append('=').append(weight);
                sources.append(entry.weight().source());
                described++;
            }
        }
        if (!allZero) {
            return;
        }
        this.reportedZeroWeightStates.add(stateKey);
        this.lastZeroWeightWarnStep.put(slot.getName(), step);
        YesSteveModel.LOGGER.warn(
                "[SM-ANIM] Controller '{}' state '{}' produced an empty pose: every blend weight evaluated to 0 "
                        + "({}); weight sources: {}; v.roaming={}",
                slot.getName(), stateName, weights, sources,
                this.roamingStruct != null ? this.roamingStruct.snapshotNumbers(16) : Map.of());
    }

    private @Nullable ClipDrivenCache resolveStateDrivenCache(String slotName, String stateOrClipName) {
        if (this.library == null || stateOrClipName == null || stateOrClipName.isEmpty()) {
            return null;
        }
        ControllerSpec spec = this.activeControllerSpecs.get(slotName);
        if (spec != null) {
            HostAnimationAssets.ControllerStateSpec state = spec.states().get(stateOrClipName);
            if (state != null) {
                String cacheKey = slotName + '\0' + stateOrClipName;
                ClipDrivenCache cached = this.stateDrivenCache.get(cacheKey);
                if (cached != null) {
                    return cached;
                }
                List<HostAnimationAssets.BlendEntry> anims = state.animations();
                if (anims.isEmpty()) {
                    ClipDrivenCache empty = new ClipDrivenCache(new int[0], new int[0], new int[0], Set.of());
                    this.stateDrivenCache.put(cacheKey, empty);
                    return empty;
                }
                if (anims.size() == 1) {
                    ClipDrivenCache single = resolveClipDrivenCache(anims.getFirst().animationName());
                    ClipDrivenCache result = single != null
                            ? single
                            : new ClipDrivenCache(new int[0], new int[0], new int[0], Set.of());
                    this.stateDrivenCache.put(cacheKey, result);
                    return result;
                }
                Set<String> rotBones = new LinkedHashSet<>();
                Set<String> posBones = new LinkedHashSet<>();
                Set<String> scaleBones = new LinkedHashSet<>();
                for (HostAnimationAssets.BlendEntry entry : anims) {
                    String clipName = entry.animationName();
                    if (clipName == null) {
                        continue;
                    }
                    if (this.coreClipRuntime != null && this.coreClipRuntime.contains(clipName)) {
                        for (String bone : this.skeleton.names()) {
                            if (this.coreClipRuntime.drivesBoneRotation(clipName, bone)) {
                                rotBones.add(bone);
                            }
                            if (this.coreClipRuntime.drivesBone(clipName, bone)) {
                                posBones.add(bone);
                                scaleBones.add(bone);
                            }
                        }
                    } else if (this.library.hasClip(clipName)) {
                        PoseAnimationLibrary.ClipSummary summary = this.library.clipSummary(clipName);
                        rotBones.addAll(summary.rotationBones());
                        posBones.addAll(summary.positionBones());
                        scaleBones.addAll(summary.scaleBones());
                    }
                }
                ClipDrivenCache built = new ClipDrivenCache(
                        resolveBoneIndexArray(rotBones, this.boneIndexByName),
                        resolveBoneIndexArray(posBones, this.boneIndexByName),
                        resolveBoneIndexArray(scaleBones, this.boneIndexByName),
                        Set.copyOf(rotBones));
                this.stateDrivenCache.put(cacheKey, built);
                return built;
            }
        }
        return resolveClipDrivenCache(stateOrClipName);
    }

    private @Nullable ClipDrivenCache resolveClipDrivenCache(String clipName) {
        if (this.library == null || clipName == null || clipName.isEmpty()) {
            return null;
        }
        ClipDrivenCache cached = this.clipDrivenCache.get(clipName);
        if (cached != null) {
            return cached;
        }
        if (this.coreClipRuntime != null && this.coreClipRuntime.contains(clipName)) {
            Set<String> rotBones = new LinkedHashSet<>();
            Set<String> drivenBones = new LinkedHashSet<>();
            for (String bone : this.skeleton.names()) {
                if (this.coreClipRuntime.drivesBoneRotation(clipName, bone)) {
                    rotBones.add(bone);
                }
                if (this.coreClipRuntime.drivesBone(clipName, bone)) {
                    drivenBones.add(bone);
                }
            }
            ClipDrivenCache built = new ClipDrivenCache(
                    resolveBoneIndexArray(rotBones, this.boneIndexByName),
                    resolveBoneIndexArray(drivenBones, this.boneIndexByName),
                    resolveBoneIndexArray(drivenBones, this.boneIndexByName),
                    Set.copyOf(rotBones));
            this.clipDrivenCache.put(clipName, built);
            return built;
        }
        if (!this.library.hasClip(clipName)) {
            return null;
        }
        PoseAnimationLibrary.ClipSummary summary = this.library.clipSummary(clipName);
        ClipDrivenCache built = new ClipDrivenCache(
                resolveBoneIndexArray(summary.rotationBones(), this.boneIndexByName),
                resolveBoneIndexArray(summary.positionBones(), this.boneIndexByName),
                resolveBoneIndexArray(summary.scaleBones(), this.boneIndexByName),
                summary.rotationBones());
        this.clipDrivenCache.put(clipName, built);
        return built;
    }

    private static int[] resolveBoneIndexArray(Set<String> bones, Map<String, Integer> boneIndexByName) {
        if (bones == null || bones.isEmpty()) {
            return new int[0];
        }
        int[] raw = new int[bones.size()];
        int count = 0;
        for (String boneName : bones) {
            Integer idx = boneIndexByName.get(boneName);
            if (idx != null && idx >= 0) {
                raw[count++] = idx;
            }
        }
        return count == raw.length ? raw : java.util.Arrays.copyOf(raw, count);
    }

    private static boolean @Nullable [] toDrivenMask(int @Nullable [] indices, int boneCount) {
        if (indices == null || indices.length == 0 || boneCount <= 0) {
            return null;
        }
        boolean[] mask = new boolean[boneCount];
        for (int idx : indices) {
            if (idx >= 0 && idx < boneCount) {
                mask[idx] = true;
            }
        }
        return mask;
    }

    /**
     * Composites JSON controller layers in exact controller registration order against the combined coded pose.
     * Each bone channel (rotation / position / scale) is overwritten by a JSON layer only if that JSON layer's
     * slot index is strictly higher than the highest coded slot that drove that bone channel (from clip track
     * summaries, with non-bind fallback). When a layer carries explicit driven bone indices for its active state,
     * channels whose evaluated value happens to equal the bind pose (e.g. {@code Wing.scale = [1,1,1]} or
     * {@code LeftLeg.pos = [0,0,0]}) are preserved rather than silently dropped.
     */
    private BonePose applyCoreClipPosesAndCues(
            BonePose basePose,
            List<HostControllerSlot<?>> slots,
            Map<String, CodedControllerSnapshot> snapByName,
            long nowNanos,
            boolean advancedStep,
            HostActionEvent<?> event,
            ModelScenePose scenePose,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            HostMolangBindings.FrameCallCache callCache) {
        double deltaSeconds = this.lastCoreSampleNanos > 0L
                ? Math.max(1.0 / 1000.0, Math.min(0.25, (nowNanos - this.lastCoreSampleNanos) / 1_000_000_000.0))
                : (1.0 / 60.0);
        if (advancedStep) {
            this.lastCoreSampleNanos = nowNanos;
        }
        float[] rot = null;
        float[] pos = null;
        float[] scale = null;
        float[] bindRot = this.bindPose.rotations();
        float[] bindPos = this.bindPose.translations();
        float[] bindScale = this.bindPose.scales();
        int boneCount = basePose.boneCount();
        for (int i = 0, n = slots.size(); i < n; i++) {
            HostControllerSlot<?> slot = slots.get(i);
            String slotName = slot.getName();
            CodedControllerSnapshot snap = snapByName.get(slotName);
            if (snap == null || !snap.contributing() || snap.selectedClip().isEmpty()) {
                if (advancedStep) {
                    this.coreSlotCueCursors.remove(slotName);
                }
                continue;
            }
            String clipName = snap.selectedClip();
            if (!this.coreClipRuntime.contains(clipName)) {
                if (advancedStep) {
                    this.coreSlotCueCursors.remove(slotName);
                }
                continue;
            }
            BonePose corePose = this.coreClipRuntime.sample(clipName, snap.animationTimeSeconds(), deltaSeconds, this.bindPose);
            if (rot == null) {
                rot = basePose.rotations().clone();
                pos = basePose.translations().clone();
                scale = basePose.scales().clone();
            }
            float[] coreRot = corePose.rotations();
            float[] corePos = corePose.translations();
            float[] coreScale = corePose.scales();
            boolean additive = slot.isAdditive();
            boolean explicitBones = this.coreClipRuntime.hasAuthoredDrivenBones(clipName);
            int limit = Math.min(boneCount, corePose.boneCount());
            for (int boneIdx = 0; boneIdx < limit; boneIdx++) {
                if (explicitBones && !this.coreClipRuntime.drivesBoneIndex(clipName, boneIdx)) {
                    continue;
                }
                int o = boneIdx * 3;
                if (additive) {
                    for (int axis = 0; axis < 3; axis++) {
                        rot[o + axis] += (coreRot[o + axis] - bindRot[o + axis]);
                        pos[o + axis] += (corePos[o + axis] - bindPos[o + axis]);
                        float bScale = bindScale[o + axis];
                        if (Math.abs(bScale) > 1.0e-6f) {
                            scale[o + axis] *= (coreScale[o + axis] / bScale);
                        }
                    }
                } else {
                    rot[o] = coreRot[o];
                    rot[o + 1] = coreRot[o + 1];
                    rot[o + 2] = coreRot[o + 2];
                    pos[o] = corePos[o];
                    pos[o + 1] = corePos[o + 1];
                    pos[o + 2] = corePos[o + 2];
                    scale[o] = coreScale[o];
                    scale[o + 1] = coreScale[o + 1];
                    scale[o + 2] = coreScale[o + 2];
                }
            }
            if (advancedStep) {
                dispatchCoreSlotCues(slotName, clipName, snap.animationTimeSeconds(), event, scenePose, sampledCalls, callCache);
            }
        }
        if (rot == null) {
            return basePose;
        }
        return new BonePose(rot, pos, scale, basePose.ownHidden(), basePose.childrenHidden(), basePose.glow(), basePose.colorsRgba());
    }

    private void dispatchCoreSlotCues(
            String slotName,
            String clipName,
            double currTime,
            HostActionEvent<?> event,
            ModelScenePose scenePose,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            HostMolangBindings.FrameCallCache callCache) {
        if (!Double.isFinite(currTime) || currTime < 0.0) {
            return;
        }
        CoreSlotCueCursor prev = this.coreSlotCueCursors.get(slotName);
        this.coreSlotCueCursors.put(slotName, new CoreSlotCueCursor(clipName, currTime));
        List<dev.spm.core.format.bbmodel.BbmodelAnimationSource.EventCue> fired;
        if (prev == null || !clipName.equals(prev.clipName())) {
            fired = this.coreClipRuntime.cues(clipName, 0.0, currTime);
        } else if (currTime > prev.lastTimeSeconds()) {
            fired = this.coreClipRuntime.cues(clipName, prev.lastTimeSeconds() + 1.0e-6, currTime);
        } else if (currTime < prev.lastTimeSeconds()) {
            double length = Math.max(0.0, this.coreClipRuntime.clipLengthSeconds(clipName));
            List<dev.spm.core.format.bbmodel.BbmodelAnimationSource.EventCue> tail = length > prev.lastTimeSeconds()
                    ? this.coreClipRuntime.cues(clipName, prev.lastTimeSeconds() + 1.0e-6, length)
                    : List.of();
            List<dev.spm.core.format.bbmodel.BbmodelAnimationSource.EventCue> head =
                    this.coreClipRuntime.cues(clipName, 0.0, currTime);
            if (tail.isEmpty()) {
                fired = head;
            } else if (head.isEmpty()) {
                fired = tail;
            } else {
                List<dev.spm.core.format.bbmodel.BbmodelAnimationSource.EventCue> merged = new ArrayList<>(tail.size() + head.size());
                merged.addAll(tail);
                merged.addAll(head);
                fired = merged;
            }
        } else {
            return;
        }
        if (fired.isEmpty()) {
            return;
        }
        Entity entity = this.animatable.getEntity();
        Minecraft mc = Minecraft.getInstance();
        long particleKey = com.micaftic.morpher.client.animation.particle.AnimationParticleQueue.sampleKey(
                event.getTickCount(), event.getFrameTime());
        for (var cue : fired) {
            switch (cue.kind()) {
                case SOUND -> {
                    if (cue.name() != null && !cue.name().isBlank()) {
                        this.audioPlayerManager.playSound(this.animatable, 0, cue.name(), false, null);
                    }
                }
                case PARTICLE -> {
                    if (this.animatable instanceof com.micaftic.morpher.client.entity.PlayerPreviewEntity) {
                        continue;
                    }
                    cue.preEffectScriptText().ifPresent(scriptText -> evaluateCueTimelineScript(
                            scriptText, event, sampledCalls, callCache));
                    String locator = cue.locatorName().orElse("");
                    String effectName = cue.name();
                    if (effectName != null && !effectName.isBlank() && !locator.isEmpty() && entity != null) {
                        poseEnqueueParticle(scenePose, particleKey, locator, entity, effectName, mc);
                    }
                }
                case TIMELINE -> {
                    String scriptText = cue.preEffectScriptText().filter(s -> !s.isBlank()).orElse(cue.name());
                    evaluateCueTimelineScript(scriptText, event, sampledCalls, callCache);
                }
            }
        }
    }

    private static void poseEnqueueParticle(
            ModelScenePose scenePose,
            long particleKey,
            String locator,
            Entity entity,
            String effectName,
            Minecraft mc) {
        scenePose.animationParticles.enqueue(particleKey, locator, offset -> {
            org.joml.Vector3d posVec = new org.joml.Vector3d(offset.x, offset.y, offset.z);
            mc.execute(() -> {
                try {
                    com.micaftic.morpher.util.ParticleEffectUtil.spawnAnimationParticle(
                            entity, effectName, posVec, entity.getRandom());
                } catch (Exception ignored) {
                }
            });
        });
    }

    private void evaluateCueTimelineScript(
            @Nullable String scriptText,
            HostActionEvent<?> event,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            HostMolangBindings.FrameCallCache callCache) {
        if (scriptText == null || scriptText.isBlank()) {
            return;
        }
        HostMolangScript script = this.compiledTimelineCueCache.computeIfAbsent(
                scriptText, key -> HostMolangRegistry.parseExpression(key, false));
        if (!script.parsedSuccessfully()) {
            return;
        }
        Map<String, MolangValue> beforeVars = snapshotHostAndCoreVariables();
        Map<String, MolangValue> afterVars = new LinkedHashMap<>();
        evaluateScriptWithRetry(script, event, sampledCalls, callCache, afterVars);
        recordVariableMutations(beforeVars, afterVars, false, true);
    }

    private void dispatchExtraSameTickSounds(
            List<HostControllerSlot<?>> slots,
            Map<String, CodedControllerSnapshot> snapByName) {
        for (int i = 0, n = slots.size(); i < n; i++) {
            HostControllerSlot<?> slot = slots.get(i);
            String slotName = slot.getName();
            CodedControllerSnapshot snap = snapByName.get(slotName);
            if (snap == null || !snap.contributing() || snap.selectedClip().isEmpty()) {
                this.extraSameTickSoundCursors.remove(slotName);
                continue;
            }
            String clipName = snap.selectedClip();
            if (this.coreClipRuntime != null && this.coreClipRuntime.contains(clipName)) {
                this.extraSameTickSoundCursors.remove(slotName);
                continue;
            }
            HostAnimationAssets.ClipSpec clip = this.animatable.getAnimation(clipName);
            if (clip == null) {
                continue;
            }
            List<com.micaftic.morpher.resource.pojo.RawYsmModel.RawSoundEffect> extras = clip.extraSameTickSounds();
            if (extras.isEmpty()) {
                this.extraSameTickSoundCursors.remove(slotName);
                continue;
            }
            double currTime = snap.animationTimeSeconds();
            if (!Double.isFinite(currTime) || currTime < 0.0) {
                continue;
            }
            CoreSlotCueCursor prev = this.extraSameTickSoundCursors.get(slotName);
            this.extraSameTickSoundCursors.put(slotName, new CoreSlotCueCursor(clipName, currTime));
            double length = Math.max(0.0, clip.lengthSeconds());
            boolean initialStart = prev == null || !clipName.equals(prev.clipName());
            double prevTime = initialStart ? -1.0e-6 : prev.lastTimeSeconds();
            boolean wrapped = !initialStart && currTime < prevTime;
            for (com.micaftic.morpher.resource.pojo.RawYsmModel.RawSoundEffect sfx : extras) {
                double t = sfx.timestamp;
                boolean hit = wrapped
                        ? ((t > prevTime && t <= length) || (t >= 0.0 && t <= currTime))
                        : (t > prevTime && t <= currTime);
                if (hit) {
                    this.audioPlayerManager.playSound(this.animatable, 0, sfx.effectName, false, null);
                }
            }
        }
    }

    public static BonePose compositeOrderedJsonPoses(
            BonePose codedPose,
            BonePose bind,
            List<OrderedJsonLayer> orderedLayers,
            int[] maxCodedRotSlot,
            int[] maxCodedPosSlot,
            int[] maxCodedScaleSlot,
            int fallbackCodedSlot) {
        float[] rot = codedPose.rotations();
        float[] pos = codedPose.translations();
        float[] scale = codedPose.scales();
        float[] br = bind.rotations();
        float[] bp = bind.translations();
        float[] bs = bind.scales();
        int boneCount = Math.min(rot.length, br.length) / 3;

        int[] effRotSlot = new int[boneCount];
        int[] effPosSlot = new int[boneCount];
        int[] effScaleSlot = new int[boneCount];
        for (int b = 0; b < boneCount; b++) {
            int i = b * 3;
            int rSlot = b < maxCodedRotSlot.length ? maxCodedRotSlot[b] : -1;
            int pSlot = b < maxCodedPosSlot.length ? maxCodedPosSlot[b] : -1;
            int sSlot = b < maxCodedScaleSlot.length ? maxCodedScaleSlot[b] : -1;
            if (rSlot < 0 && fallbackCodedSlot >= 0 && (rot[i] != br[i] || rot[i + 1] != br[i + 1] || rot[i + 2] != br[i + 2])) {
                rSlot = fallbackCodedSlot;
            }
            if (pSlot < 0 && fallbackCodedSlot >= 0 && (pos[i] != bp[i] || pos[i + 1] != bp[i + 1] || pos[i + 2] != bp[i + 2])) {
                pSlot = fallbackCodedSlot;
            }
            if (sSlot < 0 && fallbackCodedSlot >= 0 && (scale[i] != bs[i] || scale[i + 1] != bs[i + 1] || scale[i + 2] != bs[i + 2])) {
                sSlot = fallbackCodedSlot;
            }
            effRotSlot[b] = rSlot;
            effPosSlot[b] = pSlot;
            effScaleSlot[b] = sSlot;
        }

        for (OrderedJsonLayer layer : orderedLayers) {
            int layerSlot = layer.slotIndex();
            BonePose op = layer.frame().pose();
            float[] or = op.rotations();
            float[] oPos = op.translations();
            float[] os = op.scales();
            int count = Math.min(boneCount, or.length / 3);
            boolean[] drivenRot = toDrivenMask(layer.drivenRotIndices(), count);
            boolean[] drivenPos = toDrivenMask(layer.drivenPosIndices(), count);
            boolean[] drivenScale = toDrivenMask(layer.drivenScaleIndices(), count);
            for (int b = 0; b < count; b++) {
                int i = b * 3;
                if (layerSlot > effRotSlot[b]
                        && ((drivenRot != null && drivenRot[b])
                        || or[i] != br[i] || or[i + 1] != br[i + 1] || or[i + 2] != br[i + 2])) {
                    rot[i] = or[i];
                    rot[i + 1] = or[i + 1];
                    rot[i + 2] = or[i + 2];
                    effRotSlot[b] = layerSlot;
                }
                if (layerSlot > effPosSlot[b]
                        && ((drivenPos != null && drivenPos[b])
                        || oPos[i] != bp[i] || oPos[i + 1] != bp[i + 1] || oPos[i + 2] != bp[i + 2])) {
                    pos[i] = oPos[i];
                    pos[i + 1] = oPos[i + 1];
                    pos[i + 2] = oPos[i + 2];
                    effPosSlot[b] = layerSlot;
                }
                if (layerSlot > effScaleSlot[b]
                        && ((drivenScale != null && drivenScale[b])
                        || os[i] != bs[i] || os[i + 1] != bs[i + 1] || os[i + 2] != bs[i + 2])) {
                    scale[i] = os[i];
                    scale[i + 1] = os[i + 1];
                    scale[i + 2] = os[i + 2];
                    effScaleSlot[b] = layerSlot;
                }
            }
        }
        return new BonePose(rot, pos, scale, codedPose.ownHidden(), codedPose.childrenHidden(), codedPose.glow(), codedPose.colorsRgba());
    }

    public static boolean isPreLayerJsonController(String slotName) {
        if (slotName == null || slotName.isEmpty()) {
            return false;
        }
        return slotName.contains(".pre_parallel_")
                || slotName.endsWith(".pre_main")
                || slotName.endsWith(".post_main")
                || slotName.endsWith(".pre_hold")
                || slotName.startsWith("pre_parallel_");
    }

    public static BonePose compositeJsonPoses(
            BonePose codedPose,
            BonePose bind,
            Iterable<PoseFrame> preLayers,
            Iterable<PoseFrame> postLayers) {
        float[] rot = codedPose.rotations();
        float[] pos = codedPose.translations();
        float[] scale = codedPose.scales();
        float[] br = bind.rotations();
        float[] bp = bind.translations();
        float[] bs = bind.scales();
        int boneCount = Math.min(rot.length, br.length) / 3;

        // 1. Pre-layers underlay: only populate bones that coded controllers left at bind pose.
        // Operate per 3-axis vector group so Euler axes are never torn between two layers.
        boolean[] codedRotActive = null;
        boolean[] codedPosActive = null;
        boolean[] codedScaleActive = null;
        for (PoseFrame pf : preLayers) {
            if (codedRotActive == null) {
                codedRotActive = new boolean[boneCount];
                codedPosActive = new boolean[boneCount];
                codedScaleActive = new boolean[boneCount];
                for (int b = 0; b < boneCount; b++) {
                    int i = b * 3;
                    codedRotActive[b] = rot[i] != br[i] || rot[i + 1] != br[i + 1] || rot[i + 2] != br[i + 2];
                    codedPosActive[b] = pos[i] != bp[i] || pos[i + 1] != bp[i + 1] || pos[i + 2] != bp[i + 2];
                    codedScaleActive[b] = scale[i] != bs[i] || scale[i + 1] != bs[i + 1] || scale[i + 2] != bs[i + 2];
                }
            }
            BonePose op = pf.pose();
            float[] or = op.rotations();
            float[] oPos = op.translations();
            float[] os = op.scales();
            int count = Math.min(boneCount, or.length / 3);
            for (int b = 0; b < count; b++) {
                int i = b * 3;
                if (!codedRotActive[b] && (or[i] != br[i] || or[i + 1] != br[i + 1] || or[i + 2] != br[i + 2])) {
                    rot[i] = or[i];
                    rot[i + 1] = or[i + 1];
                    rot[i + 2] = or[i + 2];
                }
                if (!codedPosActive[b] && (oPos[i] != bp[i] || oPos[i + 1] != bp[i + 1] || oPos[i + 2] != bp[i + 2])) {
                    pos[i] = oPos[i];
                    pos[i + 1] = oPos[i + 1];
                    pos[i + 2] = oPos[i + 2];
                }
                if (!codedScaleActive[b] && (os[i] != bs[i] || os[i + 1] != bs[i + 1] || os[i + 2] != bs[i + 2])) {
                    scale[i] = os[i];
                    scale[i + 1] = os[i + 1];
                    scale[i + 2] = os[i + 2];
                }
            }
        }

        // 2. Post-layers overlay: override per 3-axis vector group whenever the post-layer moved a bone.
        for (PoseFrame pf : postLayers) {
            BonePose op = pf.pose();
            float[] or = op.rotations();
            float[] oPos = op.translations();
            float[] os = op.scales();
            int count = Math.min(boneCount, or.length / 3);
            for (int b = 0; b < count; b++) {
                int i = b * 3;
                if (or[i] != br[i] || or[i + 1] != br[i + 1] || or[i + 2] != br[i + 2]) {
                    rot[i] = or[i];
                    rot[i + 1] = or[i + 1];
                    rot[i + 2] = or[i + 2];
                }
                if (oPos[i] != bp[i] || oPos[i + 1] != bp[i + 1] || oPos[i + 2] != bp[i + 2]) {
                    pos[i] = oPos[i];
                    pos[i + 1] = oPos[i + 1];
                    pos[i + 2] = oPos[i + 2];
                }
                if (os[i] != bs[i] || os[i + 1] != bs[i + 1] || os[i + 2] != bs[i + 2]) {
                    scale[i] = os[i];
                    scale[i + 1] = os[i + 1];
                    scale[i + 2] = os[i + 2];
                }
            }
        }
        return new BonePose(rot, pos, scale, codedPose.ownHidden(), codedPose.childrenHidden(), codedPose.glow(), codedPose.colorsRgba());
    }

    private static void reportFailure(String controllerName, Throwable failure) {
        String key = controllerName + "|" + failure.getClass().getName() + "|" + failure.getMessage();
        if (REPORTED_FAILURES.add(key)) {
            YesSteveModel.LOGGER.warn("[SM-ANIM] Animation controller '{}' failed; keeping last valid pose", controllerName, failure);
        }
    }
}
