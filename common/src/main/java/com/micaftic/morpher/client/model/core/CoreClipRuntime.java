package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.format.bbmodel.BbmodelAnimationLibrary;
import dev.spm.core.format.bbmodel.BbmodelAnimationSource;
import dev.spm.core.scene.AnimationSampler;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * C6 single-source animation runtime backed directly by Core's {@link BbmodelAnimationSource}.
 *
 * <p>Core-backed formats ({@code bbmodel}, {@code figura}, {@code v3d}) keep only lightweight clip
 * descriptors in {@link RawYsmModel.RawAnimation} (duration, loop mode, blend weight,
 * {@code anim_time_update}, sound metadata) with zero baked keyframes written back into host POJOs.
 * At runtime, {@link com.micaftic.morpher.client.core.HostAnimationProcessor} samples bone poses and
 * fires animation cues directly from this runtime.</p>
 */
public final class CoreClipRuntime {

    /** Host animation file key shared with metadata descriptors and runtime ClipSpecs. */
    public static final String ANIMATION_FILE_KEY = "animation-main";

    /** Reserved keys inside {@code raw.functionFiles} so binary cache round-trips preserve Core bytes & metadata. */
    public static final String CACHE_ARCHIVE_BYTES_KEY = "__spm_core_archive__.bin";
    public static final String CACHE_ARCHIVE_NAME_KEY = "__spm_core_archive__.name";
    public static final String CACHE_MXC_WRITES_KEY = "__spm_mxc_writes__.json";

    private static final double CUE_PROBE_EPSILON = 1.0e-7;

    private final BbmodelAnimationSource source;
    private final BbmodelAnimationLibrary library;
    private final ModelDocument document;
    private final int documentBoneCount;
    private final BonePose identityDocPose;
    private final Map<String, Integer> skeletonIndexByLower;
    private final Map<String, Set<String>> rotatedLowerBonesByClip;
    private final Map<String, Set<String>> drivenLowerBonesByClip;

    private CoreClipRuntime(ModelDocument document, BbmodelAnimationLibrary library, BbmodelAnimationSource source) {
        this.document = document;
        this.library = library;
        this.source = source;
        List<String> boneNames = document.skeleton().names();
        this.documentBoneCount = boneNames.size();
        this.identityDocPose = BonePose.identity(this.documentBoneCount);
        this.skeletonIndexByLower = new HashMap<>(Math.max(16, this.documentBoneCount * 2));
        for (int i = 0; i < boneNames.size(); i++) {
            String name = boneNames.get(i);
            if (name != null) {
                this.skeletonIndexByLower.putIfAbsent(name.toLowerCase(Locale.ROOT), i);
            }
        }
        this.rotatedLowerBonesByClip = new LinkedHashMap<>();
        this.drivenLowerBonesByClip = new LinkedHashMap<>();
        indexAuthoredChannels(document, library, this.rotatedLowerBonesByClip, this.drivenLowerBonesByClip);
    }

    /** Returns {@code null} when the library has no clips. */
    public static @Nullable CoreClipRuntime of(ModelDocument document, BbmodelAnimationLibrary library) {
        if (document == null || library == null || library.clipCount() == 0) {
            return null;
        }
        BbmodelAnimationSource compiled = BbmodelAnimationSource.compile(document, library);
        return new CoreClipRuntime(document, library, compiled);
    }

    public static boolean isReservedCacheKey(String key) {
        return CACHE_ARCHIVE_BYTES_KEY.equals(key)
                || CACHE_ARCHIVE_NAME_KEY.equals(key)
                || CACHE_MXC_WRITES_KEY.equals(key);
    }

