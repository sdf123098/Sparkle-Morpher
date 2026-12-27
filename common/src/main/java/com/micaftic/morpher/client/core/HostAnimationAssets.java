package com.micaftic.morpher.client.core;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.audio.AudioTrackData;
import com.micaftic.morpher.client.animation.molang.AnimationProgramPlan;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.client.texture.OuterFileTexture;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import com.micaftic.morpher.core.config.ConfigPolicies;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.Skeleton;
import dev.spm.core.scene.AnimationDecodeLimits;
import dev.spm.core.scene.CodedLoopMode;
import dev.spm.core.scene.MolangException;
import dev.spm.core.scene.PoseAnimationLibrary;
import dev.spm.core.scene.PoseControllerDefinition;
import dev.spm.core.scene.ScriptBudget;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.UnaryOperator;

/**
 * Host animation, controller, and extra-resource specifications backed directly by
 * {@link RawYsmModel} and {@code spm-core}'s {@link PoseAnimationLibrary} /
 * {@link PoseControllerDefinition}.
 */
public final class HostAnimationAssets {

    private static final int COMPILE_BUDGET_STEPS = 8_000_000;
    private static final int COMPILE_BUDGET_DEPTH = 128;
    private static final String PARTICLE_PREFIX = "ysm.animation_particle(";

    private HostAnimationAssets() {
    }

    public record BlendEntry(String animationName, @Nullable HostMolangScript weight) {
    }

    public record TransitionEntry(String targetState, HostMolangScript condition) {
    }

    public static final class ClipSpec {
        private final String name;
        private final RawYsmModel.RawAnimation raw;
        private final List<HostMolangScript> programExpressions;
        private @Nullable String sourceKey;
        private boolean fromPrimaryAssembly;
        private boolean stableKipfelAttachments;
        private @Nullable AnimationProgramPlan programPlan;
        /**
         * 内核实测的动画能力（bbmodel/Figura 导入时由 {@code CoreModelImporter} 挂上）。
         * 「有没有 timeline / 有没有 sound cue」这两个问题优先问它；{@code null} 表示这条 clip
         * 不是内核导入产物（YSM 原生 / 内建预设 / 测试夹具），只能沿用 {@code raw} 里的数据。
         */
        private @Nullable AnimationCapabilityProfile capabilities;
        /** C6 single-source Core clip runtime (when present, {@link #raw} holds metadata only). */
        private @Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime coreRuntime;
        private @Nullable List<RawYsmModel.RawSoundEffect> extraSameTickSoundsCache;

        private final int timelineStart;
        private final int timelineEnd;

        public int timelineStart() { return timelineStart; }
        public int timelineEnd() { return timelineEnd; }

        public ClipSpec(String name, RawYsmModel.RawAnimation raw, List<HostMolangScript> expressions,
                        @Nullable String key, boolean primary, boolean stable) {
            this(name, raw, expressions, key, primary, stable, 0, 0);
        }

        public ClipSpec(
                String name,
                RawYsmModel.RawAnimation raw,
                List<HostMolangScript> programExpressions,
                @Nullable String sourceKey,
                boolean fromPrimaryAssembly,
                boolean stableKipfelAttachments, int timelineStart, int timelineEnd) {
            this.timelineStart = timelineStart;
            this.timelineEnd = timelineEnd;
            this.name = Objects.requireNonNull(name);
            this.raw = Objects.requireNonNull(raw);
            this.programExpressions = List.copyOf(programExpressions);
            this.sourceKey = sourceKey;
            this.fromPrimaryAssembly = fromPrimaryAssembly;
            this.stableKipfelAttachments = stableKipfelAttachments;
        }

        public String name() {
            return this.name;
        }

        public RawYsmModel.RawAnimation raw() {
            return this.raw;
        }

        public double lengthSeconds() {
            return this.raw.length;
        }

        public CodedLoopMode loopMode() {
            return switch (this.raw.loopMode) {
                case 1 -> CodedLoopMode.LOOP;
                case 3 -> CodedLoopMode.HOLD_ON_LAST_FRAME;
                default -> CodedLoopMode.PLAY_ONCE;
            };
        }

        public @Nullable String sourceKey() {
            return this.sourceKey;
        }

        public void setSourceKey(@Nullable String sourceKey) {
            this.sourceKey = sourceKey;
        }

        public boolean isFromPrimaryAssembly() {
            return this.fromPrimaryAssembly;
        }

        public void setFromPrimaryAssembly(boolean fromPrimaryAssembly) {
            this.fromPrimaryAssembly = fromPrimaryAssembly;
        }

        public boolean isStableKipfelAttachments() {
            return this.stableKipfelAttachments;
        }

        public void setStableKipfelAttachments(boolean stableKipfelAttachments) {
            this.stableKipfelAttachments = stableKipfelAttachments;
        }

        public @Nullable AnimationProgramPlan programPlan() {
            return this.programPlan;
        }

        public void setProgramPlan(@Nullable AnimationProgramPlan programPlan) {
            this.programPlan = programPlan;
        }

        public List<HostMolangScript> programExpressions() {
            return this.programExpressions;
        }

        public boolean hasKeyframes() {
            if (isCoreBacked()) {
                return true;
            }
            if (this.raw.boneAnimations == null) {
                return false;
            }
            for (RawYsmModel.RawBoneAnimation bone : this.raw.boneAnimations) {
                if (!bone.rotation.isEmpty() || !bone.position.isEmpty() || !bone.scale.isEmpty()) {
                    return true;
                }
            }
            return false;
        }

        public boolean hasEvents() {
            return hasSoundCues() || hasTimelineEvents();
        }

        /**
         * Returns secondary sound cues that share a formatted timestamp key with an earlier sound
         * (PoseAnimationLibrary only emits the first entry per JSON key).
         */
        public List<RawYsmModel.RawSoundEffect> extraSameTickSounds() {
            List<RawYsmModel.RawSoundEffect> cached = this.extraSameTickSoundsCache;
            if (cached != null) {
                return cached;
            }
            if (this.raw.soundEffects == null || this.raw.soundEffects.size() <= 1) {
                this.extraSameTickSoundsCache = List.of();
                return List.of();
            }
            Set<String> seenKeys = new HashSet<>();
            List<RawYsmModel.RawSoundEffect> extras = new ArrayList<>();
            for (RawYsmModel.RawSoundEffect sfx : this.raw.soundEffects) {
                if (sfx == null || sfx.effectName == null || sfx.effectName.isBlank()) {
                    continue;
                }
                String key = formatTimeKey(sfx.timestamp);
                if (!seenKeys.add(key)) {
                    extras.add(sfx);
                }
            }
            List<RawYsmModel.RawSoundEffect> immutable = extras.isEmpty() ? List.of() : List.copyOf(extras);
            this.extraSameTickSoundsCache = immutable;
            return immutable;
        }

        /**
         * 这套动画有没有 timeline 事件 —— 宿主侧唯一的判断入口。
         *
         * <p>内核导入的 clip 读 {@link AnimationCapabilityProfile#hasTimeline()}（内核实测）；
         * 非内核来源（YSM 原生 / 内建预设 / 夹具）没有摘要，才回退到 {@code raw.timelineEvents}
         * 这份宿主自己的数据。两条路径都在这里，别处不得再判。</p>
         */
        public boolean hasTimelineEvents() {
            AnimationCapabilityProfile measured = this.capabilities;
            if (measured != null && measured.authoritative()) {
                return measured.hasTimeline();
            }
            return !this.raw.timelineEvents.isEmpty();
        }

        /** 有没有生效的 sound cue：语义同 {@link #hasTimelineEvents()}。 */
        public boolean hasSoundCues() {
            AnimationCapabilityProfile measured = this.capabilities;
            if (measured != null && measured.authoritative()) {
                return measured.hasSoundCues();
            }
            return !this.raw.soundEffects.isEmpty();
        }

        /**
         * 有没有生效的 particle cue：语义同 {@link #hasTimelineEvents()}。
         *
         * <p>注意这是**与 timeline 不同的通道**：内核 bbmodel 不执行 timeline 指令
         * （{@code capabilities.timeline} 恒为 false），而作者写的 {@code particle_effects} 是
         * 真实生效的 cue，适配层把它写成 lowered-particle 事件；因此
         * {@code hasTimelineEvents()=false} 与 {@code hasParticleCues()=true} 可以同时成立。</p>
         */
        public boolean hasParticleCues() {
            AnimationCapabilityProfile measured = this.capabilities;
            if (measured != null && measured.authoritative()) {
                return measured.hasParticleCues();
            }
            return false;
        }

        public boolean isEmpty() {
            return this.raw.boneAnimations.isEmpty() && !hasEvents();
        }

        /** 内核实测的动画能力；{@code null} 表示这条 clip 不是内核导入产物。 */
        public @Nullable AnimationCapabilityProfile capabilities() {
            return this.capabilities;
        }

        /** 由 Core 适配层在装配时挂上内核实测能力（其它来源保持 {@code null}）。 */
        public void setCapabilities(@Nullable AnimationCapabilityProfile capabilities) {
            this.capabilities = capabilities;
        }

        public @Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime coreRuntime() {
            return this.coreRuntime;
        }

        public void setCoreRuntime(@Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime coreRuntime) {
            this.coreRuntime = coreRuntime;
        }

        public boolean isCoreBacked() {
            return this.coreRuntime != null && this.coreRuntime.contains(this.name);
        }

        public boolean drivesBone(String boneName) {
            if (isCoreBacked()) {
                return this.coreRuntime.drivesBone(this.name, boneName);
            }
            for (RawYsmModel.RawBoneAnimation bone : this.raw.boneAnimations) {
                if (bone.boneName.equals(boneName)
                        && (!bone.rotation.isEmpty() || !bone.position.isEmpty() || !bone.scale.isEmpty())) {
                    return true;
                }
            }
            return false;
        }

        public boolean drivesBoneRotation(String boneName) {
            if (isCoreBacked()) {
                return this.coreRuntime.drivesBoneRotation(this.name, boneName);
            }
            for (RawYsmModel.RawBoneAnimation bone : this.raw.boneAnimations) {
                if (bone.boneName.equals(boneName) && !bone.rotation.isEmpty()) {
                    return true;
                }
            }
            return false;
        }

        public ClipSpec withBoneRemap(UnaryOperator<String> boneMapper) {
            boolean changed = false;
            List<RawYsmModel.RawBoneAnimation> mapped = new ArrayList<>(this.raw.boneAnimations.size());
            for (RawYsmModel.RawBoneAnimation bone : this.raw.boneAnimations) {
                String target = boneMapper.apply(bone.boneName);
                if (target != null && !target.equals(bone.boneName)) {
                    changed = true;
                    mapped.add(cloneBoneAnimation(bone, target));
                } else {
                    mapped.add(bone);
                }
            }
            if (!changed) {
                return this;
            }
            RawYsmModel.RawAnimation copy = shallowCopyHeader(this.raw, this.name);
            copy.boneAnimations = mapped;
            copy.soundEffects = this.raw.soundEffects;
            copy.timelineEvents = this.raw.timelineEvents;
            return new ClipSpec(this.name, copy, this.programExpressions, this.sourceKey,
                    this.fromPrimaryAssembly, this.stableKipfelAttachments, timelineStart, timelineEnd);
        }

        /**
         * 重映射骨骼名的同时，对"侧向相反"的骨骼做镜像式改写。
         *
         * <p>动作预设按 vanilla 人形参照系作者化（右肢在 −X），导入的 bbmodel / figura 常常
         * 左右相反。只换名字不换符号，会让所有带 Y/Z 分量的旋转整体镜像：挥手朝反方向摆、
         * 腾空时双腿由"张开"变"内收"。</p>
         *
         * <p>镜像数学（宿主合成序为 {@code Rz·Ry·Rx}，见 {@code SpmRenderMath.rotateMatrixAroundBone}）：
         * 关于 YZ 平面反射 {@code M = diag(-1,1,1)} 有
         * {@code M·(Rz(c)Ry(b)Rx(a))·M = Rz(-c)Ry(-b)Rx(a)}，
         * 故 <b>rotation</b> 的 {@code (x,y,z) → (x,-y,-z)}；<b>position</b> 按点变换取 {@code (-x,y,z)}；
         * <b>scale</b> 不取反（轴向缩放对镜像不敏感，取反反而会翻转面朝）。</p>
         *
         * <p>Molang 字符串分量无法静态取反，保持原样——宁可少镜像一个轴，也不要破坏表达式。</p>
         *
         * @param boneMapper 预设骨名 → 目标骨名
         * @param mirror     {@code (预设骨名, 目标骨名) → 是否镜像}
         */
        public ClipSpec withMirroredBoneRemap(UnaryOperator<String> boneMapper, BiPredicate<String, String> mirror) {
            boolean changed = false;
            List<RawYsmModel.RawBoneAnimation> mapped = new ArrayList<>(this.raw.boneAnimations.size());
            for (RawYsmModel.RawBoneAnimation bone : this.raw.boneAnimations) {
                String target = boneMapper.apply(bone.boneName);
                boolean renamed = target != null && !target.equals(bone.boneName);
                boolean mirrored = target != null && mirror.test(bone.boneName, target);
                if (renamed || mirrored) {
                    changed = true;
                    mapped.add(cloneBoneAnimationForTarget(bone, renamed ? target : bone.boneName, mirrored));
                } else {
                    mapped.add(bone);
                }
            }
            if (!changed) {
                return this;
            }
            RawYsmModel.RawAnimation copy = shallowCopyHeader(this.raw, this.name);
            copy.boneAnimations = mapped;
            copy.soundEffects = this.raw.soundEffects;
            copy.timelineEvents = this.raw.timelineEvents;
            return new ClipSpec(this.name, copy, this.programExpressions, this.sourceKey,
                    this.fromPrimaryAssembly, this.stableKipfelAttachments, timelineStart, timelineEnd);
        }

        public @Nullable ClipSpec deriveForBones(String newName, UnaryOperator<@Nullable String> targetBoneMapper) {
            if (isEmpty()) {
                return null;
            }
            LinkedHashMap<String, RawYsmModel.RawBoneAnimation> derivedBones = new LinkedHashMap<>();
            for (RawYsmModel.RawBoneAnimation bone : this.raw.boneAnimations) {
                String target = targetBoneMapper.apply(bone.boneName);
                if (target == null) {
                    continue;
                }
                RawYsmModel.RawBoneAnimation mapped = target.equals(bone.boneName)
                        ? bone
                        : cloneBoneAnimation(bone, target);
                if (target.equals(bone.boneName)) {
                    derivedBones.put(target, mapped);
                } else {
                    derivedBones.putIfAbsent(target, mapped);
                }
            }
            if (derivedBones.isEmpty()) {
                return null;
            }
            RawYsmModel.RawAnimation copy = shallowCopyHeader(this.raw, newName);
            copy.boneAnimations = new ArrayList<>(derivedBones.values());
            return new ClipSpec(newName, copy, List.of(), this.sourceKey, this.fromPrimaryAssembly, false);
        }

