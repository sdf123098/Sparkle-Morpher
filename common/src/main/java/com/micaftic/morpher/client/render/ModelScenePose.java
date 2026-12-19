package com.micaftic.morpher.client.render;

import com.micaftic.morpher.client.animation.particle.AnimationParticleQueue;
import dev.spm.core.api.BonePose;
import it.unimi.dsi.fastutil.ints.Int2ReferenceMap;
import it.unimi.dsi.fastutil.ints.Int2ReferenceMaps;
import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceLists;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-entity evaluated pose & locator view for a {@link BuiltModel}, replacing legacy
 * {@code AnimatedGeoModel}.
 */
public final class ModelScenePose {
    public static final int MATRIX_STRIDE = 12;
    public static final int ABS_PIVOT_STRIDE = 4;

    private static final int ALL_HEAD_ID = BoneIds.id("AllHead");
    private static final int VIEW_LOCATOR_ID = BoneIds.id("ViewLocator");

    public final AnimationParticleQueue animationParticles = new AnimationParticleQueue();

    private final BuiltModel geoModel;
    private final List<ModelBoneView> orderedBones;
    private final Int2ReferenceMap<ModelBoneView> boneById;
    private final float[] matrixData;
    private final float[] absPivotData;

    private final List<ModelBoneView> headBones;
    private final List<ModelBoneView> leftHandBones;
    private final List<ModelBoneView> rightHandBones;
    private final List<ModelBoneView> leftSwordBones;
    private final List<ModelBoneView> rightSwordBones;
    private final List<ModelBoneView> elytraBones;
    private final List<ModelBoneView> tacPistolBones;
    private final List<ModelBoneView> tacRifleBones;
    private final List<ModelBoneView> leftWaistBones;
    private final List<ModelBoneView> rightWaistBones;
    private final List<ModelBoneView> leftShoulderBones;
    private final List<ModelBoneView> rightShoulderBones;
    private final List<ModelBoneView> bladeBones;
    private final List<ModelBoneView> sheathBones;
    private final List<ModelBoneView> backpackBones;
    private final @Nullable ModelBoneView allHeadBone;
    private final @Nullable ModelBoneView viewLocatorBone;

    private final List<List<ModelBoneView>> leftHandGroupChains = new ReferenceArrayList<>();
    private final List<List<ModelBoneView>> rightHandGroupChains = new ReferenceArrayList<>();
    private final List<List<ModelBoneView>> passengerGroupChains = new ReferenceArrayList<>();
    private final java.util.Set<String> drivenRotationBones = new it.unimi.dsi.fastutil.objects.ObjectOpenHashSet<>();
    /** Bone ids whose absolute pivot ({@code absPivotData}) is read by model expressions. */
    private final it.unimi.dsi.fastutil.ints.IntOpenHashSet trackedLocatorBoneIds = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

    private @Nullable Object touhouMaidData;

    public ModelScenePose(BuiltModel model) {
        this.geoModel = model;
        List<ModelBone> bones = model.topLevelBones();
        this.matrixData = new float[MATRIX_STRIDE * bones.size()];
        this.absPivotData = new float[ABS_PIVOT_STRIDE * bones.size()];
        List<ModelBoneView> views = new ArrayList<>(bones.size());
        Int2ReferenceOpenHashMap<ModelBoneView> idMap = new Int2ReferenceOpenHashMap<>(bones.size());
        for (int i = 0; i < bones.size(); i++) {
            ModelBone def = bones.get(i);
            ModelBoneView view = new ModelBoneView(def, i, this.matrixData, i * MATRIX_STRIDE, this.absPivotData, i * ABS_PIVOT_STRIDE);
            views.add(view);
            idMap.put(def.getBoneId(), view);
        }
        for (int i = 0; i < bones.size(); i++) {
            int p = bones.get(i).parentIdx;
            if (p >= 0 && p < views.size() && p != i) {
                views.get(i).setParent(views.get(p));
            }
        }
        this.orderedBones = List.copyOf(views);
        this.boneById = Int2ReferenceMaps.unmodifiable(idMap);
        this.headBones = lookupBones(model.headIds);
        this.leftHandBones = lookupBones(model.leftHandIds);
        this.rightHandBones = lookupBones(model.rightHandIds);
        this.leftSwordBones = lookupBones(model.leftSwordIds);
        this.rightSwordBones = lookupBones(model.rightSwordIds);
        this.elytraBones = lookupBones(model.elytraIds);
        this.tacPistolBones = lookupBones(model.tacPistolIds);
        this.tacRifleBones = lookupBones(model.tacRifleIds);
        this.leftWaistBones = lookupBones(model.leftWaistIds);
        this.rightWaistBones = lookupBones(model.rightWaistIds);
        this.leftShoulderBones = lookupBones(model.leftShoulderIds);
        this.rightShoulderBones = lookupBones(model.rightShoulderIds);
        this.bladeBones = lookupBones(model.bladeIds);
        this.sheathBones = lookupBones(model.sheathIds);
        this.backpackBones = lookupBones(model.backpackIds);
        this.allHeadBone = this.boneById.get(ALL_HEAD_ID);
        this.viewLocatorBone = this.boneById.get(VIEW_LOCATOR_ID);
        for (IntList group : model.extraLeftHandGroups) {
            this.leftHandGroupChains.add(lookupBones(group));
        }
        for (IntList group : model.extraRightHandGroups) {
            this.rightHandGroupChains.add(lookupBones(group));
        }
        for (IntList group : model.passengerGroups) {
            this.passengerGroupChains.add(lookupBones(group));
        }
    }