    /**
     * Emits metadata-only {@link RawYsmModel.RawAnimationFile} without baking, resampling, or
     * writing any bone keyframes back from Core.
     */
    public static RawYsmModel.RawAnimationFile metadataOnlyFile(BbmodelAnimationLibrary library) {
        RawYsmModel.RawAnimationFile file = new RawYsmModel.RawAnimationFile();
        file.animType = 1;
        if (library == null || library.clipCount() == 0) {
            return file;
        }
        for (String clipName : library.names()) {
            BbmodelAnimationLibrary.Clip clip = library.clip(clipName);
            if (clip == null) {
                continue;
            }
            RawYsmModel.RawAnimation animation = new RawYsmModel.RawAnimation();
            animation.name = clipName;
            animation.length = (float) library.lengthSeconds(clipName);
            animation.loopMode = switch (library.loop(clipName)) {
                case LOOP -> 1;
                case HOLD -> 3;
                default -> 0;
            };
            if (clip.blendWeightExpression() != null && !clip.blendWeightExpression().isBlank()) {
                animation.blendWeight = clip.blendWeightExpression();
            } else if (clip.blendWeight() != 1.0) {
                animation.blendWeight = (float) clip.blendWeight();
            }
            if (clip.animTimeUpdate() != null && !clip.animTimeUpdate().isBlank()) {
                animation.animTimeUpdate = clip.animTimeUpdate();
            }
            for (BbmodelAnimationLibrary.Cue cue : clip.soundEffects()) {
                RawYsmModel.RawSoundEffect sound = new RawYsmModel.RawSoundEffect();
                sound.effectName = cue.name();
                sound.timestamp = (float) cue.timeSeconds();
                animation.soundEffects.add(sound);
            }
            file.animations.put(clipName, animation);
        }
        return file;
    }

    public boolean contains(@Nullable String clipName) {
        return clipName != null && this.source.contains(clipName);
    }

    /** Preserved compatibility helper for diagnostics / callers. */
    public boolean handles(@Nullable String clipName) {
        return contains(clipName);
    }

    public boolean hasAnimTimeUpdate(@Nullable String clipName) {
        String update = animTimeUpdate(clipName);
        return update != null && !update.isBlank();
    }

    public @Nullable String animTimeUpdate(@Nullable String clipName) {
        if (!contains(clipName)) {
            return null;
        }
        BbmodelAnimationSource.ClipInfo info = this.source.clip(clipName);
        return info != null ? info.animTimeUpdate() : null;
    }

    public double clipLengthSeconds(String clipName) {
        BbmodelAnimationSource.ClipInfo info = contains(clipName) ? this.source.clip(clipName) : null;
        return info != null ? info.lengthSeconds() : 0.0;
    }

    public BbmodelAnimationLibrary.Loop loopMode(String clipName) {
        BbmodelAnimationSource.ClipInfo info = contains(clipName) ? this.source.clip(clipName) : null;
        return info != null ? info.loop() : BbmodelAnimationLibrary.Loop.ONCE;
    }

    public List<String> clipNames() {
        return this.source.names();
    }

    public int boneCount() {
        return this.documentBoneCount;
    }

    public BbmodelAnimationSource source() {
        return this.source;
    }

    public BbmodelAnimationLibrary library() {
        return this.library;
    }

    public ModelDocument document() {
        return this.document;
    }

    public BonePose sample(String clipName, double elapsedSeconds, double deltaSeconds) {
        return sample(clipName, elapsedSeconds, deltaSeconds, null);
    }

    /**
     * Evaluates the clip directly via {@link BbmodelAnimationSource#sample} against identity
     * deltas, converts Blockbench XYZ rotations into host ZYX storage radians, and composes onto
     * {@code hostBindPose} (preserving any trailing host-inferred locator bones).
     */
    public BonePose sample(String clipName, double elapsedSeconds, double deltaSeconds, @Nullable BonePose hostBindPose) {
        BonePose rawDelta = this.source.sample(clipName, elapsedSeconds, deltaSeconds, this.identityDocPose);
        int docCount = rawDelta.boneCount();
        int totalBones = hostBindPose != null && hostBindPose.boneCount() > docCount
                ? hostBindPose.boneCount()
                : docCount;
        float[] rotations = hostBindPose != null
                ? hostBindPose.rotations().clone()
                : new float[totalBones * 3];
        float[] translations = hostBindPose != null
                ? hostBindPose.translations().clone()
                : new float[totalBones * 3];
        float[] scales = hostBindPose != null
                ? hostBindPose.scales().clone()
                : defaultScales(totalBones);
        float[] srcRot = rawDelta.rotations();
        float[] srcPos = rawDelta.translations();
        float[] srcScale = rawDelta.scales();
        int applyBones = Math.min(docCount, totalBones);
        for (int i = 0; i < applyBones; i++) {
            int o = i * 3;
            double[] hostRot = AnimationSampler.reorder(
                    new double[]{srcRot[o], srcRot[o + 1], srcRot[o + 2]},
                    AnimationSampler.EulerOrder.ZYX,
                    AnimationSampler.EulerOrder.XYZ);
            rotations[o] += (float) hostRot[0];
            rotations[o + 1] += (float) hostRot[1];
            rotations[o + 2] += (float) hostRot[2];
            translations[o] += srcPos[o];
            translations[o + 1] += srcPos[o + 1];
            translations[o + 2] += srcPos[o + 2];
            scales[o] *= srcScale[o];
            scales[o + 1] *= srcScale[o + 1];
            scales[o + 2] *= srcScale[o + 2];
        }
        boolean[] ownHidden = hostBindPose != null ? hostBindPose.ownHidden().clone() : new boolean[totalBones];
        boolean[] childrenHidden = hostBindPose != null ? hostBindPose.childrenHidden().clone() : new boolean[totalBones];
        int[] glow = hostBindPose != null ? hostBindPose.glow().clone() : defaultGlow(totalBones);
        return new BonePose(rotations, translations, scales, ownHidden, childrenHidden, glow);
    }