        public void clearTimelineEvents() {
            this.raw.timelineEvents.clear();
        }
    }

    public static final class AnimationClipSet {
        private final LinkedHashMap<String, ClipSpec> clips;

        public AnimationClipSet(Map<String, ClipSpec> clips) {
            this.clips = new LinkedHashMap<>(clips);
        }

        public Map<String, ClipSpec> getAnimations() {
            return Collections.unmodifiableMap(this.clips);
        }

        public @Nullable ClipSpec get(String name) {
            return this.clips.get(name);
        }

        public boolean isEmpty() {
            return this.clips.isEmpty();
        }
    }

    public static final class ControllerStateSpec {
        private final String name;
        private final RawYsmModel.RawControllerState raw;
        private final List<BlendEntry> animations;
        private final List<TransitionEntry> transitions;
        private final List<HostMolangScript> onEntry;
        private final List<HostMolangScript> onExit;

        public ControllerStateSpec(
                String name,
                RawYsmModel.RawControllerState raw,
                List<BlendEntry> animations,
                List<TransitionEntry> transitions,
                List<HostMolangScript> onEntry,
                List<HostMolangScript> onExit) {
            this.name = Objects.requireNonNull(name);
            this.raw = Objects.requireNonNull(raw);
            this.animations = List.copyOf(animations);
            this.transitions = List.copyOf(transitions);
            this.onEntry = List.copyOf(onEntry);
            this.onExit = List.copyOf(onExit);
        }

        public String name() {
            return this.name;
        }

        public RawYsmModel.RawControllerState raw() {
            return this.raw;
        }

        public List<BlendEntry> animations() {
            return this.animations;
        }

        public List<TransitionEntry> transitions() {
            return this.transitions;
        }

        public List<HostMolangScript> onEntry() {
            return this.onEntry;
        }

        public List<HostMolangScript> onExit() {
            return this.onExit;
        }

        public List<String> soundEffects() {
            return Collections.unmodifiableList(this.raw.soundEffects);
        }

        public float blendTransitionValue() {
            return this.raw.blendTransitionValue;
        }

        public Map<Float, Float> blendTransitions() {
            return Collections.unmodifiableMap(this.raw.blendTransitions);
        }

        public boolean blendViaShortestPath() {
            return this.raw.blendViaShortestPath;
        }

        public double resolveBlendSeconds(double transitionTimeSeconds) {
            if (!this.raw.blendTransitions.isEmpty()) {
                double resolved = 0.0;
                for (Map.Entry<Float, Float> entry : this.raw.blendTransitions.entrySet()) {
                    if (entry.getKey() <= transitionTimeSeconds) {
                        resolved = entry.getValue();
                    }
                }
                return Math.max(0.0, resolved);
            }
            return Math.max(0.0, this.raw.blendTransitionValue);
        }
    }

    public static final class ControllerSpec {
        private final String name;
        private final String initialState;
        private final Map<String, ControllerStateSpec> states;
        private final RawYsmModel.RawAnimationController raw;
        private final boolean mergeMultilineExpr;

        public ControllerSpec(
                String name,
                String initialState,
                Map<String, ControllerStateSpec> states,
                RawYsmModel.RawAnimationController raw) {
            this(name, initialState, states, raw, false);
        }

        public ControllerSpec(
                String name,
                String initialState,
                Map<String, ControllerStateSpec> states,
                RawYsmModel.RawAnimationController raw,
                boolean mergeMultilineExpr) {
            this.name = Objects.requireNonNull(name);
            this.initialState = (initialState == null || initialState.isEmpty()) ? "default" : initialState;
            this.states = Collections.unmodifiableMap(new LinkedHashMap<>(states));
            this.raw = Objects.requireNonNull(raw);
            this.mergeMultilineExpr = mergeMultilineExpr;
        }

        public String name() {
            return this.name;
        }

        public String initialState() {
            return this.initialState;
        }

        public Map<String, ControllerStateSpec> states() {
            return this.states;
        }

        public RawYsmModel.RawAnimationController raw() {
            return this.raw;
        }

        public boolean mergeMultilineExpr() {
            return this.mergeMultilineExpr;
        }

        public @Nullable PoseControllerDefinition compile(PoseAnimationLibrary library) {
            return compile(library, this.mergeMultilineExpr);
        }

        // Definitions contain clip descriptors, not playback state. Weak keys let unloaded
        // libraries go, and a cached null records a failed normalization attempt.
        private final Map<PoseAnimationLibrary, PoseControllerDefinition> merged = new java.util.WeakHashMap<>();
        private final Map<PoseAnimationLibrary, PoseControllerDefinition> separate = new java.util.WeakHashMap<>();

        public synchronized @Nullable PoseControllerDefinition compile(PoseAnimationLibrary library, boolean mergeMultilineExpr) {
            var cache = mergeMultilineExpr ? merged : separate;
            if (cache.containsKey(library)) {
                return cache.get(library);
            }
            PoseControllerDefinition definition = decodeController(library, mergeMultilineExpr);
            cache.put(library, definition);
            return definition;
        }