    private List<ModelBoneView> lookupBones(IntList ids) {
        if (ids.isEmpty()) {
            return ReferenceLists.emptyList();
        }
        ReferenceArrayList<ModelBoneView> list = new ReferenceArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            ModelBoneView bone = this.boneById.get(ids.getInt(i));
            if (bone != null) {
                list.add(bone);
            }
        }
        return ReferenceLists.unmodifiable(list);
    }

    // Card portraits omit standalone effects and props. Match whole group names only:
    // glowing hair, clothing and facial features remain part of the figure.
    private static final java.util.Set<String> CARD_PROPS = java.util.Set.of(
            "se", "ysmglowse", "waterse", "swordse", "mswordse", "rightbowserot", "leftbowserot",
            "summons", "ysmglow_caketurntable", "spear", "bubble", "dead", "crossbowarrow",
            "leftextra", "rightextra", "backsword", "book");
    private int[] cardPropOffsets;
    private int[] staticCardOffsets;

    // The dual-rig static cover has no controller to select the active body,
    // expression or equipment. Only apply this layout to matching skeletons.
    private static final java.util.Set<String> DUAL_RIG_EXTRAS = java.util.Set.of(
            "Root_nobike2", "DG", "meloncoke", "ysmGlow-ex-cn", "dust_main", "EX_cannon",
            "CCQL-z1", "gear_main", "Spaer-xing", "sword", "gun", "shield", "qingxupeijian",
            "Face-han", "Facered", "power_chair", "maintenance_station", "6axis", "Filter");

    public boolean hasDualRigCardLayout() {
        return getBone("Root_nobike") != null && getBone("Root_nobike2") != null
                && getBone("ysmGlow-ex-cn") != null && getBone("eyes-T1-") != null
                && getBone("Face-mouth1") != null;
    }

    public void hideStaticCardProps() {
        hideCardProps();
        var bones = geoModel.bakedBones;
        if (bones == null) return;
        if (staticCardOffsets == null) {
            staticCardOffsets = !hasDualRigCardLayout() ? new int[0] : java.util.stream.IntStream
                    .range(0, Math.min(bones.size(), orderedBones.size()))
                    .filter(i -> {
                        String name = bones.get(i).name;
                        if (name == null) return false;
                        return DUAL_RIG_EXTRAS.contains(name)
                                || (name.startsWith("eyes-") && !name.startsWith("eyes-T1-"))
                                || (name.matches("Face-mouth[0-9]+") && !name.equals("Face-mouth1"));
                    }).map(i -> i * MATRIX_STRIDE).toArray();
        }
        for (int offset : staticCardOffsets) {
            matrixData[offset + 9] = 1f;
            matrixData[offset + 10] = 1f;
        }
    }

    public void hideCardProps() {
        if (cardPropOffsets == null) {
            var bones = this.geoModel.bakedBones;
            if (bones == null) return;
            cardPropOffsets = java.util.stream.IntStream.range(0, Math.min(bones.size(), orderedBones.size()))
                    .filter(i -> bones.get(i).name != null
                            && CARD_PROPS.contains(bones.get(i).name.toLowerCase(java.util.Locale.ROOT)))
                    .map(i -> i * MATRIX_STRIDE).toArray();
        }
        for (int offset : cardPropOffsets) {
            matrixData[offset + 9] = 1f;
            matrixData[offset + 10] = 1f;
        }
    }

    /** Writes a {@code spm-core} {@link BonePose} into the flat matrix buffer (radians + YSM pixel units). */
    public void writeBonePose(BonePose pose) {
        if (pose == null) {
            this.drivenRotationBones.clear();
            metadataSource = null;
            for (ModelBoneView view : this.orderedBones) {
                view.resetToBind();
            }
            reapplyTrackedLocators();
            return;
        }
        writePoseVectors(pose, pose.rotations(), pose.translations(), pose.scales());
    }

    private BonePose metadataSource;
    private boolean[] cachedHidden, cachedChildrenHidden;
    private int[] cachedColors, cachedGlow;

    /** Consumes borrowed vectors immediately. Visibility and glow follow the target pose. */
    public void writePoseVectors(BonePose pose, float[] rot, float[] pos, float[] scale) {
        this.drivenRotationBones.clear();
        int count = Math.min(this.orderedBones.size(), pose.boneCount());
        if (metadataSource != pose) {
            cachedHidden = pose.ownHidden();
            cachedChildrenHidden = pose.childrenHidden();
            cachedColors = pose.colorsRgba();
            cachedGlow = pose.glow();
            metadataSource = pose;
        }
        boolean[] ownHidden = cachedHidden;
        boolean[] childrenHidden = cachedChildrenHidden;
        int[] colors = cachedColors;
        int[] glow = cachedGlow;
        List<BuiltModel.BakedBone> bakedBones = this.geoModel.bakedBones;
        for (int i = 0; i < count; i++) {
            int v = i * 3;
            int o = i * MATRIX_STRIDE;
            float rx = rot[v], ry = rot[v + 1], rz = rot[v + 2];
            if (Float.isFinite(rx) && Float.isFinite(ry) && Float.isFinite(rz)) {
                this.matrixData[o] = rx;
                this.matrixData[o + 1] = ry;
                this.matrixData[o + 2] = rz;
            } else {
                ModelBone def = this.orderedBones.get(i).getDefinition();
                this.matrixData[o] = def.getRotX();
                this.matrixData[o + 1] = def.getRotY();
                this.matrixData[o + 2] = def.getRotZ();
            }
            // Core uses meters with +X right; host matrixData stores YSM pixels with -X.
            float px = pos[v], py = pos[v + 1], pz = pos[v + 2];
            if (Float.isFinite(px) && Float.isFinite(py) && Float.isFinite(pz)) {
                this.matrixData[o + 3] = -px * 16.0f;
                this.matrixData[o + 4] = py * 16.0f;
                this.matrixData[o + 5] = pz * 16.0f;
            } else {
                this.matrixData[o + 3] = 0.0f;
                this.matrixData[o + 4] = 0.0f;
                this.matrixData[o + 5] = 0.0f;
            }
            float sx = scale[v], sy = scale[v + 1], sz = scale[v + 2];
            if (Float.isFinite(sx) && Float.isFinite(sy) && Float.isFinite(sz)) {
                this.matrixData[o + 6] = sx;
                this.matrixData[o + 7] = sy;
                this.matrixData[o + 8] = sz;
            } else {
                this.matrixData[o + 6] = 1.0f;
                this.matrixData[o + 7] = 1.0f;
                this.matrixData[o + 8] = 1.0f;
            }
            this.matrixData[o + 9] = (ownHidden[i] || (colors[i] >>> 24) == 0) ? 1.0f : 0.0f;
            this.matrixData[o + 10] = childrenHidden[i] ? 1.0f : 0.0f;
            // Encode dynamic ysm.bone_glow override into unused absPivotData[i*4+3] slot:
            //   0.0f = static default, -1.0f = explicitly disable static glow, 1.0f..16.0f = glow level 0..15.
            int glowOff = i * ABS_PIVOT_STRIDE + 3;
            if (glowOff < this.absPivotData.length) {
                boolean staticGlow = bakedBones != null && i < bakedBones.size() && bakedBones.get(i).glow;
                int g = (glow != null && i < glow.length) ? glow[i] : (staticGlow ? 15 : 255);
                if (g >= 0 && g <= 15) {
                    this.absPivotData[glowOff] = (staticGlow && g == 15) ? 0.0f : (float) (g + 1);
                } else {
                    this.absPivotData[glowOff] = staticGlow ? -1.0f : 0.0f;
                }
            }
        }
    }

    public BuiltModel getGeoModel() {
        return this.geoModel;
    }

    public List<ModelBoneView> getOrderedBones() {
        return this.orderedBones;
    }

    public @Nullable ModelBoneView getBone(int boneId) {
        return this.boneById.get(boneId);
    }

    /**
     * Offset of a bone's 12-float record inside the matrix array the renderer consumes, or {@code -1} when
     * the model has no such bone.
     *
     * <p>External first-person arm providers write pose deltas by bone name ({@code FirstPersonArmPose});
     * the renderer works on the raw array, so the name→offset lookup lives here.</p>
     */
    public int boneMatrixOffset(@Nullable String boneName) {
        if (boneName == null || boneName.isEmpty()) {
            return -1;
        }
        ModelBoneView view = this.boneById.get(BoneIds.id(boneName));
        if (view == null) {
            return -1;
        }
        for (int i = 0; i < this.orderedBones.size(); i++) {
            if (this.orderedBones.get(i) == view) {
                return i * MATRIX_STRIDE;
            }
        }
        return -1;
    }

    public @Nullable ModelBoneView getBone(String name) {
        return this.boneById.get(BoneIds.id(name));
    }

    public float[] getMatrixData() {
        return this.matrixData;
    }

    public float[] getAbsPivotData() {
        return this.absPivotData;
    }

    public @NotNull List<ModelBoneView> headBones() { return this.headBones; }
    public @NotNull List<ModelBoneView> leftHandBones() { return this.leftHandBones; }
    public @NotNull List<ModelBoneView> rightHandBones() { return this.rightHandBones; }
    public @NotNull List<ModelBoneView> leftSwordBones() { return this.leftSwordBones; }
    public @NotNull List<ModelBoneView> rightSwordBones() { return this.rightSwordBones; }
    public @NotNull List<ModelBoneView> elytraBones() { return this.elytraBones; }
    public @NotNull List<ModelBoneView> tacPistolBones() { return this.tacPistolBones; }
    public @NotNull List<ModelBoneView> tacRifleBones() { return this.tacRifleBones; }
    public @NotNull List<ModelBoneView> leftWaistBones() { return this.leftWaistBones; }
    public @NotNull List<ModelBoneView> rightWaistBones() { return this.rightWaistBones; }
    public @NotNull List<ModelBoneView> leftShoulderBones() { return this.leftShoulderBones; }
    public @NotNull List<ModelBoneView> rightShoulderBones() { return this.rightShoulderBones; }
    public @NotNull List<ModelBoneView> bladeBones() { return this.bladeBones; }
    public @NotNull List<ModelBoneView> sheathBones() { return this.sheathBones; }
    public @NotNull List<ModelBoneView> backpackBones() { return this.backpackBones; }
    public @Nullable ModelBoneView allHeadBone() { return this.allHeadBone; }
    public @Nullable ModelBoneView viewLocatorBone() { return this.viewLocatorBone; }
    public @NotNull List<List<ModelBoneView>> leftHandGroupChains() { return this.leftHandGroupChains; }
    public @NotNull List<List<ModelBoneView>> rightHandGroupChains() { return this.rightHandGroupChains; }
    public @NotNull List<List<ModelBoneView>> passengerGroupChains() { return this.passengerGroupChains; }

    public @Nullable Object getTouhouMaidData() { return this.touhouMaidData; }
    public void setTouhouMaidData(@Nullable Object touhouMaidData) { this.touhouMaidData = touhouMaidData; }

    public void markDrivenRotationBones(java.util.Collection<String> boneNames) {
        if (boneNames != null) {
            this.drivenRotationBones.addAll(boneNames);
        }
    }

    /**
     * One-shot registration of the bones whose absolute pivot model expressions read
     * ({@code ysm.bone_pivot_abs('<bone>')}).
     *
     * <p>{@code absPivotData} is only filled for bones carrying the locator flag in
     * {@code matrixData[i*12+11]}, and {@link #writeBonePose(BonePose)} never writes that slot, so the
     * marks survive frame to frame. Call this once when the model is installed, not per frame. Names
     * that do not exist in this skeleton are ignored.
     */
    public void markTrackedLocators(@Nullable java.util.Collection<String> boneNames) {
        if (boneNames == null || boneNames.isEmpty()) {
            return;
        }
        for (String name : boneNames) {
            if (name == null || name.isBlank()) {
                continue;
            }
            int id = BoneIds.id(name);
            ModelBoneView view = this.boneById.get(id);
            if (view == null) {
                continue;
            }
            this.trackedLocatorBoneIds.add(id);
            view.markTrackedLocator(true);
        }
    }

    /** Bone ids currently registered through {@link #markTrackedLocators}. */
    public int trackedLocatorCount() {
        return this.trackedLocatorBoneIds.size();
    }

    public boolean isTrackedLocator(int boneId) {
        return this.trackedLocatorBoneIds.contains(boneId);
    }

    /** {@code resetToBind()} clears the locator flag, so re-apply the registered marks afterwards. */
    private void reapplyTrackedLocators() {
        if (this.trackedLocatorBoneIds.isEmpty()) {
            return;
        }
        for (int i = 0; i < this.orderedBones.size(); i++) {
            ModelBoneView view = this.orderedBones.get(i);
            if (this.trackedLocatorBoneIds.contains(view.getBoneId())) {
                view.markTrackedLocator(true);
            }
        }
    }

    public boolean isRotationDriven(String boneName) {
        return boneName != null && this.drivenRotationBones.contains(boneName);
    }
}