    private static float[] defaultScales(int count) {
        float[] s = new float[count * 3];
        java.util.Arrays.fill(s, 1.0f);
        return s;
    }

    private static int[] defaultGlow(int count) {
        int[] g = new int[count];
        java.util.Arrays.fill(g, 255);
        return g;
    }

    public List<BbmodelAnimationSource.EventCue> cues(String clipName, double fromSeconds, double toSeconds) {
        if (!contains(clipName)) {
            return List.of();
        }
        return this.source.cues(clipName, fromSeconds, toSeconds);
    }

    public boolean drivesBone(@Nullable String clipName, @Nullable String boneName) {
        if (clipName == null || boneName == null || !contains(clipName)) {
            return false;
        }
        Set<String> bones = this.drivenLowerBonesByClip.get(clipName);
        if (bones == null) {
            return false;
        }
        return bones.contains(boneName.toLowerCase(Locale.ROOT));
    }

    public boolean drivesBoneRotation(@Nullable String clipName, @Nullable String boneName) {
        if (clipName == null || boneName == null || !contains(clipName)) {
            return false;
        }
        Set<String> bones = this.rotatedLowerBonesByClip.get(clipName);
        if (bones == null) {
            return false;
        }
        return bones.contains(boneName.toLowerCase(Locale.ROOT));
    }

    public boolean drivesBoneIndex(@Nullable String clipName, int boneIndex) {
        if (clipName == null || boneIndex < 0 || boneIndex >= this.documentBoneCount || !contains(clipName)) {
            return true;
        }
        Set<String> bones = this.drivenLowerBonesByClip.get(clipName);
        if (bones == null || bones.isEmpty()) {
            return true;
        }
        String name = this.document.skeleton().names().get(boneIndex);
        return name != null && bones.contains(name.toLowerCase(Locale.ROOT));
    }

    public boolean hasAuthoredDrivenBones(String clipName) {
        Set<String> bones = this.drivenLowerBonesByClip.get(clipName);
        return bones != null && !bones.isEmpty();
    }