        private @Nullable PoseControllerDefinition decodeController(PoseAnimationLibrary library, boolean mergeMultilineExpr) {
            try {
                ModelDocument.JsonObject json = controllerToCoreJson(this.raw, mergeMultilineExpr, false, false, library);
                ScriptBudget budget = new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken());
                return PoseControllerDefinition.decode(json, this.name, library, budget);
            } catch (RuntimeException firstFailure) {
                try {
                    ModelDocument.JsonObject fallbackJson = controllerToCoreJson(this.raw, mergeMultilineExpr, true, true, library);
                    ScriptBudget budget = new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken());
                    PoseControllerDefinition def = PoseControllerDefinition.decode(fallbackJson, this.name, library, budget);
                    YesSteveModel.LOGGER.warn("[SM-ANIM] Recovered controller '{}' after legacy Molang/clip normalization ({})",
                            this.name, firstFailure.getMessage());
                    return def;
                } catch (RuntimeException ex) {
                    YesSteveModel.LOGGER.warn("[SM-ANIM] Failed to compile controller '{}': {}", this.name, ex.getMessage());
                    return null;
                }
            }
        }
    }

    public static final class AnimationControllerSet {
        private final LinkedHashMap<String, ControllerSpec> controllers;

        public AnimationControllerSet(Map<String, ControllerSpec> controllers) {
            this.controllers = new LinkedHashMap<>(controllers);
        }

        public Map<String, ControllerSpec> getAnimationControllers() {
            return Collections.unmodifiableMap(this.controllers);
        }

        public @Nullable ControllerSpec get(String name) {
            return this.controllers.get(name);
        }

        public boolean isEmpty() {
            return this.controllers.isEmpty();
        }
    }

    public static final class ExtraResourceBundleSpec {
        private final Map<String, AudioTrackData> audioTracks;
        private final Map<String, HostMolangScript> functions;
        private final Map<String, Map<String, String>> translations;

        public ExtraResourceBundleSpec(
                Map<String, AudioTrackData> audioTracks,
                Map<String, HostMolangScript> functions,
                Map<String, Map<String, String>> translations) {
            this.audioTracks = audioTracks;
            this.functions = functions;
            this.translations = translations;
        }

        public Map<String, AudioTrackData> getAudioTracks() {
            return this.audioTracks;
        }

        public Map<String, HostMolangScript> getFunctions() {
            return this.functions;
        }

        public Map<String, Map<String, String>> getTranslations() {
            return this.translations;
        }
    }

    public record ProjectileBundleSpec(
            String[] textureNames,
            BuiltModel model,
            AnimationClipSet animations,
            AnimationControllerSet animationController,
            @Nullable OuterFileTexture texture) {
    }

    public record VehicleBundleSpec(
            String[] textureNames,
            BuiltModel model,
            AnimationClipSet animations,
            AnimationControllerSet animationController,
            @Nullable OuterFileTexture texture) {
    }

    /** Builds a {@link Skeleton} whose indices match {@link BuiltModel#topLevelBones()} 1:1. */
    public static Skeleton buildSkeleton(@Nullable BuiltModel model) {
        if (model == null || model.bones.isEmpty()) {
            return new Skeleton(List.of(), new int[0], new float[0]);
        }
        int count = model.bones.size();
        List<String> names = new ArrayList<>(count);
        Set<String> used = new HashSet<>(count * 2);
        int[] parents = new int[count];
        float[] pivots = new float[count * 3];
        for (int i = 0; i < count; i++) {
            ModelBone bone = model.bones.get(i);
            String base = (bone.getName() == null || bone.getName().isBlank()) ? "bone#" + i : bone.getName();
            String unique = used.add(base) ? base : base + "#" + i;
            if (!unique.equals(base)) {
                used.add(unique);
            }
            names.add(unique);
            int p = bone.parentIdx;
            parents[i] = (p >= 0 && p < count && p != i) ? p : -1;
            pivots[i * 3] = bone.getPivotX() * 0.0625f;
            pivots[i * 3 + 1] = bone.getPivotY() * 0.0625f;
            pivots[i * 3 + 2] = bone.getPivotZ() * 0.0625f;
        }
        return new Skeleton(names, parents, pivots);
    }

    /** Builds the Core bind pose matching {@link ModelBone} initial rotations, visibility, and glow. */
    public static BonePose buildBindPose(@Nullable BuiltModel model) {
        if (model == null || model.bones.isEmpty()) {
            return BonePose.identity(0);
        }
        int count = model.bones.size();
        float[] rotations = new float[count * 3];
        float[] translations = new float[count * 3];
        float[] scales = new float[count * 3];
        boolean[] ownHidden = new boolean[count];
        boolean[] childrenHidden = new boolean[count];
        int[] glow = new int[count];
        for (int i = 0; i < count; i++) {
            ModelBone bone = model.bones.get(i);
            int v = i * 3;
            rotations[v] = bone.getRotX();
            rotations[v + 1] = bone.getRotY();
            rotations[v + 2] = bone.getRotZ();
            scales[v] = 1.0f;
            scales[v + 1] = 1.0f;
            scales[v + 2] = 1.0f;
            ownHidden[i] = bone.isHidden() || bone.cubesAreHidden();
            childrenHidden[i] = bone.isHidden() || bone.childBonesAreHiddenToo();
            glow[i] = bone.glow() ? 15 : 255;
        }
        return new BonePose(rotations, translations, scales, ownHidden, childrenHidden, glow);
    }

    /**
     * 采样一条 clip，并把**真实帧 delta** 交给求值器（{@code anim_time_update} 读的就是它）。
     *
     * <p>内核 1.3.6 的 {@code PoseAnimationLibrary} 在每次采样前按
     * {@code anim_time_update} 改写键的求值时间，{@code query.delta_time} 取自
     * {@link MolangContext}。因此宿主只要在采样时把这一帧的 delta 放进上下文，
     * 写成 {@code ClipSpec} 的 {@code anim_time_update} 就真的生效；不写该字段的 clip
     * 行为逐位不变（内核有专门回归）。</p>
     *
     * <p>注意：这里**不改** {@code CodedAnimationCollection}/{@code PoseAnimationPlayer} 的
     * 固定 60Hz 时钟语义——那是控制器时钟，内核明确由它自己拥有。逐帧渲染路径用本方法
     * 采样「这一帧的姿态」。</p>
     *
     * @param localTime     动画局部时间（秒），由调用方的播放头给出
     * @param deltaSeconds  本帧真实 delta（秒）
     */
    public static BonePose sampleClipAt(PoseAnimationLibrary library, String clip, double localTime,
                                        double deltaSeconds, BonePose bindPose) {
        if (library == null || clip == null) {
            return bindPose;
        }
        ScriptBudget budget = new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken());
        dev.spm.core.scene.MolangContext context = new dev.spm.core.scene.MolangContext(
                Map.of("anim_time", localTime, "life_time", localTime, "delta_time", deltaSeconds),
                Map.of(), Map.of(), budget);
        return library.sample(clip, localTime, context, bindPose);
    }

    public static final String PARTICLE_LOCATOR_SEPARATOR = "\u0000";

    /**
     * Compiles a {@link PoseAnimationLibrary} via {@code spm-core}.
     * Falls back per-clip if any legacy clip has an invalid Molang snippet so valid clips still run.
     */
    public static PoseAnimationLibrary compileLibrary(
            String identity,
            Collection<ClipSpec> clips,
            Skeleton skeleton,
            BonePose bindPose) {
        if (clips == null || clips.isEmpty()) {
            return compileLibrary(identity, Map.of(), skeleton, bindPose);
        }
        Map<String, ClipSpec> byKey = new LinkedHashMap<>(clips.size());
        for (ClipSpec clip : clips) {
            if (clip != null && clip.name() != null && !clip.name().isBlank()) {
                byKey.put(clip.name(), clip);
            }
        }
        return compileLibrary(identity, byKey, skeleton, bindPose);
    }

    /**
     * Compiles a {@link PoseAnimationLibrary} keyed by map entry names so aliased clips
     * (e.g. {@code lance_charge -> use_mainhand:lance}, {@code hold_mainhand:mace}) are registered
     * under their alias names as well as their original clip names.
     */
    public static PoseAnimationLibrary compileLibrary(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            Skeleton skeleton,
            BonePose bindPose) {
        return compileLibrary(identity, clipsByKey, skeleton, bindPose, AnimationDecodeLimitsPolicy.localProfile());
    }

    /**
     * Compiles with an explicit decode-limit profile.
     *
     * <p>{@link AnimationDecodeLimitsPolicy} decides which profile a model gets: a local model uses
     * {@link AnimationDecodeLimitsPolicy#localProfile()} (wider expression budget than
     * {@code localYsm()}), a peer/network model uses {@code peer()} (with an explicit off switch).
     * Everything else in this method is unchanged, so the two paths cannot drift.</p>
     *
     * <p>The returned library is diffed against the requested clip keys before it is handed out:
     * every requested clip the core refused to decode is logged once (see
     * {@link #reportDroppedClips}). Without that diff a clip rejected inside the bulk
     * {@code PoseAnimationLibrary.fromModel} call disappears without a single log line — that is how
     * Aly-Deepseek's five yyhq physics clips vanished and left the model's physics dead.</p>
     */
    public static PoseAnimationLibrary compileLibrary(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            Skeleton skeleton,
            BonePose bindPose,
            dev.spm.core.scene.AnimationDecodeLimits limits) {
        return compileLibrary(identity, clipsByKey, skeleton, bindPose, limits, Set.of(), null);
    }

    public static PoseAnimationLibrary compileLibrary(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            Skeleton skeleton,
            BonePose bindPose,
            dev.spm.core.scene.AnimationDecodeLimits limits,
            Set<String> controllerManagedActions) {
        return compileLibrary(identity, clipsByKey, skeleton, bindPose, limits, controllerManagedActions, null);
    }

    public static PoseAnimationLibrary compileLibrary(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            Skeleton skeleton,
            BonePose bindPose,
            dev.spm.core.scene.AnimationDecodeLimits limits,
            Set<String> controllerManagedActions,
            @Nullable String reportModelId) {
        if (clipsByKey == null || clipsByKey.isEmpty()) {
            return PoseAnimationLibrary.fromModel(
                    emptyModelDocument(identity, skeleton, bindPose),
                    new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                    limits);
        }
        Set<String> managed = controllerManagedActions == null ? Set.of() : controllerManagedActions;
        Map<String, String> rejectionReasons = new LinkedHashMap<>();
        PoseAnimationLibrary library = compileTracked(identity, clipsByKey, skeleton, bindPose, limits,
                rejectionReasons, managed, reportModelId);
        reportDroppedClips(identity, clipsByKey, library, rejectionReasons);
        reportMissingBoneChannels(identity, clipsByKey, skeleton);
        return library;
    }

    private static final java.util.regex.Pattern CTRL_FLAG_PATTERN =
            java.util.regex.Pattern.compile("(?<![A-Za-z0-9_.])ctrl\\.([A-Za-z_][A-Za-z0-9_]*)\\b");
    private static final java.util.regex.Pattern NEGATED_ZERO_PATTERN =
            java.util.regex.Pattern.compile("^\\s*(?:==\\s*0(?:\\.0*)?\\b|!=\\s*1(?:\\.0*)?\\b)");

    /**
     * Conservatively finds standard actions that are already driven by an authored animation
     * controller transition.
     *
     * <p>An action is marked controller-managed only when a transition has a non-negated
     * {@code ctrl.<action>} condition and targets a state that references at least one real
     * animation clip other than {@code <action>} itself (and not {@code "empty"}) that exists in
     * {@code availableAnimations}.</p>
     */
    public static Set<String> findControllerManagedActions(
            @Nullable Map<String, ControllerSpec> controllers,
            @Nullable Map<String, ClipSpec> availableAnimations) {
        if (controllers == null || controllers.isEmpty()
                || availableAnimations == null || availableAnimations.isEmpty()) {
            return Set.of();
        }
        Set<String> managed = new HashSet<>();
        for (ControllerSpec controller : controllers.values()) {
            if (controller == null) {
                continue;
            }
            Map<String, ControllerStateSpec> states = controller.states();
            for (ControllerStateSpec state : states.values()) {
                if (state == null) {
                    continue;
                }
                for (TransitionEntry transition : state.transitions()) {
                    if (transition == null || transition.condition() == null) {
                        continue;
                    }
                    String condition = transition.condition().source();
                    if (condition == null || condition.indexOf("ctrl.") < 0) {
                        continue;
                    }
                    ControllerStateSpec target = states.get(transition.targetState());
                    if (target == null || target.animations().isEmpty()) {
                        continue;
                    }
                    java.util.regex.Matcher matcher = CTRL_FLAG_PATTERN.matcher(condition);
                    while (matcher.find()) {
                        int before = matcher.start() - 1;
                        while (before >= 0 && Character.isWhitespace(condition.charAt(before))) {
                            before--;
                        }
                        if (before >= 0 && condition.charAt(before) == '!') {
                            continue;
                        }
                        if (NEGATED_ZERO_PATTERN.matcher(condition.substring(matcher.end())).find()) {
                            continue;
                        }
                        String action = matcher.group(1).toLowerCase(Locale.ROOT);
                        if (!EngineBasicActionClips.ACTIONS.contains(action)) {
                            continue;
                        }
                        if (statePlaysAlternateClip(target, action, availableAnimations)) {
                            managed.add(action);
                        }
                    }
                }
            }
        }
        return managed.isEmpty() ? Set.of() : Collections.unmodifiableSet(managed);
    }

    private static boolean statePlaysAlternateClip(
            ControllerStateSpec target,
            String action,
            Map<String, ClipSpec> availableAnimations) {
        for (BlendEntry blend : target.animations()) {
            if (blend == null) {
                continue;
            }
            String animName = blend.animationName();
            if (animName == null || animName.isBlank()
                    || animName.equals(action)
                    || "empty".equals(animName)) {
                continue;
            }
            if (availableAnimations.containsKey(animName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Identity + clip name pairs already reported as dropped, so a model reload or a recompile of the
     * same library does not repeat the same warning.
     */
    private static final Set<String> REPORTED_DROPPED_CLIPS = ConcurrentHashMap.newKeySet();
    private static final int REPORTED_DROPPED_CLIPS_LIMIT = 8192;

    /**
     * One model's authored channels whose bone name is absent from the compiled skeleton.
     *
     * <p>{@code channels} counts every authored channel entry (rotation / position / scale), so it is
     * the number of curves that are decoded into the clip and then multiplied by a bone count that
     * does not exist. {@code rotationChannels} is broken out because "the walk clip has rotation but
     * nothing moves" is the usual symptom: the walk clip's channels can be 100% on missing bones.</p>
     */
    public record MissingBoneChannelReport(
            String identity,
            int channels,
            int rotationChannels,
            @Nullable String firstClip,
            @Nullable String firstBone,
            List<String> clips,
            List<String> bones) {
    }

    /** Latest report per model identity, readable by diagnostics and tests. Bounded. */
    private static final java.util.concurrent.ConcurrentHashMap<String, MissingBoneChannelReport>
            MISSING_BONE_CHANNEL_REPORTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int MISSING_BONE_CHANNEL_REPORT_LIMIT = 512;
    private static final Set<String> REPORTED_MISSING_BONE_CHANNELS = ConcurrentHashMap.newKeySet();
    private static final int MISSING_BONE_CHANNEL_SAMPLES = 16;

    /**
     * The last {@link MissingBoneChannelReport} computed for a model, or {@code null} when its clips
     * only touch bones the skeleton actually has.
     */
    public static @Nullable MissingBoneChannelReport missingBoneChannels(@Nullable String identity) {
        if (identity == null || identity.isBlank()) {
            return null;
        }
        return MISSING_BONE_CHANNEL_REPORTS.get(identity);
    }

    /** Test seam: forget every collected / reported missing-bone channel statistic. */
    static void clearMissingBoneChannelReports() {
        MISSING_BONE_CHANNEL_REPORTS.clear();
        REPORTED_MISSING_BONE_CHANNELS.clear();
    }

    /**
     * Counts authored animation channels whose bone name does not exist in the compiled skeleton and
     * logs one line per model.
     *
     * <p>The core silently ignores a channel it cannot bind, which is correct (a pack may ship a
     * superset for several variants) but leaves the artist with "my walk clip does nothing". 莉奈娅
     * has 694 of its 4837 rotation channels — and both of the walk clip's channels — on names such as
     * {@code clothe} / {@code long_h1} / {@code BackClothe} that its geometry never defines. This is a
     * <b>pack defect</b>: the host reports it and never compensates for it.</p>
     */
    static MissingBoneChannelReport reportMissingBoneChannels(
            String identity,
            @Nullable Map<String, ClipSpec> clipsByKey,
            @Nullable Skeleton skeleton) {
        if (clipsByKey == null || clipsByKey.isEmpty() || skeleton == null || skeleton.boneCount() == 0) {
            return null;
        }
        String safeIdentity = (identity == null || identity.isBlank()) ? "ysm:runtime" : identity;
        Set<String> bones = new java.util.LinkedHashSet<>(skeleton.names());
        int channels = 0;
        int rotationChannels = 0;
        String firstClip = null;
        String firstBone = null;
        Set<String> clipSamples = new java.util.LinkedHashSet<>();
        Set<String> boneSamples = new java.util.LinkedHashSet<>();
        for (Map.Entry<String, ClipSpec> entry : clipsByKey.entrySet()) {
            ClipSpec clip = entry.getValue();
            if (clip == null || clip.raw() == null || clip.raw().boneAnimations == null) {
                continue;
            }
            for (RawYsmModel.RawBoneAnimation bone : clip.raw().boneAnimations) {
                if (bone == null || bone.boneName == null || bone.boneName.isBlank()) {
                    continue;
                }
                if (bones.contains(bone.boneName)) {
                    continue;
                }
                int authored = countAuthoredChannels(bone);
                if (authored == 0) {
                    continue;
                }
                channels += authored;
                if (!bone.rotation.isEmpty()) {
                    rotationChannels++;
                }
                if (firstClip == null) {
                    firstClip = entry.getKey();
                    firstBone = bone.boneName;
                }
                if (clipSamples.size() < MISSING_BONE_CHANNEL_SAMPLES) {
                    clipSamples.add(entry.getKey());
                }
                if (boneSamples.size() < MISSING_BONE_CHANNEL_SAMPLES) {
                    boneSamples.add(bone.boneName);
                }
            }
        }
        if (channels == 0) {
            MISSING_BONE_CHANNEL_REPORTS.remove(safeIdentity);
            return null;
        }
        MissingBoneChannelReport report = new MissingBoneChannelReport(
                safeIdentity, channels, rotationChannels, firstClip, firstBone,
                List.copyOf(clipSamples), List.copyOf(boneSamples));
        if (MISSING_BONE_CHANNEL_REPORTS.size() > MISSING_BONE_CHANNEL_REPORT_LIMIT) {
            MISSING_BONE_CHANNEL_REPORTS.clear();
        }
        MISSING_BONE_CHANNEL_REPORTS.put(safeIdentity, report);
        // One WARN per model identity + channel total, so a reload is silent but a changed pack speaks up.
        if (REPORTED_MISSING_BONE_CHANNELS.add(safeIdentity + '\u0000' + channels + '\u0000' + firstClip)) {
            YesSteveModel.LOGGER.warn(
                    "[SM-ANIM] {}: {} animation channels target bones missing from the skeleton"
                            + " (first: {}/{}); those channels never drive anything",
                    safeIdentity, channels, firstClip, firstBone);
        }
        return report;
    }

    /** Test seam: how many distinct models have already produced a missing-bone WARN. */
    static int reportedMissingBoneChannelModels() {
        return REPORTED_MISSING_BONE_CHANNELS.size();
    }

    /**
     * Switch for neutralising clips that cannot move anything (see
     * {@link #neutralizeInertClipBodies}). The player-facing value is
     * {@code GeneralConfig.NEUTRALIZE_INERT_ANIMATION_CLIPS} (settings → Performance, default on);
     * {@code -Dsm.anim.neutralizeInertClips} / {@code SM_NEUTRALIZE_INERT_CLIPS} override it for a
     * single run so a pack can be A/B compared without touching the config file.
     */
    static boolean neutralizesInertClips() {
        String value = System.getProperty("sm.anim.neutralizeInertClips");
        if (value == null) {
            value = System.getenv("SM_NEUTRALIZE_INERT_CLIPS");
        }
        if (value != null) {
            value = value.trim();
            return value.isEmpty() || value.equals("1") || value.equalsIgnoreCase("true");
        }
        return ConfigPolicies.neutralizeInertAnimationClips();
    }

    private static final Set<String> REPORTED_INERT_CLIPS = ConcurrentHashMap.newKeySet();
    private static final int REPORTED_INERT_CLIPS_LIMIT = 128;
    /** Instructions that reach the game (sound/particle) rather than only the variable space. */
    private static final java.util.regex.Pattern OBSERVABLE_INSTRUCTION =
            java.util.regex.Pattern.compile("(?i)(sound_effects|particle_effects|ysm\\.play_sound|"
                    + "particle_effect|play_sound|effect\\(|particle\\()");
    /** A variable assignment, so a clip's produced names can be compared with everyone else's text. */
    private static final java.util.regex.Pattern VARIABLE_WRITE =
            java.util.regex.Pattern.compile("(?i)\\b(?:v|variable)\\.([a-z0-9_]+(?:\\.[a-z0-9_]+)*)\\s*=(?!=)");

    /**
     * A clip that provably cannot move a bone: every authored channel targets a bone the compiled
     * skeleton does not define, and it carries no sound/particle instruction.
     *
     * <p>The core already drops an unbound channel at decode ({@code historicalYsm} →
     * {@code continue}), so such a clip contributes exactly zero pose in both SPM and upstream YSM.
     * What it still costs is evaluation, and 莉奈娅 is the shape that makes that expensive: its
     * {@code ribbonphy_new_name} clip is a 0.01 s looping clip whose timeline re-runs ~1.24 MB of
     * spring-physics Molang every tick, writing {@code v.ribbonphy_<bone>_rot} for a hair chain
     * ({@code LeftHorseHair*}, {@code RightMahua*}, …) its geometry never defines — 53 of its output
     * channels, 100 % of the ribbon pipeline, land on nothing. Neutralising it removes the work and
     * cannot change the picture, because the picture was already empty.</p>
     */
    /** A locomotion channel budget under which an authored clip cannot read as movement. */
    static final int DEGENERATE_MAX_CHANNELS = 3;
    /** A keyframe budget under which an authored clip cannot read as movement. */
    static final int DEGENERATE_MAX_KEYFRAMES = 4;

    /**
     * Actions whose whole point is <em>visible change over time</em>. A constant pose under one of
     * these names is a pack defect (the author saved a pose into the slot the controller plays while
     * walking); a constant pose under {@code idle} / {@code sneak} / {@code sit} is legitimate, so
     * those are not judged here.
     */
    static final Set<String> LOCOMOTION_ACTIONS = Set.of("walk", "run", "jump", "swim", "fly",
            "climb", "climbing");

    /**
     * True when a standard <b>locomotion</b> action exists but cannot show movement: too few live
     * channels, too few keyframes, or every live channel holding one constant value.
     *
     * <p>Why this exists on top of {@link #isDeadPoseClip}: 火花 v1.0's {@code walk} is 2 rotation
     * channels on {@code LeftLeg}/{@code RightLeg} — real bones, so nothing is "dead" — with 2
     * keyframes at one fixed 0.83 rad. The controller plays it while walking and the model stands
     * still, which reads as "the mod is broken" and is indistinguishable from a clip that never
     * played. The upstream reference has the same hole (it only repairs a <em>missing</em> clip).</p>
     *
     * <p>Deliberately conservative: a clip with any changing channel is kept verbatim, because a
     * pack may animate one limb deliberately and gate the rest in Molang.</p>
     */
    public static boolean isDegenerateLocomotionClip(@Nullable ClipSpec clip, @Nullable String action,
                                              Set<String> bones) {
        if (clip == null || bones.isEmpty() || action == null || !LOCOMOTION_ACTIONS.contains(action)) {
            return false;
        }
        RawYsmModel.RawAnimation raw = clip.raw();
        if (raw == null || raw.boneAnimations == null || raw.boneAnimations.isEmpty()) {
            return true;
        }
        int liveChannels = 0;
        int liveKeyframes = 0;
        boolean anyVariation = false;
        for (RawYsmModel.RawBoneAnimation bone : raw.boneAnimations) {
            if (bone == null || bone.boneName == null || !bones.contains(bone.boneName)) {
                continue;
            }
            for (java.util.List<RawYsmModel.RawKeyframe> channel
                    : java.util.List.of(bone.rotation, bone.position, bone.scale)) {
                if (channel == null || channel.isEmpty()) {
                    continue;
                }
                liveChannels++;
                liveKeyframes += channel.size();
                if (channelVaries(channel)) {
                    anyVariation = true;
                }
            }
        }
        if (liveChannels == 0) {
            return false; // nothing live is handled by isDeadPoseClip
        }
        if (anyVariation) {
            return false;
        }
        return liveChannels <= DEGENERATE_MAX_CHANNELS || liveKeyframes <= DEGENERATE_MAX_KEYFRAMES;
    }

    /** Does this channel carry more than one distinct value (pre/post counted separately)? */
    private static boolean channelVaries(java.util.List<RawYsmModel.RawKeyframe> channel) {
        Object[] first = null;
        for (RawYsmModel.RawKeyframe key : channel) {
            if (key == null) {
                continue;
            }
            for (Object[] vector : new Object[][]{key.postData, key.hasPreData ? key.preData : null}) {
                if (vector == null) {
                    continue;
                }
                if (first == null) {
                    first = vector;
                    continue;
                }
                for (int i = 0; i < Math.min(first.length, vector.length); i++) {
                    if (componentDiffers(first[i], vector[i])) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Compares one authored vector component. Numbers compare numerically, because a pack writes
     * {@code 0} and {@code 0.0} in the same channel and a text comparison would call that movement —
     * which would keep a constant pose from being recognised as degenerate.
     */
    private static boolean componentDiffers(@Nullable Object left, @Nullable Object right) {
        if (left instanceof Number a && right instanceof Number b) {
            return Double.compare(a.doubleValue(), b.doubleValue()) != 0;
        }
        return !java.util.Objects.equals(String.valueOf(left), String.valueOf(right));
    }

    /**
     * True when every authored channel of {@code clip} targets a bone the compiled skeleton does not
     * define (and it carries no sound/particle instruction), i.e. the clip provably cannot move a bone.
     */
    public static boolean isDeadPoseClip(@Nullable ClipSpec clip, Set<String> bones) {
        if (clip == null || bones.isEmpty() || clip.isCoreBacked()) {
            return false;
        }
        RawYsmModel.RawAnimation raw = clip.raw();
        if (raw == null) {
            return false;
        }
        if (raw.soundEffects != null && !raw.soundEffects.isEmpty()) {
            return false;
        }
        int dead = 0;
        if (raw.boneAnimations != null) {
            for (RawYsmModel.RawBoneAnimation bone : raw.boneAnimations) {
                if (bone == null || bone.boneName == null || bone.boneName.isBlank()) {
                    continue;
                }
                if (bones.contains(bone.boneName)) {
                    return false;
                }
                if (countAuthoredChannels(bone) == 0) {
                    continue;
                }
                dead++;
            }
        }
        return dead > 0;
    }

    /**
     * Reports — and, when {@link #neutralizesInertClips()} is on, removes — the body of every clip
     * that {@link #isDeadPoseClip} accepts and whose variables no other clip mentions.
     *
     * <p>Neutralising rewrites the clip to keep only {@code animation_length} and {@code loop}, so
     * {@code query.all_animations_finished}, loop phase and state timing stay exactly as authored.
     * A clip whose variables are mentioned anywhere else is left untouched: a variable is a real
     * output channel even when the bone that reads it is gone.</p>
     */
    static void neutralizeInertClipBodies(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            @Nullable Skeleton skeleton,
            Map<String, ModelDocument.JsonValue> animEntries) {
        if (skeleton == null || skeleton.boneCount() == 0 || animEntries.isEmpty()
                || clipsByKey == null || clipsByKey.isEmpty()) {
            return;
        }
        Set<String> bones = new HashSet<>(skeleton.names());
        // A dead group is judged as a whole: 莉奈娅's two ribbon clips write each other's scratch
        // variables (ribbonphy_v_d, ribbonphy_player_r_new, …), so per-clip isolation would refuse
        // both while the pair is provably unread from outside.
        List<String> deadGroup = new ArrayList<>();
        Set<String> writtenByGroup = new java.util.LinkedHashSet<>();
        for (Map.Entry<String, ClipSpec> entry : clipsByKey.entrySet()) {
            String clipKey = entry.getKey();
            if (clipKey == null || clipKey.isBlank()) {
                continue;
            }
            ModelDocument.JsonValue json = animEntries.get(clipKey);
            if (json == null || !isDeadPoseClip(entry.getValue(), bones)
                    || carriesObservableInstruction(json)) {
                continue;
            }
            deadGroup.add(clipKey);
            writtenByGroup.addAll(writtenVariables(json));
        }
        if (deadGroup.isEmpty()) {
            return;
        }
        // Anything outside the group that mentions a group-produced variable keeps the group alive.
        boolean consumed = false;
        for (Map.Entry<String, ModelDocument.JsonValue> entry : animEntries.entrySet()) {
            if (writtenByGroup.isEmpty()) break;
            if (deadGroup.contains(entry.getKey())) {
                continue;
            }
            StringBuilder text = new StringBuilder(256);
            appendJsonText(entry.getValue(), text);
            for (String name : writtenByGroup) {
                if (mentionsVariable(text, name)) {
                    consumed = true;
                    break;
                }
            }
            if (consumed) {
                break;
            }
        }
        if (consumed) {
            return;
        }
        boolean apply = neutralizesInertClips();
        long savedChars = 0L;
        List<String> inert = new ArrayList<>();
        for (String clipKey : deadGroup) {
            ModelDocument.JsonValue json = animEntries.get(clipKey);
            savedChars += expressionCharacters(json);
            inert.add(clipKey);
            if (apply) {
                ModelDocument.JsonObject stripped = stripToTiming(json);
                if (stripped != null) {
                    animEntries.put(clipKey, stripped);
                }
            }
        }
        String safeIdentity = (identity == null || identity.isBlank()) ? "ysm:runtime" : identity;
        if (REPORTED_INERT_CLIPS.size() > REPORTED_INERT_CLIPS_LIMIT) {
            REPORTED_INERT_CLIPS.clear();
        }
        StringBuilder key = new StringBuilder(safeIdentity).append('\u0000').append(inert.size())
                .append('\u0000').append(apply);
        for (String clipKey : inert) {
            key.append('\u0000').append(clipKey);
        }
        if (!REPORTED_INERT_CLIPS.add(key.toString())) {
            return;
        }
        List<String> sample = inert.size() > 8 ? inert.subList(0, 8) : inert;
        YesSteveModel.LOGGER.warn("[SM-ANIM] {}: {} clip(s) drive only bones the skeleton does not define,"
                        + " and nothing outside them reads the {} variable(s) they write"
                        + " ({} Molang chars/step): {}{}{}",
                safeIdentity, inert.size(), writtenByGroup.size(), savedChars, sample,
                inert.size() > sample.size() ? "…" : "",
                apply ? " — bodies neutralised (sm.anim.neutralizeInertClips)"
                        : " — bodies kept; enable sm.anim.neutralizeInertClips to stop paying for them");
    }

    /**
     * Gives a standard action back its motion when the pack ships it empty (present but all
     * channels on unknown bones / a constant pose) or not at all.
     *
     * <p>Upstream YSM borrows the <em>default model's</em> clip here; that grafts a different body
     * onto the pack. SPM instead generates the motion against this pack's own skeleton — see
     * {@link EngineBasicActionClips}, whose channels are gated on {@code query.ground_speed} /
     * {@code query.vertical_speed} so a pack that uses one of these names as its rest state (莉奈娅's
     * {@code pre_parallel_1} plays {@code walk} while standing) stays still. Switch:
     * {@code GeneralConfig.ENGINE_BASIC_ACTION_FALLBACK} (settings → Performance, default on).</p>
     *
     * <p>Only {@link EngineBasicActionClips#PHYSICS_GATED_ACTIONS} may replace a clip that
     * <em>exists</em>: a substituted pose is composited per bone and therefore replaces the pose of
     * whichever slot plays it, so substituting a pose-only action (火花 plays {@code fly} from an
     * always-on {@code pre_parallel_2} placeholder state) overwrote the real walk cycle. Missing clips
     * are still filled for every action, because nothing can play a clip that does not exist.</p>
     */
    static void fillEmptyBasicActions(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            @Nullable Skeleton skeleton,
            Map<String, ModelDocument.JsonValue> animEntries) {
        fillEmptyBasicActions(identity, clipsByKey, skeleton, animEntries, Set.of(), null);
    }

    static void fillEmptyBasicActions(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            @Nullable Skeleton skeleton,
            Map<String, ModelDocument.JsonValue> animEntries,
            Set<String> controllerManagedActions,
            @Nullable String reportModelId) {
        if (skeleton == null || skeleton.boneCount() == 0 || !ConfigPolicies.engineBasicActionFallback()) {
            return;
        }
        // Single-clip documents are the per-clip sanitize probes, not a model's real clip set: every
        // other standard action would look absent and get regenerated for a throwaway document.
        if (clipsByKey != null && clipsByKey.size() <= 1) {
            return;
        }
        Set<String> bones = new HashSet<>(skeleton.names());
        List<String> filled = new ArrayList<>();
        for (String action : EngineBasicActionClips.ACTIONS) {
            ClipSpec authored = clipsByKey == null ? null : clipsByKey.get(action);
            if (authored != null && controllerManagedActions.contains(action)) {
                continue;
            }
            boolean empty = authored != null
                    ? EngineBasicActionClips.shouldFill(authored, action, bones)
                    : !animEntries.containsKey(action);
            if (!empty) {
                continue;
            }
            ModelDocument.JsonObject generated = EngineBasicActionClips.build(action, skeleton);
            if (generated == null) {
                continue;
            }
            animEntries.put(action, generated);
            filled.add(action);
        }
        if (filled.isEmpty()) {
            return;
        }
        String safeIdentity = (identity == null || identity.isBlank()) ? "ysm:runtime" : identity;
        String reportKey = (reportModelId == null || reportModelId.isBlank())
                ? safeIdentity
                : safeIdentity + "[" + reportModelId + "]";
        if (REPORTED_ENGINE_ACTIONS.size() > REPORTED_INERT_CLIPS_LIMIT) {
            REPORTED_ENGINE_ACTIONS.clear();
        }
        if (REPORTED_ENGINE_ACTIONS.add(reportKey)) {
            YesSteveModel.LOGGER.info("[SM-ANIM] {}: engine basic action(s) {} generated for the gaps the"
                    + " pack left (state-gated, this pack's skeleton only)", reportKey, filled);
        }
    }

    private static final Set<String> REPORTED_ENGINE_ACTIONS = ConcurrentHashMap.newKeySet();

    private static boolean mentionsVariable(StringBuilder text, String name) {
        int from = 0;
        while (true) {
            int at = text.indexOf(name, from);
            if (at < 0) {
                return false;
            }
            int before = at - 1;
            char prev = before >= 0 ? text.charAt(before) : '.';
            int after = at + name.length();
            char next = after < text.length() ? text.charAt(after) : ' ';
            boolean boundaryBefore = !(Character.isLetterOrDigit(prev) || prev == '_' || prev == '.');
            boolean boundaryAfter = !(Character.isLetterOrDigit(next) || next == '_');
            if (boundaryBefore && boundaryAfter) {
                return true;
            }
            from = at + 1;
        }
    }

    private static Set<String> writtenVariables(@Nullable ModelDocument.JsonValue value) {
        if (value == null) {
            return Set.of();
        }
        StringBuilder text = new StringBuilder(1024);
        appendJsonText(value, text);
        Set<String> names = new java.util.LinkedHashSet<>();
        java.util.regex.Matcher matcher = VARIABLE_WRITE.matcher(text);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }

    private static boolean carriesObservableInstruction(@Nullable ModelDocument.JsonValue value) {
        if (value == null) {
            return false;
        }
        StringBuilder text = new StringBuilder(256);
        appendJsonText(value, text);
        return OBSERVABLE_INSTRUCTION.matcher(text).find();
    }

    private static void appendJsonText(@Nullable ModelDocument.JsonValue value, StringBuilder sink) {
        if (value == null) {
            return;
        }
        if (value instanceof ModelDocument.JsonString text) {
            sink.append(text.value()).append('\n');
        } else if (value instanceof ModelDocument.JsonObject object) {
            for (ModelDocument.JsonValue child : object.values().values()) {
                appendJsonText(child, sink);
            }
        } else if (value instanceof ModelDocument.JsonArray array) {
            for (ModelDocument.JsonValue child : array.values()) {
                appendJsonText(child, sink);
            }
        } else if (value instanceof ModelDocument.JsonTimeline timeline) {
            sink.append(timeline.toString()).append('\n');
        }
    }

    private static long expressionCharacters(@Nullable ModelDocument.JsonValue value) {
        if (value == null) {
            return 0L;
        }
        StringBuilder text = new StringBuilder(1024);
        appendJsonText(value, text);
        return text.length();
    }

    /** Keeps the timing fields a state machine depends on and drops everything that evaluates. */
    private static @Nullable ModelDocument.JsonObject stripToTiming(@Nullable ModelDocument.JsonValue value) {
        if (!(value instanceof ModelDocument.JsonObject object)) {
            return null;
        }
        Map<String, ModelDocument.JsonValue> timing = new LinkedHashMap<>(2);
        ModelDocument.JsonValue length = object.values().get("animation_length");
        ModelDocument.JsonValue loop = object.values().get("loop");
        if (length != null) {
            timing.put("animation_length", length);
        }
        if (loop != null) {
            timing.put("loop", loop);
        }
        return timing.isEmpty() ? null : new ModelDocument.JsonObject(timing);
    }

    private static int countAuthoredChannels(RawYsmModel.RawBoneAnimation bone) {
        int authored = 0;
        if (!bone.rotation.isEmpty()) {
            authored++;
        }
        if (!bone.position.isEmpty()) {
            authored++;
        }
        if (!bone.scale.isEmpty()) {
            authored++;
        }
        return authored;
    }

    /**
     * Logs every requested clip that is missing from the compiled library.
     *
     * <p>The core reports a rejected animation only by throwing (or, in the bulk path, not throwing at
     * all while quietly leaving the clip out), so the host has to do the set difference itself. Each
     * {@code identity + clip} pair is logged once; {@code rejectionReasons} carries the per-clip
     * exception message captured by the fallback paths.</p>
     */
    private static void reportDroppedClips(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            @Nullable PoseAnimationLibrary library,
            Map<String, String> rejectionReasons) {
        if (library == null || clipsByKey == null || clipsByKey.isEmpty()) {
            return;
        }
        String safeIdentity = (identity == null || identity.isBlank()) ? "ysm:runtime" : identity;
        for (String clipKey : clipsByKey.keySet()) {
            if (clipKey == null || clipKey.isBlank()) {
                continue;
            }
            if (library.hasClip(clipKey)) {
                continue;
            }
            if (REPORTED_DROPPED_CLIPS.size() > REPORTED_DROPPED_CLIPS_LIMIT) {
                REPORTED_DROPPED_CLIPS.clear();
            }
            if (!REPORTED_DROPPED_CLIPS.add(safeIdentity + '\u0000' + clipKey)) {
                continue;
            }
            String reason = rejectionReasons.get(clipKey);
            YesSteveModel.LOGGER.warn(
                    "[SM-ANIM] Animation '{}' of '{}' was rejected by spm-core and is missing from the pose library{}"
                            + "; every controller entry that references it falls back to the empty pose",
                    clipKey, safeIdentity, reason == null ? "" : " (" + reason + ")");
        }
    }

    private static PoseAnimationLibrary compileTracked(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            Skeleton skeleton,
            BonePose bindPose,
            dev.spm.core.scene.AnimationDecodeLimits limits,
            Map<String, String> rejectionReasons,
            Set<String> controllerManagedActions,
            @Nullable String reportModelId) {
        try {
            ModelDocument doc = buildModelDocument(identity, clipsByKey, skeleton, bindPose, false, false,
                    null, controllerManagedActions, reportModelId);
            return PoseAnimationLibrary.fromModel(
                    doc,
                    new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                    limits);
        } catch (RuntimeException bulkFailure) {
            String bulkReason = "bulk decode failed: " + describe(bulkFailure);
            for (String clipKey : clipsByKey.keySet()) {
                if (clipKey != null && !clipKey.isBlank()) {
                    rejectionReasons.putIfAbsent(clipKey, bulkReason);
                }
            }
            // A resource-limit failure cannot be fixed by normalizing legacy syntax, so skip the
            // whole-document normalized retry (a 10 MB model costs a full re-decode) and go straight
            // to per-clip isolation.
            if (classifyFailure(bulkFailure) != ClipFailureKind.CAPACITY) {
                try {
                    ModelDocument normalizedDoc = buildModelDocument(identity, clipsByKey, skeleton, bindPose, true, false,
                            null, controllerManagedActions, reportModelId);
                    PoseAnimationLibrary normalizedLib = PoseAnimationLibrary.fromModel(
                            normalizedDoc,
                            new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                            limits);
                    YesSteveModel.LOGGER.warn(
                            "[SM-ANIM] Normalized legacy Molang in '{}' after bulk decode failure: {}",
                            identity, bulkFailure.getMessage());
                    return normalizedLib;
                } catch (RuntimeException ignored) {
                }
            }

            Map<String, ClipSpec> keptClips = new LinkedHashMap<>(clipsByKey.size());
            boolean useSanitized = false;
            for (Map.Entry<String, ClipSpec> entry : clipsByKey.entrySet()) {
                String clipKey = entry.getKey();
                ClipSpec clip = entry.getValue();
                if (clipKey == null || clipKey.isBlank() || clip == null) {
                    continue;
                }
                Map<String, ClipSpec> singleMap = Collections.singletonMap(clipKey, clip);
                try {
                    ModelDocument single = buildModelDocument(identity, singleMap, skeleton, bindPose, true, false);
                    PoseAnimationLibrary.fromModel(
                            single,
                            new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                            limits);
                    keptClips.put(clipKey, clip);
                    rejectionReasons.remove(clipKey);
                } catch (RuntimeException clipFailure) {
                    if (classifyFailure(clipFailure) == ClipFailureKind.CAPACITY) {
                        // 资源上限类：把超限表达式改写成 0 会得到一个「合法但错」的片段（通道被清零、
                        // hasClip 仍为 true，差集日志根本看不到）。宁可让片段消失，交给差集 WARN 报出来。
                        rejectCapacityClip(identity, clipKey, clip, clipFailure, limits, rejectionReasons);
                        continue;
                    }
                    try {
                        SanitizeReport report = new SanitizeReport();
                        ModelDocument singleSanitized = buildModelDocument(identity, singleMap, skeleton, bindPose, true, true, report);
                        PoseAnimationLibrary.fromModel(
                                singleSanitized,
                                new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                                limits);
                        keptClips.put(clipKey, clip);
                        useSanitized = true;
                        rejectionReasons.remove(clipKey);
                        reportSanitizedClip(identity, clipKey, clipFailure, report);
                    } catch (RuntimeException unrecoverable) {
                        rejectionReasons.put(clipKey, "sanitized decode failed: " + describe(unrecoverable));
                        YesSteveModel.LOGGER.warn(
                                "[SM-ANIM] Skipping unrecoverable animation '{}' in '{}': {}",
                                clipKey, identity, unrecoverable.getMessage());
                    }
                }
            }
            if (!keptClips.isEmpty()) {
                try {
                    ModelDocument filteredDoc = buildModelDocument(identity, keptClips, skeleton, bindPose, true, useSanitized,
                            null, controllerManagedActions, reportModelId);
                    return PoseAnimationLibrary.fromModel(
                            filteredDoc,
                            new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                            limits);
                } catch (RuntimeException sanitizedFailure) {
                    YesSteveModel.LOGGER.warn(
                            "[SM-ANIM] Sanitized clip batch failed for '{}' ({}); retrying with full sanitization",
                            identity, sanitizedFailure.getMessage());
                    try {
                        ModelDocument strictDoc = buildModelDocument(identity, keptClips, skeleton, bindPose, true, true,
                                null, controllerManagedActions, reportModelId);
                        return PoseAnimationLibrary.fromModel(
                                strictDoc,
                                new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                                limits);
                    } catch (RuntimeException fatal) {
                        YesSteveModel.LOGGER.warn("[SM-ANIM] Falling back to empty PoseAnimationLibrary for '{}'", identity, fatal);
                    }
                }
            }
            return PoseAnimationLibrary.fromModel(
                    emptyModelDocument(identity, skeleton, bindPose),
                    new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                    limits);
        }
    }

    /** Stable one-line description of a decode failure for the dropped-clip log. */
    private static String describe(Throwable error) {
        if (error == null) {
            return "unknown";
        }
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    // ---- 失败分流：资源上限（丢弃）vs 作者写错（清洗） ----

    /**
     * 片段解码失败的两种处置方式，按<b>失败类型</b>而不是按「清洗能不能过」决定。
     *
     * <p>背景（见本报告 v1 的遗留风险 3）：逐片段兜底的清洗路径会把任何编译不过的表达式替换成
     * {@code 0.0}。对作者写错的表达式这是有用的（片段还能播，只是那一条通道是常量）；但对
     * <b>资源上限</b>类失败（单表达式/累计字符数、key 数、脚本步数）就是灾难：超限表达式被清零后
     * 片段仍在库里、{@code hasClip == true}，差集日志看不到，表现出来正是「物理不生效但一切正常」。
     * 所以这里做硬分流：限额类直接丢弃（让片段从库里消失，由差集 WARN 报出来），只有作者写错类
     * 才走清洗。</p>
     */
    enum ClipFailureKind {
        /** 资源上限：丢弃片段。 */
        CAPACITY,
        /** 表达式/结构写错：清洗成常量后保留片段。 */
        AUTHOR
    }

    /**
     * 按核心异常类型判类，非 {@code MolangException} 时按消息文本兜底
     * （{@code limit exceeded} / {@code At most} / {@code CAPACITY} 视为限额类）。
     */
    static ClipFailureKind classifyFailure(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof MolangException molang) {
                return switch (molang.reason()) {
                    // 字符数 / key 数 / tokens / 脚本步数 / 嵌套深度：都是「这个片段的体量超过了内核预算」，
                    // 清零表达式不能让它变小，只会得到合法但错的片段。
                    case CAPACITY, STEPS, DEPTH -> ClipFailureKind.CAPACITY;
                    // 作者侧写错：语法、未知函数、不支持的字段、参数个数、非有限值、控制器环。
                    case SYNTAX, UNKNOWN_FUNCTION, UNSUPPORTED, ARITY, NON_FINITE, CONTROLLER_CYCLE ->
                            ClipFailureKind.AUTHOR;
                };
            }
        }
        String text = describe(failure);
        if (text.contains("limit exceeded") || text.contains("At most ") || text.contains("CAPACITY")) {
            return ClipFailureKind.CAPACITY;
        }
        // Unknown failures keep the historical sanitize attempt: it either fixes the clip or the
        // sanitized path fails too and the clip is reported as unrecoverable.
        return ClipFailureKind.AUTHOR;
    }

    private static final Set<String> REPORTED_CAPACITY_DROPS = ConcurrentHashMap.newKeySet();
    private static final Set<String> REPORTED_SANITIZED_CLIPS = ConcurrentHashMap.newKeySet();
    private static final int REPORTED_CLIP_LOGS_LIMIT = 8192;

    /**
     * 限额类失败：把片段从库里摘掉，并把「哪个片段、最长表达式多长、上限多少」写进 WARN 与差集原因。
     */
    private static void rejectCapacityClip(String identity,
                                          String clipKey,
                                          ClipSpec clip,
                                          RuntimeException failure,
                                          dev.spm.core.scene.AnimationDecodeLimits limits,
                                          Map<String, String> rejectionReasons) {
        int longest = longestExpressionLength(clip);
        rejectionReasons.put(clipKey, "capacity: " + describe(failure)
                + " [longest expression " + longest + " chars, single-expression limit "
                + limits.maximumExpressionCharacters() + "]");
        if (!shouldReport(REPORTED_CAPACITY_DROPS, identity, clipKey)) {
            return;
        }
        YesSteveModel.LOGGER.warn("{}", capacityDropWarningText(identity, clipKey, clip, failure, limits));
    }

    private static void reportSanitizedClip(String identity,
                                            String clipKey,
                                            RuntimeException failure,
                                            SanitizeReport report) {
        if (!shouldReport(REPORTED_SANITIZED_CLIPS, identity, clipKey)) {
            return;
        }
        YesSteveModel.LOGGER.warn("{}", sanitizedClipWarningText(identity, clipKey, failure, report));
    }

    private static boolean shouldReport(Set<String> reported, String identity, String clipKey) {
        String safeIdentity = (identity == null || identity.isBlank()) ? "ysm:runtime" : identity;
        if (reported.size() > REPORTED_CLIP_LOGS_LIMIT) {
            reported.clear();
        }
        return reported.add(safeIdentity + '\u0000' + clipKey);
    }

    /** 限额类 WARN 的正文（独立成方法：日志文本可被单元测试直接断言）。 */
    static String capacityDropWarningText(String identity,
                                          String clipKey,
                                          ClipSpec clip,
                                          Throwable failure,
                                          dev.spm.core.scene.AnimationDecodeLimits limits) {
        String safeIdentity = (identity == null || identity.isBlank()) ? "ysm:runtime" : identity;
        return "[SM-ANIM] Dropping animation '" + clipKey + "' of '" + safeIdentity
                + "': spm-core rejected it on a resource limit (" + describe(failure) + "); longest expression "
                + "in this clip=" + longestExpressionLength(clip) + " chars, single-expression limit="
                + limits.maximumExpressionCharacters() + ", total-expression limit="
                + limits.maximumTotalExpressionCharacters()
                + ". Replacing an over-limit expression with 0 would keep a valid-but-wrong clip, so the clip "
                + "is dropped and every controller entry that references it falls back to the empty pose";
    }

    /** 作者写错类 WARN 的正文：必须能看出是哪个片段、哪条骨骼通道、什么表达式。 */
    static String sanitizedClipWarningText(String identity,
                                           String clipKey,
                                           Throwable failure,
                                           SanitizeReport report) {
        String safeIdentity = (identity == null || identity.isBlank()) ? "ysm:runtime" : identity;
        StringBuilder text = new StringBuilder(192);
        text.append("[SM-ANIM] Sanitized animation '").append(clipKey).append("' in '").append(safeIdentity)
                .append("' after a Core decode error: ").append(describe(failure));
        if (report == null || report.total() == 0) {
            text.append("; no expression was replaced (the failure came from the document structure or events)");
            return text.toString();
        }
        text.append("; ").append(report.total()).append(" expression(s) replaced with 0");
        List<SanitizedExpression> replaced = report.replaced();
        if (replaced.isEmpty()) {
            return text.toString();
        }
        text.append(", first: ").append(replaced.getFirst().describe());
        if (report.total() > 1) {
            text.append(" (+").append(report.total() - 1).append(" more)");
        }
        return text.toString();
    }

    /**
     * 这个片段里最长的一条表达式源码长度（字符）。用于「限额类丢弃」日志：没有它，日志只能给出
     * 核心报的那一条，无法看出是整段通道超限还是只有某一条超限。
     */
    static int longestExpressionLength(ClipSpec clip) {
        if (clip == null || clip.raw() == null) {
            return 0;
        }
        RawYsmModel.RawAnimation raw = clip.raw();
        int longest = Math.max(lengthOf(raw.blendWeight), lengthOf(raw.animTimeUpdate));
        if (raw.boneAnimations != null) {
            for (RawYsmModel.RawBoneAnimation bone : raw.boneAnimations) {
                longest = Math.max(longest, longestIn(bone.rotation));
                longest = Math.max(longest, longestIn(bone.position));
                longest = Math.max(longest, longestIn(bone.scale));
            }
        }
        if (raw.timelineEvents != null) {
            for (RawYsmModel.RawTimelineEvent event : raw.timelineEvents) {
                for (String expression : event.events) {
                    longest = Math.max(longest, lengthOf(expression));
                }
            }
        }
        return longest;
    }

    private static int longestIn(List<RawYsmModel.RawKeyframe> frames) {
        int longest = 0;
        if (frames == null) {
            return 0;
        }
        for (RawYsmModel.RawKeyframe frame : frames) {
            if (frame == null) {
                continue;
            }
            longest = Math.max(longest, longestIn(frame.postData));
            longest = Math.max(longest, longestIn(frame.preData));
        }
        return longest;
    }

    private static int longestIn(Object[] data) {
        int longest = 0;
        if (data == null) {
            return 0;
        }
        for (Object value : data) {
            if (value instanceof String text) {
                longest = Math.max(longest, text.length());
            }
        }
        return longest;
    }

    private static int lengthOf(Object value) {
        return value instanceof String text ? text.length() : 0;
    }

    /** 清洗报告里的一条：哪个片段、哪条骨骼通道、被替换掉的表达式前 80 字符。 */
    record SanitizedExpression(String clip, String bone, String channel, String source) {
        String describe() {
            String location = (bone == null || bone.isBlank()) ? channel : bone + "." + channel;
            return "'" + clip + "' " + location + " = '" + source + "'";
        }
    }

    /** 当前正在清洗的位置（片段 / 骨骼 / 通道），用于把 {@code 0.0} 替换追到具体通道。 */
    record SanitizeScope(String clip, String bone, String channel) {
    }

    /** 一次清洗批次里被替换成 0 的表达式（最多保留 32 条，够定位问题）。 */
    static final class SanitizeReport {
        private static final int MAX_ENTRIES = 32;
        private final List<SanitizedExpression> replaced = new ArrayList<>();
        private int total;

        void record(@Nullable SanitizeScope scope, String source) {
            this.total++;
            if (scope == null || this.replaced.size() >= MAX_ENTRIES) {
                return;
            }
            this.replaced.add(new SanitizedExpression(scope.clip(), scope.bone(), scope.channel(),
                    truncate(source, 80)));
        }

        List<SanitizedExpression> replaced() {
            return List.copyOf(this.replaced);
        }

        int total() {
            return this.total;
        }
    }

    private static String truncate(String text, int limit) {
        if (text == null) {
            return "";
        }
        return text.length() <= limit ? text : text.substring(0, limit) + "…";
    }

    private static ModelDocument emptyModelDocument(String identity, Skeleton skeleton, BonePose bindPose) {
        String safeId = (identity == null || identity.isBlank()) ? "ysm:runtime" : identity;
        return new ModelDocument(safeId, "ysm-runtime", skeleton, List.of(), bindPose, List.of(), List.of(),
                new ModelDocument.JsonObject(Map.of()));
    }

    private static ModelDocument buildModelDocument(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            Skeleton skeleton,
            BonePose bindPose,
            boolean normalizeLegacy,
            boolean sanitizeInvalidExpressions) {
        return buildModelDocument(identity, clipsByKey, skeleton, bindPose, normalizeLegacy,
                sanitizeInvalidExpressions, null);
    }

    private static ModelDocument buildModelDocument(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            Skeleton skeleton,
            BonePose bindPose,
            boolean normalizeLegacy,
            boolean sanitizeInvalidExpressions,
            @Nullable SanitizeReport sanitizeReport) {
        return buildModelDocument(identity, clipsByKey, skeleton, bindPose, normalizeLegacy,
                sanitizeInvalidExpressions, sanitizeReport, Set.of(), null);
    }

    private static ModelDocument buildModelDocument(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            Skeleton skeleton,
            BonePose bindPose,
            boolean normalizeLegacy,
            boolean sanitizeInvalidExpressions,
            @Nullable SanitizeReport sanitizeReport,
            Set<String> controllerManagedActions,
            @Nullable String reportModelId) {
        Map<String, ModelDocument.JsonValue> animEntries = new LinkedHashMap<>(clipsByKey.size() + 1);
        for (Map.Entry<String, ClipSpec> entry : clipsByKey.entrySet()) {
            if (animEntries.size() >= 1024) {
                break;
            }
            String clipKey = entry.getKey();
            ClipSpec clip = entry.getValue();
            if (clipKey == null || clipKey.isBlank() || clip == null) {
                continue;
            }
            animEntries.put(clipKey, rawAnimationToJson(clip.raw(), normalizeLegacy, sanitizeInvalidExpressions,
                    clipKey, sanitizeReport, !clip.isCoreBacked()));
        }
        neutralizeInertClipBodies(identity, clipsByKey, skeleton, animEntries);
        fillEmptyBasicActions(identity, clipsByKey, skeleton, animEntries, controllerManagedActions, reportModelId);
        // Bedrock / YSM controllers frequently reference implicit "empty" state clip.
        // Give it explicit zero duration so query.all_animations_finished is not pinned to 0.0 forever.
        if (animEntries.size() < 1024) {
            animEntries.putIfAbsent("empty", new ModelDocument.JsonObject(Map.of(
                    "animation_length", new ModelDocument.JsonNumber(0.0),
                    "loop", new ModelDocument.JsonString("play_once"))));
        }
        Map<String, ModelDocument.JsonValue> root = new LinkedHashMap<>();
        root.put("animations", new ModelDocument.JsonObject(animEntries));
        String safeId = (identity == null || identity.isBlank()) ? "ysm:runtime" : identity;
        return new ModelDocument(safeId, "ysm-runtime", skeleton, List.of(), bindPose, List.of(), List.of(),
                new ModelDocument.JsonObject(root));
    }

    private static ModelDocument.JsonObject rawAnimationToJson(
            RawYsmModel.RawAnimation ra,
            boolean normalizeLegacy,
            boolean sanitizeInvalid) {
        return rawAnimationToJson(ra, normalizeLegacy, sanitizeInvalid, null, null);
    }

    private static ModelDocument.JsonObject rawAnimationToJson(
            RawYsmModel.RawAnimation ra,
            boolean normalizeLegacy,
            boolean sanitizeInvalid,
            @Nullable String clipKey,
            @Nullable SanitizeReport report) {
        return rawAnimationToJson(ra, normalizeLegacy, sanitizeInvalid, clipKey, report, true);
    }

    private static ModelDocument.JsonObject rawAnimationToJson(
            RawYsmModel.RawAnimation ra,
            boolean normalizeLegacy,
            boolean sanitizeInvalid,
            @Nullable String clipKey,
            @Nullable SanitizeReport report,
            boolean includeCues) {
        Map<String, ModelDocument.JsonValue> map = new LinkedHashMap<>();
        if (Float.isInfinite(ra.length)) {
            map.put("animation_length", new ModelDocument.JsonString("Infinity"));
        } else if (Float.isFinite(ra.length) && ra.length >= 0.0f) {
            map.put("animation_length", new ModelDocument.JsonNumber(ra.length));
        }
        String loop = switch (ra.loopMode) {
            case 1 -> "loop";
            case 3 -> "hold_on_last_frame";
            default -> "play_once";
        };
        map.put("loop", new ModelDocument.JsonString(loop));

        // 内核 1.3.6 起 PoseAnimationLibrary 会真的按 anim_time_update 改写键求值时间（缺省时逐位零回归）。
        // 宿主只要把作者原文透传过去，delta_time 由求值时的 MolangContext 提供。
        if (ra.animTimeUpdate != null && !ra.animTimeUpdate.isBlank()) {
            map.put("anim_time_update", safeExprJson(ra.animTimeUpdate, normalizeLegacy, sanitizeInvalid,
                    report, new SanitizeScope(clipKey, "", "anim_time_update")));
        }

        if (ra.blendWeight instanceof Number n && Double.isFinite(n.doubleValue())) {
            map.put("blend_weight", new ModelDocument.JsonNumber(n.doubleValue()));
        } else if (ra.blendWeight instanceof String s && !s.isBlank()) {
            map.put("blend_weight", safeExprJson(s, normalizeLegacy, sanitizeInvalid,
                    report, new SanitizeScope(clipKey, "", "blend_weight")));
        }

        if (ra.boneAnimations != null && !ra.boneAnimations.isEmpty()) {
            Map<String, ModelDocument.JsonValue> bonesMap = new LinkedHashMap<>();
            for (RawYsmModel.RawBoneAnimation ba : ra.boneAnimations) {
                if (ba.boneName == null || ba.boneName.isBlank()) {
                    continue;
                }
                Map<String, ModelDocument.JsonValue> channels = new LinkedHashMap<>();
                if (!ba.rotation.isEmpty()) {
                    channels.put("rotation", keyframesToJson(ba.rotation, normalizeLegacy, sanitizeInvalid,
                            report, new SanitizeScope(clipKey, ba.boneName, "rotation")));
                }
                if (!ba.position.isEmpty()) {
                    channels.put("position", keyframesToJson(ba.position, normalizeLegacy, sanitizeInvalid,
                            report, new SanitizeScope(clipKey, ba.boneName, "position")));
                }
                if (!ba.scale.isEmpty()) {
                    channels.put("scale", keyframesToJson(ba.scale, normalizeLegacy, sanitizeInvalid,
                            report, new SanitizeScope(clipKey, ba.boneName, "scale")));
                }
                if (!channels.isEmpty()) {
                    bonesMap.put(ba.boneName, new ModelDocument.JsonObject(channels));
                }
            }
            if (!bonesMap.isEmpty()) {
                map.put("bones", new ModelDocument.JsonObject(bonesMap));
            }
        }

        if (includeCues && ra.soundEffects != null && !ra.soundEffects.isEmpty()) {
            Map<String, ModelDocument.JsonValue> sfxMap = new LinkedHashMap<>();
            for (RawYsmModel.RawSoundEffect sfx : ra.soundEffects) {
                if (sfx.effectName == null || sfx.effectName.isBlank()) {
                    continue;
                }
                String key = formatTimeKey(sfx.timestamp);
                sfxMap.putIfAbsent(key, new ModelDocument.JsonObject(
                        Map.of("effect", new ModelDocument.JsonString(sfx.effectName))));
            }
            if (!sfxMap.isEmpty()) {
                map.put("sound_effects", new ModelDocument.JsonObject(sfxMap));
            }
        }

        if (includeCues && ra.timelineEvents != null && !ra.timelineEvents.isEmpty()) {
            Map<String, List<ModelDocument.JsonValue>> timelineByTime = new LinkedHashMap<>();
            Map<String, List<ModelDocument.JsonValue>> particlesByTime = new LinkedHashMap<>();
            boolean clampLoopTimeline = ra.loopMode == 1 && Float.isFinite(ra.length) && ra.length > 0.0f;
            float maxLoopEventTime = clampLoopTimeline ? Math.max(0.0f, ra.length - Math.min(1.0e-4f, ra.length * 0.01f)) : Float.POSITIVE_INFINITY;
            for (RawYsmModel.RawTimelineEvent tl : ra.timelineEvents) {
                float eventTime = tl.timestamp;
                if (clampLoopTimeline && Float.isFinite(eventTime) && eventTime >= ra.length) {
                    eventTime = maxLoopEventTime;
                }
                String timeKey = formatTimeKey(eventTime);
                for (String event : joinTimelineBlocks(tl.events)) {
                    if (event == null || event.isBlank()) {
                        continue;
                    }
                    ModelDocument.JsonObject particleObj = tryDecodeLoweredParticle(event, normalizeLegacy, sanitizeInvalid);
                    if (particleObj != null) {
                        particlesByTime.computeIfAbsent(timeKey, k -> new ArrayList<>()).add(particleObj);
                    } else {
                        String normalizedTimeline = normalizeLegacy
                                ? sanitizeTimelineScript(event, sanitizeInvalid, report,
                                        new SanitizeScope(clipKey, "", "timeline"))
                                : event;
                        if (normalizedTimeline != null && !normalizedTimeline.isBlank()) {
                            timelineByTime.computeIfAbsent(timeKey, k -> new ArrayList<>())
                                    .add(new ModelDocument.JsonString(normalizedTimeline));
                        }
                    }
                }
            }
            if (!particlesByTime.isEmpty()) {
                Map<String, ModelDocument.JsonValue> pMap = new LinkedHashMap<>();
                for (var entry : particlesByTime.entrySet()) {
                    pMap.put(entry.getKey(), entry.getValue().size() == 1
                            ? entry.getValue().getFirst()
                            : new ModelDocument.JsonArray(entry.getValue()));
                }
                map.put("particle_effects", new ModelDocument.JsonObject(pMap));
            }
            if (!timelineByTime.isEmpty()) {
                Map<String, ModelDocument.JsonValue> tMap = new LinkedHashMap<>();
                for (var entry : timelineByTime.entrySet()) {
                    tMap.put(entry.getKey(), new ModelDocument.JsonArray(entry.getValue()));
                }
                map.put("timeline", new ModelDocument.JsonObject(tMap));
            }
        }
        return new ModelDocument.JsonObject(map);
    }

    private static ModelDocument.JsonValue keyframesToJson(
            List<RawYsmModel.RawKeyframe> frames,
            boolean normalizeLegacy,
            boolean sanitizeInvalid) {
        return keyframesToJson(frames, normalizeLegacy, sanitizeInvalid, null, null);
    }

    private static ModelDocument.JsonValue keyframesToJson(
            List<RawYsmModel.RawKeyframe> frames,
            boolean normalizeLegacy,
            boolean sanitizeInvalid,
            @Nullable SanitizeReport report,
            @Nullable SanitizeScope scope) {
        Map<String, ModelDocument.JsonValue> map = new LinkedHashMap<>(frames.size());
        boolean hasExplicitZero = false;
        for (RawYsmModel.RawKeyframe rk : frames) {
            if (Float.isFinite(rk.timestamp) && rk.timestamp == 0.0f) {
                hasExplicitZero = true;
                break;
            }
        }
        for (RawYsmModel.RawKeyframe rk : frames) {
            if ((!Float.isFinite(rk.timestamp) || rk.timestamp < 0.0f) && hasExplicitZero) {
                // Do not let a negative timestamp clamp to "0" and evict an explicit t=0 keyframe.
                continue;
            }
            String timeKey = formatTimeKey(rk.timestamp);
            // Deduplicate colliding timestamps consistently with TreeMap ordering.
            if (map.containsKey(timeKey)) {
                continue;
            }
            String lerpMode = switch (rk.interpolationMode) {
                case RawYsmModel.RawKeyframe.INTERPOLATION_STEP -> "step";
                case RawYsmModel.RawKeyframe.INTERPOLATION_CATMULLROM -> "catmullrom";
                default -> "linear";
            };
            Map<String, ModelDocument.JsonValue> entry = new LinkedHashMap<>(4);
            if (rk.hasPreData) {
                entry.put("pre", vectorToJson(rk.preData, normalizeLegacy, sanitizeInvalid, report, scope));
                entry.put("post", vectorToJson(rk.postData, normalizeLegacy, sanitizeInvalid, report, scope));
            } else {
                entry.put("vector", vectorToJson(rk.postData, normalizeLegacy, sanitizeInvalid, report, scope));
            }
            if (!"linear".equals(lerpMode)) {
                entry.put("lerp_mode", new ModelDocument.JsonString(lerpMode));
            }
            map.put(timeKey, new ModelDocument.JsonObject(entry));
        }
        return new ModelDocument.JsonObject(map);
    }

    private static ModelDocument.JsonValue vectorToJson(
            Object[] data,
            boolean normalizeLegacy,
            boolean sanitizeInvalid) {
        return vectorToJson(data, normalizeLegacy, sanitizeInvalid, null, null);
    }

    private static ModelDocument.JsonValue vectorToJson(
            Object[] data,
            boolean normalizeLegacy,
            boolean sanitizeInvalid,
            @Nullable SanitizeReport report,
            @Nullable SanitizeScope scope) {
        if (data == null || data.length < 3) {
            return new ModelDocument.JsonVector3(0.0f, 0.0f, 0.0f);
        }
        if (data[0] instanceof Number x && data[1] instanceof Number y && data[2] instanceof Number z
                && Float.isFinite(x.floatValue()) && Float.isFinite(y.floatValue()) && Float.isFinite(z.floatValue())) {
            return new ModelDocument.JsonVector3(x.floatValue(), y.floatValue(), z.floatValue());
        }
        List<ModelDocument.JsonValue> list = new ArrayList<>(3);
        for (int i = 0; i < 3; i++) {
            Object v = data[i];
            if (v instanceof Number n && Double.isFinite(n.doubleValue())) {
                list.add(new ModelDocument.JsonNumber(n.doubleValue()));
            } else if (v instanceof String s && !s.isBlank()) {
                Double value = constantChannel(s);
                list.add(value != null ? new ModelDocument.JsonNumber(value)
                        : safeExprJson(s, normalizeLegacy, sanitizeInvalid, report, scope));
            } else {
                list.add(new ModelDocument.JsonNumber(0.0));
            }
        }
        return new ModelDocument.JsonArray(list);
    }

    // Large rigs encode their rest offsets as thousands of arithmetic expressions.
    // Only fold numeric literals and pure arithmetic, never host calls or variable reads.
    private static final java.util.regex.Pattern CONSTANT_CHANNEL =
            java.util.regex.Pattern.compile("(?:[0-9.()+*/,\\s-]|math\\.pow)++");

    static @Nullable Double constantChannel(String source) {
        if (source.length() > 96 || !CONSTANT_CHANNEL.matcher(source).matches()) return null;
        ScriptBudget budget = new ScriptBudget(512, 64, new CancellationToken());
        try {
            var ctx = new dev.spm.core.scene.MolangContext(Map.of(), Map.of(), Map.of(), budget);
            double value = dev.spm.core.scene.MolangProgram.compile(source).evaluate(ctx);
            return Double.isFinite(value) ? value : null;
        } catch (RuntimeException invalid) {
            return null;
        } finally {
            budget.releaseThreadState();
        }
    }

    private static ModelDocument.JsonValue safeExprJson(
            String source,
            boolean normalizeLegacy,
            boolean sanitizeInvalid) {
        return safeExprJson(source, normalizeLegacy, sanitizeInvalid, null, null);
    }

    private static ModelDocument.JsonValue safeExprJson(
            String source,
            boolean normalizeLegacy,
            boolean sanitizeInvalid,
            @Nullable SanitizeReport report,
            @Nullable SanitizeScope scope) {
        String prepared = normalizeLegacy ? normalizeLegacyMolang(source) : source;
        if (!sanitizeInvalid) {
            return new ModelDocument.JsonString(prepared);
        }
        HostMolangScript compiled = HostMolangScript.compile(prepared);
        if (compiled.parsedSuccessfully()) {
            return new ModelDocument.JsonString(prepared);
        }
        // 只有「作者写错」类失败才允许走到这里（限额类片段在 compileTracked 里已被丢弃）；
        // 记下来，让 WARN 能指到具体是有骨骼通道、被换成了常量 0。
        if (report != null) {
            report.record(scope, source);
        }
        return new ModelDocument.JsonNumber(0.0);
    }

    // Some YSM exporters split a conditional across entries at the same timestamp.
    static List<String> joinTimelineBlocks(List<String> lines) {
        if (lines.size() < 2) return lines;
        List<String> result = new ArrayList<>();
        int start = 0, depth = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line == null) continue;
            boolean quoted = false;
            for (int j = 0; j < line.length(); j++) {
                char ch = line.charAt(j);
                if (quoted && ch == '\\') { j++; continue; }
                if (ch == '\'') quoted = !quoted;
                if (quoted) continue;
                if (ch == '{') depth++;
                if (ch == '}' && depth > 0) depth--;
            }
            if (depth == 0) {
                result.add(start == i ? line : String.join("\n", lines.subList(start, i + 1).stream().filter(java.util.Objects::nonNull).toList()));
                start = i + 1;
            }
        }
        result.addAll(lines.subList(start, lines.size()));
        return result;
    }

    private static @Nullable String sanitizeTimelineScript(String source, boolean sanitizeInvalid) {
        return sanitizeTimelineScript(source, sanitizeInvalid, null, null);
    }

    /**
     * Test seam for {@link #sanitizeTimelineScript(String, boolean, SanitizeReport, SanitizeScope)}.
     *
     * <p>Package-private so a regression test can assert the per-statement salvage behaviour without
     * building a whole model document: when the joined script is rejected by spm-core, the statements
     * that compile on their own must survive.</p>
     */
    static @Nullable String sanitizeTimelineScriptForTest(String source, boolean sanitizeInvalid) {
        return sanitizeTimelineScript(source, sanitizeInvalid, null, null);
    }

    private static @Nullable String sanitizeTimelineScript(
            String source,
            boolean sanitizeInvalid,
            @Nullable SanitizeReport report,
            @Nullable SanitizeScope scope) {
        if (source == null || source.isBlank()) {
            return null;
        }
        List<String> statements = splitStatements(source);
        StringBuilder out = new StringBuilder();
        for (String rawStmt : statements) {
            String trimmed = rawStmt.trim();
            if (trimmed.isEmpty() || isLegacyFoldMarker(trimmed)) {
                continue;
            }
            String normalized = normalizeLegacyMolang(trimmed);
            if (normalized.isBlank() || isLegacyFoldMarker(normalized)) {
                continue;
            }
            if (sanitizeInvalid && !HostMolangScript.compile(normalized).parsedSuccessfully()) {
                if (report != null) {
                    report.record(scope, trimmed);
                }
                continue;
            }
            if (!out.isEmpty()) {
                out.append('\n');
            }
            out.append(normalized);
            if (!normalized.endsWith(";")) {
                out.append(';');
            }
        }
        if (out.isEmpty()) {
            return null;
        }
        // Whole-script verification. spm-core parses a timeline script as ONE sequence
        // (MolangProgram.Parser#sequence) and throws on the first bad statement, so a script whose
        // individual statements all compile can still be rejected when the join itself is invalid
        // (stray token, unterminated quote spanning statements, ...). In that case the clip would be
        // dropped wholesale and everything it drives silently stops -- which is exactly how a single
        // authoring typo turned into "the hair physics never runs".
        //
        // Instead of letting the whole clip die, keep only the statements that compile on their own
        // and drop the rest with one report entry. That is the same tolerance the per-statement pass
        // above applies, just extended to the joined form.
        String joined = out.toString();
        if (sanitizeInvalid && !HostMolangScript.compile(joined).parsedSuccessfully()) {
            StringBuilder salvaged = new StringBuilder();
            for (String rawStmt : statements) {
                String trimmed = rawStmt.trim();
                if (trimmed.isEmpty() || isLegacyFoldMarker(trimmed)) {
                    continue;
                }
                String normalized = normalizeLegacyMolang(trimmed);
                if (normalized.isBlank() || isLegacyFoldMarker(normalized)) {
                    continue;
                }
                String candidate = normalized.endsWith(";") ? normalized : normalized + ";";
                if (!HostMolangScript.compile(candidate).parsedSuccessfully()) {
                    continue;
                }
                if (!salvaged.isEmpty()) {
                    salvaged.append('\n');
                }
                salvaged.append(candidate);
            }
            if (salvaged.isEmpty()) {
                return null;
            }
            if (report != null) {
                report.record(scope, joined);
            }
            return salvaged.toString();
        }
        return joined;
    }

    private static boolean isLegacyFoldMarker(String stmt) {
        // Blockbench / YSM timeline collapsible group markers (`[;`, `];`, `['name';`)
        // and standalone string-literal comment lines (`'...';`, even with unescaped inner `'`).
        // Standalone editor labels ending in zero-width space are not executable.
        if (stmt.endsWith("\u200B") && stmt.codePoints().allMatch(Character::isJavaIdentifierPart)) return true;
        if ("[".equals(stmt) || "]".equals(stmt) || stmt.startsWith("[")) {
            return true;
        }
        return stmt.startsWith("'") && (stmt.endsWith("'") || stmt.endsWith("';"));
    }

    private static List<String> splitStatements(String source) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        // Braces are part of the language now: `cond ? { a; b; } : { c; }` and `loop(2, { ... })`
        // carry semicolons of their own. Splitting on them cut the author's block conditional in the
        // middle, so every fragment failed to compile and the whole authored script (for example the
        // ribbon physics YSM models ship in their timelines) was dropped or salvaged into gibberish.
        int braceDepth = 0;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\'' && (i == 0 || source.charAt(i - 1) != '\\')) {
                inQuotes = !inQuotes;
            }
            if (!inQuotes) {
                if (c == '{') {
                    braceDepth++;
                } else if (c == '}' && braceDepth > 0) {
                    braceDepth--;
                }
            }
            if (c == ';' && !inQuotes && braceDepth == 0) {
                out.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            out.add(current.toString());
        }
        return out;
    }

    static String normalizeLegacyMolang(String source) {
        if (source == null || source.isBlank()) {
            return source == null ? "" : source;
        }
        String s = replaceOutsideSingleQuotes(source, true);
        // Balance parentheses per `;`-delimited statement.
        List<String> stmts = splitStatements(s);
        if (stmts.size() <= 1) {
            String balanced = balanceParens(s);
            return source.endsWith(";") && !balanced.trim().endsWith(";") ? balanced + ";" : balanced;
        }
        StringBuilder rebuilt = new StringBuilder(s.length() + 8);
        for (int idx = 0; idx < stmts.size(); idx++) {
            String balanced = balanceParens(stmts.get(idx).trim());
            if (balanced.isEmpty()) {
                continue;
            }
            if (!rebuilt.isEmpty()) {
                rebuilt.append(";\n");
            }
            rebuilt.append(balanced);
        }
        if (source.trim().endsWith(";") && !rebuilt.isEmpty() && rebuilt.charAt(rebuilt.length() - 1) != ';') {
            rebuilt.append(';');
        }
        return rebuilt.toString();
    }

    private static String replaceOutsideSingleQuotes(String source, boolean replaceEntitiesAndPlaceholders) {
        StringBuilder out = new StringBuilder(source.length());
        boolean inQuotes = false;
        int len = source.length();
        for (int i = 0; i < len; ) {
            char c = source.charAt(i);
            if (c == '\'' && (i == 0 || source.charAt(i - 1) != '\\')) {
                inQuotes = !inQuotes;
                out.append(c);
                i++;
                continue;
            }
            if (inQuotes || !replaceEntitiesAndPlaceholders) {
                out.append(c);
                i++;
                continue;
            }
            // Older exporters omit multiplication between numeric literals and groups.
            if (c == '(' && i > 0 && Character.isDigit(source.charAt(i - 1))) {
                int start = i - 1;
                while (start > 0 && (Character.isDigit(source.charAt(start - 1)) || source.charAt(start - 1) == '.')) start--;
                if (start == 0 || !Character.isJavaIdentifierPart(source.charAt(start - 1))) out.append('*');
            }
            if (c == '&') {
                if (regionMatchesIgnoreCase(source, i, "&lt;=")) { out.append("<="); i += 5; continue; }
                if (regionMatchesIgnoreCase(source, i, "&gt;=")) { out.append(">="); i += 5; continue; }
                if (regionMatchesIgnoreCase(source, i, "&lt=")) { out.append("<="); i += 4; continue; }
                if (regionMatchesIgnoreCase(source, i, "&gt=")) { out.append(">="); i += 4; continue; }
                if (regionMatchesIgnoreCase(source, i, "&lt;")) { out.append('<'); i += 4; continue; }
                if (regionMatchesIgnoreCase(source, i, "&gt;")) { out.append('>'); i += 4; continue; }
                if (regionMatchesIgnoreCase(source, i, "&lt")) { out.append('<'); i += 3; continue; }
                if (regionMatchesIgnoreCase(source, i, "&gt")) { out.append('>'); i += 3; continue; }
                if (regionMatchesIgnoreCase(source, i, "&amp;&amp;")) { out.append("&&"); i += 10; continue; }
                if (regionMatchesIgnoreCase(source, i, "&amp&amp")) { out.append("&&"); i += 8; continue; }
                if (regionMatchesIgnoreCase(source, i, "&amp;")) { out.append('&'); i += 5; continue; }
                if (regionMatchesIgnoreCase(source, i, "&amp")) { out.append('&'); i += 4; continue; }
            }
            if (c == '{') {
                int close = source.indexOf('}', i + 1);
                if (close > i + 1 && close - i <= 24) {
                    boolean isPlaceholder = true;
                    for (int j = i + 1; j < close; j++) {
                        char pc = source.charAt(j);
                        if (!Character.isLetterOrDigit(pc) && pc != '_') {
                            isPlaceholder = false;
                            break;
                        }
                    }
                    if (isPlaceholder) {
                        out.append('0');
                        i = close + 1;
                        continue;
                    }
                }
            }
            if ((c == 'N' || c == 'n') && i + 3 <= len && regionMatchesIgnoreCase(source, i, "NaN")) {
                char prev = i > 0 ? source.charAt(i - 1) : ' ';
                char next = i + 3 < len ? source.charAt(i + 3) : ' ';
                if (!Character.isLetterOrDigit(prev) && prev != '_' && prev != '.'
                        && !Character.isLetterOrDigit(next) && next != '_') {
                    out.append('0');
                    i += 3;
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static boolean regionMatchesIgnoreCase(String s, int offset, String literal) {
        return offset + literal.length() <= s.length()
                && s.regionMatches(true, offset, literal, 0, literal.length());
    }

    private static String balanceParens(String stmt) {
        int depth = 0;
        boolean inQuotes = false;
        StringBuilder out = new StringBuilder(stmt.length() + 4);
        for (int i = 0; i < stmt.length(); i++) {
            char c = stmt.charAt(i);
            if (c == '\'' && (i == 0 || stmt.charAt(i - 1) != '\\')) {
                inQuotes = !inQuotes;
            }
            if (!inQuotes) {
                if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    if (depth == 0) {
                        continue;
                    }
                    depth--;
                }
            }
            out.append(c);
        }
        while (depth-- > 0) {
            out.append(')');
        }
        return out.toString();
    }

    private static @Nullable ModelDocument.JsonObject tryDecodeLoweredParticle(
            String event, boolean normalizeLegacy, boolean sanitizeInvalid) {
        String trimmed = event.trim();
        if (!trimmed.startsWith(PARTICLE_PREFIX)) {
            return null;
        }
        try {
            int firstQuote = trimmed.indexOf('\'', PARTICLE_PREFIX.length());
            int secondQuote = trimmed.indexOf('\'', firstQuote + 1);
            int thirdQuote = trimmed.indexOf('\'', secondQuote + 1);
            int fourthQuote = trimmed.indexOf('\'', thirdQuote + 1);
            int braceOpen = trimmed.indexOf('{', fourthQuote + 1);
            int braceClose = trimmed.lastIndexOf('}');
            if (firstQuote < 0 || secondQuote < 0 || thirdQuote < 0 || fourthQuote < 0
                    || braceOpen < 0 || braceClose < braceOpen) {
                return null;
            }
            String effect = new String(Base64.getDecoder().decode(trimmed.substring(firstQuote + 1, secondQuote)), StandardCharsets.UTF_8);
            if (effect.isBlank()) {
                return null;
            }
            String locator = new String(Base64.getDecoder().decode(trimmed.substring(thirdQuote + 1, fourthQuote)), StandardCharsets.UTF_8);
            String preScript = trimmed.substring(braceOpen + 1, braceClose).trim();
            Map<String, ModelDocument.JsonValue> obj = new LinkedHashMap<>();
            // Pack locator into effect selector as well so spm-core PoseClipTimeline
            // (which omits parameters on particle cues) still delivers the bone locator to Host.
            String encodedEffect = (!locator.isEmpty() && effect.length() + 1 + locator.length() <= 1024)
                    ? effect + PARTICLE_LOCATOR_SEPARATOR + locator
                    : effect;
            obj.put("effect", new ModelDocument.JsonString(encodedEffect));
            if (!locator.isEmpty()) {
                obj.put("locator", new ModelDocument.JsonString(locator));
            }
            if (!preScript.isEmpty()) {
                obj.put("pre_effect_script", safeExprJson(preScript, normalizeLegacy, sanitizeInvalid));
            }
            return new ModelDocument.JsonObject(obj);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static ModelDocument.JsonObject controllerToCoreJson(
            RawYsmModel.RawAnimationController rac,
            boolean mergeMultilineExpr,
            boolean sanitizeInvalid) {
        return controllerToCoreJson(rac, mergeMultilineExpr, false, sanitizeInvalid, null);
    }

    private static ModelDocument.JsonObject controllerToCoreJson(
            RawYsmModel.RawAnimationController rac,
            boolean mergeMultilineExpr,
            boolean normalizeLegacy,
            boolean sanitizeInvalid,
            @Nullable PoseAnimationLibrary library) {
        Map<String, ModelDocument.JsonValue> statesJson = new LinkedHashMap<>();
        boolean hasEmptyClip = library != null && library.hasClip("empty");
        for (RawYsmModel.RawControllerState rs : rac.states) {
            Map<String, ModelDocument.JsonValue> stateObj = new LinkedHashMap<>();
            if (!rs.animations.isEmpty()) {
                List<ModelDocument.JsonValue> anims = new ArrayList<>(rs.animations.size());
                for (Map.Entry<String, String> entry : rs.animations) {
                    String animName = entry.getKey();
                    // Preserve legacy YSM behavior (#source-0130): blank animation entries (e.g. ["idle", "", ""])
                    // are no-op placeholders and must be skipped rather than mapped to "empty".
                    if (animName == null || animName.isBlank()) {
                        continue;
                    }
                    if (library != null && !library.hasClip(animName)) {
                        if (hasEmptyClip) {
                            YesSteveModel.LOGGER.warn(
                                    "[SM-ANIM] Controller '{}' state '{}' references missing animation '{}'; substituting 'empty'",
                                    rac.animationName, rs.name, animName);
                            animName = "empty";
                        } else {
                            YesSteveModel.LOGGER.warn(
                                    "[SM-ANIM] Controller '{}' state '{}' references missing animation '{}'; skipping entry",
                                    rac.animationName, rs.name, animName);
                            continue;
                        }
                    }
                    if (entry.getValue() == null || entry.getValue().isBlank()) {
                        anims.add(new ModelDocument.JsonString(animName));
                    } else {
                        anims.add(new ModelDocument.JsonObject(Map.of(
                                animName, safeExprJson(entry.getValue(), normalizeLegacy, sanitizeInvalid))));
                    }
                }
                if (!anims.isEmpty()) {
                    stateObj.put("animations", new ModelDocument.JsonArray(anims));
                }
            }
            if (!rs.transitions.isEmpty()) {
                List<ModelDocument.JsonValue> trans = new ArrayList<>(rs.transitions.size());
                for (Map.Entry<String, String> entry : rs.transitions) {
                    trans.add(new ModelDocument.JsonObject(Map.of(
                            entry.getKey(), safeExprJson(entry.getValue(), normalizeLegacy, sanitizeInvalid))));
                }
                stateObj.put("transitions", new ModelDocument.JsonArray(trans));
            }
            if (!rs.onEntry.isEmpty()) {
                stateObj.put("on_entry", scriptListToJson(rs.onEntry, mergeMultilineExpr, normalizeLegacy, sanitizeInvalid));
            }
            if (!rs.onExit.isEmpty()) {
                stateObj.put("on_exit", scriptListToJson(rs.onExit, mergeMultilineExpr, normalizeLegacy, sanitizeInvalid));
            }
            if (!rs.soundEffects.isEmpty()) {
                List<ModelDocument.JsonValue> sounds = new ArrayList<>(rs.soundEffects.size());
                for (String s : rs.soundEffects) {
                    sounds.add(new ModelDocument.JsonString(s));
                }
                stateObj.put("sound_effects", new ModelDocument.JsonArray(sounds));
            }
            // A point curve is the authored shape of the beginning transition: keys are seconds and
            // values are the outgoing state's weight. Emitting it verbatim keeps the non-linear ramp;
            // collapsing it to its last key (the previous behavior) turned every authored curve into
            // a linear blend of the same total length.
            Map<Float, Float> authoredCurve = rs.blendTransitions;
            java.util.TreeMap<Float, Float> points = new java.util.TreeMap<>();
            if (authoredCurve != null) {
                for (Map.Entry<Float, Float> point : authoredCurve.entrySet()) {
                    Float time = point.getKey();
                    Float weight = point.getValue();
                    if (time == null || weight == null || !Float.isFinite(time) || !Float.isFinite(weight)) {
                        continue;
                    }
                    points.putIfAbsent(time, weight);
                }
            }
            if (points.size() >= 2) {
                Map<String, ModelDocument.JsonValue> curve = new LinkedHashMap<>();
                points.forEach((time, weight) -> curve.put(Float.toString(time), new ModelDocument.JsonNumber(weight)));
                stateObj.put("blend_transitions", new ModelDocument.JsonObject(curve));
            } else if (points.isEmpty()) {
                double blendTransition = resolveControllerBlendTransition(rs);
                if (blendTransition > 0.0) {
                    stateObj.put("blend_transition", new ModelDocument.JsonNumber(blendTransition));
                }
            }
            // A one-point curve is a YSM instant transition (LinearBlendTransition(0)), so nothing is
            // emitted: collapsing it to its key would turn "switch immediately" into a linear fade.
            if (rs.blendViaShortestPath) {
                stateObj.put("blend_via_shortest_path", new ModelDocument.JsonBoolean(true));
            }
            statesJson.put(rs.name, new ModelDocument.JsonObject(stateObj));
        }
        Map<String, ModelDocument.JsonValue> ctrlObj = new LinkedHashMap<>();
        ctrlObj.put("initial_state", new ModelDocument.JsonString(
                (rac.initialState == null || rac.initialState.isEmpty()) ? "default" : rac.initialState));
        ctrlObj.put("states", new ModelDocument.JsonObject(statesJson));
        return new ModelDocument.JsonObject(Map.of(
                "animation_controllers", new ModelDocument.JsonObject(Map.of(rac.animationName, new ModelDocument.JsonObject(ctrlObj)))));
    }

    private static double resolveControllerBlendTransition(RawYsmModel.RawControllerState rs) {
        if (Float.isFinite(rs.blendTransitionValue) && rs.blendTransitionValue > 0.0f) {
            return rs.blendTransitionValue;
        }
        if (rs.blendTransitions != null && !rs.blendTransitions.isEmpty()) {
            double maxKey = 0.0;
            for (Float key : rs.blendTransitions.keySet()) {
                if (key != null && Float.isFinite(key) && key > maxKey) {
                    maxKey = key;
                }
            }
            return maxKey;
        }
        return 0.0;
    }

    private static ModelDocument.JsonArray scriptListToJson(
            List<String> lines,
            boolean mergeMultilineExpr,
            boolean normalizeLegacy,
            boolean sanitizeInvalid) {
        List<ModelDocument.JsonValue> out = new ArrayList<>();
        if (mergeMultilineExpr) {
            String merged = String.join("\n", lines);
            String cleaned = normalizeLegacy ? sanitizeTimelineScript(merged, sanitizeInvalid) : merged;
            out.add(new ModelDocument.JsonString(cleaned != null ? cleaned : "0;"));
        } else {
            for (String line : lines) {
                String cleaned = normalizeLegacy ? sanitizeTimelineScript(line, sanitizeInvalid) : line;
                if (cleaned != null) {
                    out.add(new ModelDocument.JsonString(cleaned));
                }
            }
        }
        return new ModelDocument.JsonArray(out);
    }

    private static String formatTimeKey(float timestamp) {
        if (!Float.isFinite(timestamp) || timestamp < 0.0f) {
            return "0";
        }
        if (timestamp == 0.0f) {
            return "0";
        }
        return Float.toString(timestamp);
    }

    private static RawYsmModel.RawAnimation shallowCopyHeader(RawYsmModel.RawAnimation src, String name) {
        RawYsmModel.RawAnimation copy = new RawYsmModel.RawAnimation();
        copy.name = name;
        copy.length = src.length;
        copy.loopMode = src.loopMode;
        copy.blendWeight = src.blendWeight;
        copy.unkInt1 = src.unkInt1;
        copy.unkInt2 = src.unkInt2;
        copy.unkInt4 = src.unkInt4;
        return copy;
    }

    private static RawYsmModel.RawBoneAnimation cloneBoneAnimation(RawYsmModel.RawBoneAnimation src, String boneName) {
        RawYsmModel.RawBoneAnimation copy = new RawYsmModel.RawBoneAnimation();
        copy.boneName = boneName;
        copy.rotation = new ArrayList<>(src.rotation);
        copy.position = new ArrayList<>(src.position);
        copy.scale = new ArrayList<>(src.scale);
        return copy;
    }

    /**
     * 克隆一条骨骼动画并重命名；{@code mirrored} 为真时按 {@link ClipSpec#withMirroredBoneRemap}
     * 的约定镜像 rotation 的 Y/Z 与 position 的 X。
     */
    private static RawYsmModel.RawBoneAnimation cloneBoneAnimationForTarget(RawYsmModel.RawBoneAnimation src,
                                                                          String boneName, boolean mirrored) {
        RawYsmModel.RawBoneAnimation copy = cloneBoneAnimation(src, boneName);
        if (!mirrored) {
            return copy;
        }
        copy.rotation = mirrorKeyframes(src.rotation, true);
        copy.position = mirrorKeyframes(src.position, false);
        return copy;
    }

    /** 深拷贝关键帧列表（避免与源 clip 共享可变帧）；{@code flipYZ} 为真时镜像 rotation，否则镜像 position 的 X。 */
    private static List<RawYsmModel.RawKeyframe> mirrorKeyframes(List<RawYsmModel.RawKeyframe> src, boolean flipYZ) {
        List<RawYsmModel.RawKeyframe> out = new ArrayList<>(src.size());
        for (RawYsmModel.RawKeyframe frame : src) {
            out.add(frame == null ? null : mirrorKeyframe(frame, flipYZ));
        }
        return out;
    }

    private static RawYsmModel.RawKeyframe mirrorKeyframe(RawYsmModel.RawKeyframe src, boolean flipYZ) {
        RawYsmModel.RawKeyframe copy = new RawYsmModel.RawKeyframe();
        copy.timestamp = src.timestamp;
        copy.interpolationMode = src.interpolationMode;
        copy.hasPreData = src.hasPreData;
        copy.bezierLeftValue = src.bezierLeftValue;
        copy.bezierRightValue = src.bezierRightValue;
        copy.bezierLeftTime = src.bezierLeftTime;
        copy.bezierRightTime = src.bezierRightTime;
        copy.bezierLinked = src.bezierLinked;
        copy.postData = dev.spm.core.scene.ClipOps.mirrorTriplet(src.postData, flipYZ);
        copy.preData = dev.spm.core.scene.ClipOps.mirrorTriplet(src.preData, flipYZ);
        return copy;
    }
}
