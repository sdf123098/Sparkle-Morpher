package com.micaftic.morpher.client.core;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.audio.AudioTrackData;
import com.micaftic.morpher.client.animation.molang.AnimationProgramPlan;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.client.texture.OuterFileTexture;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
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
         * 内核实测的动画能力（bbmodel/Figura 导入时由 {@code CoreAnimationAdapter} 挂上）。
         * 「有没有 timeline / 有没有 sound cue」这两个问题优先问它；{@code null} 表示这条 clip
         * 不是内核导入产物（YSM 原生 / 内建预设 / 测试夹具），只能沿用 {@code raw} 里的数据。
         */
        private @Nullable AnimationCapabilityProfile capabilities;

        public ClipSpec(
                String name,
                RawYsmModel.RawAnimation raw,
                List<HostMolangScript> programExpressions,
                @Nullable String sourceKey,
                boolean fromPrimaryAssembly,
                boolean stableKipfelAttachments) {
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

        public boolean drivesBone(String boneName) {
            for (RawYsmModel.RawBoneAnimation bone : this.raw.boneAnimations) {
                if (bone.boneName.equals(boneName)
                        && (!bone.rotation.isEmpty() || !bone.position.isEmpty() || !bone.scale.isEmpty())) {
                    return true;
                }
            }
            return false;
        }

        public boolean drivesBoneRotation(String boneName) {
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
                    this.fromPrimaryAssembly, this.stableKipfelAttachments);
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
                    this.fromPrimaryAssembly, this.stableKipfelAttachments);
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

        public @Nullable PoseControllerDefinition compile(PoseAnimationLibrary library, boolean mergeMultilineExpr) {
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
        return compileLibrary(identity, clipsByKey, skeleton, bindPose, AnimationDecodeLimits.localYsm());
    }

    /**
     * Compiles with an explicit decode-limit profile.
     *
     * <p>{@link AnimationDecodeLimitsPolicy} decides which profile a model gets: a local model keeps
     * {@code localYsm()}, a peer/network model uses {@code peer()} (with an explicit off switch).
     * Everything else in this method is unchanged, so the two paths cannot drift.</p>
     */
    public static PoseAnimationLibrary compileLibrary(
            String identity,
            Map<String, ClipSpec> clipsByKey,
            Skeleton skeleton,
            BonePose bindPose,
            dev.spm.core.scene.AnimationDecodeLimits limits) {
        if (clipsByKey == null || clipsByKey.isEmpty()) {
            return PoseAnimationLibrary.fromModel(
                    emptyModelDocument(identity, skeleton, bindPose),
                    new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                    limits);
        }
        try {
            ModelDocument doc = buildModelDocument(identity, clipsByKey, skeleton, bindPose, false, false);
            return PoseAnimationLibrary.fromModel(
                    doc,
                    new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                    limits);
        } catch (RuntimeException bulkFailure) {
            try {
                ModelDocument normalizedDoc = buildModelDocument(identity, clipsByKey, skeleton, bindPose, true, false);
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
                } catch (RuntimeException clipFailure) {
                    try {
                        ModelDocument singleSanitized = buildModelDocument(identity, singleMap, skeleton, bindPose, true, true);
                        PoseAnimationLibrary.fromModel(
                                singleSanitized,
                                new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                                limits);
                        keptClips.put(clipKey, clip);
                        useSanitized = true;
                        YesSteveModel.LOGGER.warn(
                                "[SM-ANIM] Sanitizing animation '{}' in '{}' after Core decode error: {}",
                                clipKey, identity, clipFailure.getMessage());
                    } catch (RuntimeException unrecoverable) {
                        YesSteveModel.LOGGER.warn(
                                "[SM-ANIM] Skipping unrecoverable animation '{}' in '{}': {}",
                                clipKey, identity, unrecoverable.getMessage());
                    }
                }
            }
            if (!keptClips.isEmpty()) {
                try {
                    ModelDocument filteredDoc = buildModelDocument(identity, keptClips, skeleton, bindPose, true, useSanitized);
                    return PoseAnimationLibrary.fromModel(
                            filteredDoc,
                            new ScriptBudget(COMPILE_BUDGET_STEPS, COMPILE_BUDGET_DEPTH, new CancellationToken()),
                            limits);
                } catch (RuntimeException sanitizedFailure) {
                    YesSteveModel.LOGGER.warn(
                            "[SM-ANIM] Sanitized clip batch failed for '{}' ({}); retrying with full sanitization",
                            identity, sanitizedFailure.getMessage());
                    try {
                        ModelDocument strictDoc = buildModelDocument(identity, keptClips, skeleton, bindPose, true, true);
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
            animEntries.put(clipKey, rawAnimationToJson(clip.raw(), normalizeLegacy, sanitizeInvalidExpressions));
        }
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
            map.put("anim_time_update", safeExprJson(ra.animTimeUpdate, normalizeLegacy, sanitizeInvalid));
        }

        if (ra.blendWeight instanceof Number n && Double.isFinite(n.doubleValue())) {
            map.put("blend_weight", new ModelDocument.JsonNumber(n.doubleValue()));
        } else if (ra.blendWeight instanceof String s && !s.isBlank()) {
            map.put("blend_weight", safeExprJson(s, normalizeLegacy, sanitizeInvalid));
        }

        if (ra.boneAnimations != null && !ra.boneAnimations.isEmpty()) {
            Map<String, ModelDocument.JsonValue> bonesMap = new LinkedHashMap<>();
            for (RawYsmModel.RawBoneAnimation ba : ra.boneAnimations) {
                if (ba.boneName == null || ba.boneName.isBlank()) {
                    continue;
                }
                Map<String, ModelDocument.JsonValue> channels = new LinkedHashMap<>();
                if (!ba.rotation.isEmpty()) {
                    channels.put("rotation", keyframesToJson(ba.rotation, normalizeLegacy, sanitizeInvalid));
                }
                if (!ba.position.isEmpty()) {
                    channels.put("position", keyframesToJson(ba.position, normalizeLegacy, sanitizeInvalid));
                }
                if (!ba.scale.isEmpty()) {
                    channels.put("scale", keyframesToJson(ba.scale, normalizeLegacy, sanitizeInvalid));
                }
                if (!channels.isEmpty()) {
                    bonesMap.put(ba.boneName, new ModelDocument.JsonObject(channels));
                }
            }
            if (!bonesMap.isEmpty()) {
                map.put("bones", new ModelDocument.JsonObject(bonesMap));
            }
        }

        if (ra.soundEffects != null && !ra.soundEffects.isEmpty()) {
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

        if (ra.timelineEvents != null && !ra.timelineEvents.isEmpty()) {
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
                for (String event : tl.events) {
                    if (event == null || event.isBlank()) {
                        continue;
                    }
                    ModelDocument.JsonObject particleObj = tryDecodeLoweredParticle(event, normalizeLegacy, sanitizeInvalid);
                    if (particleObj != null) {
                        particlesByTime.computeIfAbsent(timeKey, k -> new ArrayList<>()).add(particleObj);
                    } else {
                        String normalizedTimeline = normalizeLegacy
                                ? sanitizeTimelineScript(event, sanitizeInvalid)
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
                entry.put("pre", vectorToJson(rk.preData, normalizeLegacy, sanitizeInvalid));
                entry.put("post", vectorToJson(rk.postData, normalizeLegacy, sanitizeInvalid));
            } else {
                entry.put("vector", vectorToJson(rk.postData, normalizeLegacy, sanitizeInvalid));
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
                list.add(safeExprJson(s, normalizeLegacy, sanitizeInvalid));
            } else {
                list.add(new ModelDocument.JsonNumber(0.0));
            }
        }
        return new ModelDocument.JsonArray(list);
    }

    private static ModelDocument.JsonValue safeExprJson(
            String source,
            boolean normalizeLegacy,
            boolean sanitizeInvalid) {
        String prepared = normalizeLegacy ? normalizeLegacyMolang(source) : source;
        if (!sanitizeInvalid) {
            return new ModelDocument.JsonString(prepared);
        }
        HostMolangScript compiled = HostMolangScript.compile(prepared);
        return compiled.parsedSuccessfully()
                ? new ModelDocument.JsonString(prepared)
                : new ModelDocument.JsonNumber(0.0);
    }

    private static @Nullable String sanitizeTimelineScript(String source, boolean sanitizeInvalid) {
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
        return out.isEmpty() ? null : out.toString();
    }

    private static boolean isLegacyFoldMarker(String stmt) {
        // Blockbench / YSM timeline collapsible group markers (`[;`, `];`, `['name';`)
        // and standalone string-literal comment lines (`'...';`, even with unescaped inner `'`).
        if ("[".equals(stmt) || "]".equals(stmt) || stmt.startsWith("[")) {
            return true;
        }
        return stmt.startsWith("'") && (stmt.endsWith("'") || stmt.endsWith("';"));
    }

    private static List<String> splitStatements(String source) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\'' && (i == 0 || source.charAt(i - 1) != '\\')) {
                inQuotes = !inQuotes;
            }
            if (c == ';' && !inQuotes) {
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
            double blendTransition = resolveControllerBlendTransition(rs);
            if (blendTransition > 0.0) {
                stateObj.put("blend_transition", new ModelDocument.JsonNumber(blendTransition));
            }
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
        copy.postData = mirrorTriplet(src.postData, flipYZ);
        copy.preData = mirrorTriplet(src.preData, flipYZ);
        return copy;
    }

    /**
     * {@code flipYZ=true}（rotation）：{@code (x,y,z) → (x,-y,-z)}；
     * {@code flipYZ=false}（position）：{@code (x,y,z) → (-x,y,z)}。
     * 任一分量不是数值（Molang）时整组保持原样。
     */
    private static Object[] mirrorTriplet(Object[] data, boolean flipYZ) {
        if (data == null || data.length < 3) {
            return data;
        }
        if (!(data[0] instanceof Number) || !(data[1] instanceof Number) || !(data[2] instanceof Number)) {
            return data;
        }
        Object[] out = data.clone();
        if (flipYZ) {
            out[1] = negateNumber((Number) data[1]);
            out[2] = negateNumber((Number) data[2]);
        } else {
            out[0] = negateNumber((Number) data[0]);
        }
        return out;
    }

    /** 取负并保持原数值类型，避免下游按 {@code Double} 强转时炸。 */
    private static Number negateNumber(Number value) {
        if (value instanceof Double) {
            return -(Double) value;
        }
        if (value instanceof Long) {
            return -(Long) value;
        }
        if (value instanceof Integer) {
            return -(Integer) value;
        }
        return -(Float) value.floatValue();
    }
}