    /** Returns zero-rotation delta vs bind at the probed times if metadata had no animator map. */
    private static void indexAuthoredChannels(
            ModelDocument document,
            BbmodelAnimationLibrary library,
            Map<String, Set<String>> rotatedOut,
            Map<String, Set<String>> drivenOut) {
        if (document.metadata() == null) {
            return;
        }
        ModelDocument.JsonValue raw = document.metadata().get("animations");
        Map<String, ModelDocument.JsonObject> byClip = new LinkedHashMap<>();
        if (raw instanceof ModelDocument.JsonObject keyed) {
            for (int i = 0; i < keyed.size(); i++) {
                if (keyed.value(i) instanceof ModelDocument.JsonObject obj) {
                    byClip.put(keyed.key(i), obj);
                }
            }
        } else if (raw instanceof ModelDocument.JsonArray list) {
            for (ModelDocument.JsonValue el : list.values()) {
                if (el instanceof ModelDocument.JsonObject obj
                        && obj.get("name") instanceof ModelDocument.JsonString name) {
                    byClip.put(name.value(), obj);
                }
            }
        }
        for (String clipName : library.names()) {
            ModelDocument.JsonObject animObj = byClip.get(clipName);
            if (animObj == null && byClip.size() == 1 && library.clipCount() == 1) {
                animObj = byClip.values().iterator().next();
            }
            Set<String> rotated = new LinkedHashSet<>();
            Set<String> driven = new LinkedHashSet<>();
            if (animObj != null) {
                if (animObj.get("animators") instanceof ModelDocument.JsonObject animators) {
                    for (int i = 0; i < animators.size(); i++) {
                        if (!(animators.value(i) instanceof ModelDocument.JsonObject animator)) {
                            continue;
                        }
                        String boneName = animator.get("name") instanceof ModelDocument.JsonString name
                                ? name.value() : null;
                        if (boneName == null || boneName.isBlank()) {
                            continue;
                        }
                        String lower = boneName.toLowerCase(Locale.ROOT);
                        if (hasChannelData(animator, "rotation")) {
                            rotated.add(lower);
                            driven.add(lower);
                        }
                        if (hasChannelData(animator, "position") || hasChannelData(animator, "scale")) {
                            driven.add(lower);
                        }
                    }
                } else if (animObj.get("bones") instanceof ModelDocument.JsonObject bonesObj) {
                    for (int i = 0; i < bonesObj.size(); i++) {
                        String boneName = bonesObj.key(i);
                        if (boneName == null || boneName.isBlank()
                                || !(bonesObj.value(i) instanceof ModelDocument.JsonObject channels)) {
                            continue;
                        }
                        String lower = boneName.toLowerCase(Locale.ROOT);
                        if (channels.get("rotation") != null) {
                            rotated.add(lower);
                            driven.add(lower);
                        }
                        if (channels.get("position") != null || channels.get("scale") != null) {
                            driven.add(lower);
                        }
                    }
                }
            }
            // Fallback probe for formats without explicit animator metadata (e.g. V3D).
            if (driven.isEmpty()) {
                probeDrivenBones(document, library, clipName, rotated, driven);
            }
            rotatedOut.put(clipName, Set.copyOf(rotated));
            drivenOut.put(clipName, Set.copyOf(driven));
        }
    }

    private static boolean hasChannelData(ModelDocument.JsonObject animator, String channel) {
        if (animator.get(channel) instanceof ModelDocument.JsonObject keys && keys.size() > 0) {
            return true;
        }
        if (animator.get("keyframes") instanceof ModelDocument.JsonArray baked) {
            for (ModelDocument.JsonValue el : baked.values()) {
                if (el instanceof ModelDocument.JsonObject kf
                        && kf.get("channel") instanceof ModelDocument.JsonString ch
                        && channel.equalsIgnoreCase(ch.value())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void probeDrivenBones(
            ModelDocument document,
            BbmodelAnimationLibrary library,
            String clipName,
            Set<String> rotatedOut,
            Set<String> drivenOut) {
        List<String> bones = document.skeleton().names();
        int n = bones.size();
        if (n == 0) {
            return;
        }
        float[] rot = new float[n * 3];
        float[] pos = new float[n * 3];
        float[] scale = new float[n * 3];
        double len = Math.max(0.0, library.lengthSeconds(clipName));
        double[] samples = len > CUE_PROBE_EPSILON
                ? new double[]{0.0, len * 0.25, len * 0.5, len * 0.75, len}
                : new double[]{0.0};
        for (double t : samples) {
            java.util.Arrays.fill(rot, 0f);
            java.util.Arrays.fill(pos, 0f);
            java.util.Arrays.fill(scale, 1f);
            library.sample(clipName, t, 1.0 / 60.0, rot, pos, scale);
            for (int i = 0; i < n; i++) {
                int o = i * 3;
                String lower = bones.get(i).toLowerCase(Locale.ROOT);
                if (Math.abs(rot[o]) > 1e-6f || Math.abs(rot[o + 1]) > 1e-6f || Math.abs(rot[o + 2]) > 1e-6f) {
                    rotatedOut.add(lower);
                    drivenOut.add(lower);
                } else if (Math.abs(pos[o]) > 1e-6f || Math.abs(pos[o + 1]) > 1e-6f || Math.abs(pos[o + 2]) > 1e-6f
                        || Math.abs(scale[o] - 1f) > 1e-6f || Math.abs(scale[o + 1] - 1f) > 1e-6f || Math.abs(scale[o + 2] - 1f) > 1e-6f) {
                    drivenOut.add(lower);
                }
            }
        }
    }
}
