package com.micaftic.morpher.capability;

import com.micaftic.morpher.client.motion.ClientMotionSources;
import com.micaftic.morpher.client.animation.molang.struct.RoamingPublishWindow;
import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;
import com.micaftic.morpher.client.animation.molang.struct.RoamingSyncBatch;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import com.micaftic.morpher.core.compat.bettercombat.BetterCombatCompat;
import com.micaftic.morpher.core.compat.firstperson.FirstPersonCompat;
import com.micaftic.morpher.util.CameraUtil;
import com.micaftic.morpher.util.LocalModelSettingsStore;
import com.micaftic.morpher.client.entity.PlayerEntityFrameState;
import com.micaftic.morpher.client.entity.LivingAnimatable;
import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.render.PlayerFrameSnapshot;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.render.BoneIds;
import com.micaftic.morpher.client.render.ModelBoneView;
import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;

import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatMaps;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2FloatArrayMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

@Environment(EnvType.CLIENT)
public final class PlayerCapability extends CustomPlayerEntity {

    public static Optional<PlayerCapability> get(Player player) {
        return com.micaftic.morpher.capability.fabric.PlayerCapabilityImpl.get(player);
    }

    public static Optional<PlayerCapability> get(Entity entity) {
        return com.micaftic.morpher.capability.fabric.PlayerCapabilityImpl.get(entity);
    }

    private final Int2ReferenceOpenHashMap<MolangVarHolder> molangVarsMap;

    private int currentModelHashId;

    private RoamingStruct serverVarContainer;

    private boolean pendingLocalSettingsRestore;

    private String localSettingsModelId;

    private volatile PlayerFrameSnapshot capturedRenderState;

    private final ThreadLocal<PlayerFrameSnapshot> activeRenderState = new ThreadLocal<>();

    public PlayerCapability(Player player) {
        super(player, player instanceof LocalPlayer, true);
        this.molangVarsMap = new Int2ReferenceOpenHashMap<>(8);
    }

    @Override
    public PlayerEntityFrameState createPositionTracker(Player player) {
        return new PlayerEntityFrameState(player, player instanceof LocalPlayer);
    }

    @Override
    public PlayerEntityFrameState getPositionTracker() {
        return (PlayerEntityFrameState) super.getPositionTracker();
    }

    @Nullable
    public RoamingStruct getServerVarContainer() {
        return this.serverVarContainer;
    }

    @Nullable
    private String effectiveLocalSettingsModelId() {
        String id = getModelId();
        if (id == null || id.isBlank()) {
            return null;
        }
        if (this.renderShape != null && this.renderShape.isDefault && !"default".equals(id)) {
            return null;
        }
        return id;
    }

    @Nullable
    public String getLocalSettingsModelId() {
        return this.localSettingsModelId != null ? this.localSettingsModelId : effectiveLocalSettingsModelId();
    }

    private RoamingStruct createLocalRoamingStruct(int modelHashId, Int2FloatOpenHashMap variables) {
        RoamingStruct roamingStruct = new RoamingStruct(modelHashId, variables);
        this.localSettingsModelId = effectiveLocalSettingsModelId();
        this.pendingLocalSettingsRestore = this.localSettingsModelId != null;
        return roamingStruct;
    }

    public void ensureLocalSettingsRestored() {
        if (!this.pendingLocalSettingsRestore || this.serverVarContainer == null || !this.serverVarContainer.isWritable()) {
            return;
        }
        this.pendingLocalSettingsRestore = false;
        String modelId = this.localSettingsModelId;
        if (modelId == null || modelId.isBlank()) {
            return;
        }
        java.util.Map<String, String> controls = LocalModelSettingsStore.readControls(modelId);
        if (!controls.isEmpty()) {
            for (String expr : controls.values()) {
                var script = com.micaftic.morpher.client.core.HostMolangRegistry.parseExpression(expr);
                if (script.parsedSuccessfully()) {
                    executeExpression(script, true, true, null);
                }
            }
        }
        var restore = LocalModelSettingsStore.restoreTask(modelId, this.serverVarContainer);
        if (restore != null) {
            restore.run();
        }
    }

    public void flushLocalSettingsChanges() {
        if (!isLocalPlayerModel()) {
            return;
        }
        if (this.currentModelHashId != 0) {
            tickAnimations();
            return;
        }
        savePendingLocalSettings();
    }

    private void savePendingLocalSettings() {
        if (isLocalPlayerModel()) {
            awaitAsyncResult();
            if (this.serverVarContainer != null) {
                RoamingStruct roaming = this.serverVarContainer;
                LocalModelSettingsStore.savePending(this.localSettingsModelId, roaming);
            }
        }
    }

    @Override
    public void setCurrentTexture(String textureId) {
        super.setCurrentTexture(textureId);
        if (isLocalPlayerModel()) LocalModelSettingsStore.saveTexture(getModelId(), textureId);
    }

    @Override
    public void initModelWithTexture(String modelId, String textureId) {
        super.initModelWithTexture(modelId, textureId);
        if (isLocalPlayerModel()) LocalModelSettingsStore.saveTexture(modelId, textureId);
    }

    public void captureFrameRenderState(float entityYaw, float partialTick) {
        this.capturedRenderState = createRenderState(entityYaw, partialTick);
    }

    public void beginRenderState(float entityYaw, float partialTick) {
        this.activeRenderState.set(createRenderState(entityYaw, partialTick));
    }

    /**
     * Old HUD keeps locomotion from the live player but owns a fixed presentation camera.
     * World head yaw/pitch comes from mouse look and must not leak into this render state.
     */
    public void beginOldHudRenderState(float entityYaw, float partialTick) {
        partialTick = PlayerFrameSnapshot.sanitizePartialTick(partialTick);
        this.activeRenderState.set(new PlayerFrameSnapshot(
                this.entity.walkAnimation.speed(partialTick),
                this.entity.walkAnimation.position(partialTick),
                entityYaw,
                0.0f,
                0.0f
        ));
    }

    public void beginCapturedRenderState() {
        PlayerFrameSnapshot snapshot = this.capturedRenderState;
        if (snapshot == null) {
            snapshot = createRenderState(Mth.rotLerp(0.0f, this.entity.yBodyRotO, this.entity.yBodyRot), 0.0f);
        }
        this.activeRenderState.set(snapshot);
    }

    public void endRenderState() {
        this.activeRenderState.remove();
    }

    public boolean hasRenderState() {
        return this.activeRenderState.get() != null;
    }

    public float getRenderStateWalkAnimationSpeed() {
        PlayerFrameSnapshot snapshot = this.activeRenderState.get();
        return snapshot == null ? 0.0f : snapshot.walkAnimationSpeed();
    }

    public float getRenderStateWalkAnimationPos() {
        PlayerFrameSnapshot snapshot = this.activeRenderState.get();
        return snapshot == null ? 0.0f : snapshot.walkAnimationPos();
    }

    public float getRenderStateBodyRot() {
        PlayerFrameSnapshot snapshot = this.activeRenderState.get();
        return snapshot == null ? 0.0f : snapshot.bodyRot();
    }

    public float getRenderStateNetHeadYaw() {
        PlayerFrameSnapshot snapshot = this.activeRenderState.get();
        return snapshot == null ? 0.0f : snapshot.netHeadYaw();
    }

    public float getRenderStateHeadPitch() {
        PlayerFrameSnapshot snapshot = this.activeRenderState.get();
        return snapshot == null ? 0.0f : snapshot.headPitch();
    }

    private PlayerFrameSnapshot createRenderState(float entityYaw, float partialTick) {
        partialTick = PlayerFrameSnapshot.sanitizePartialTick(partialTick);
        return new PlayerFrameSnapshot(
                this.entity.walkAnimation.speed(partialTick),
                this.entity.walkAnimation.position(partialTick),
                entityYaw,
                Mth.rotLerp(partialTick, this.entity.yHeadRotO, this.entity.yHeadRot) - entityYaw,
                Mth.lerp(partialTick, this.entity.xRotO, this.entity.getXRot())
        );
    }


    @Override
    public void onModelLoaded(ModelAssembly context) {
        com.micaftic.morpher.api.SpmApiRegistry.fireModelInstalled(getEntity(), getModelId());
        savePendingLocalSettings();
        super.onModelLoaded(context);
        if (context.isGltf()) {
            // glTF assemblies intentionally do not carry legacy ModelMetadata or
            // roaming-variable state. Keep the player capability on the independent
            // renderer path instead of dereferencing the legacy model metadata.
            this.currentModelHashId = 0;
            this.serverVarContainer = null;
            return;
        }
        this.currentModelHashId = getModelAssembly().getModelData().getHashId();
    }

    @Override
    public void clearModel() {
        com.micaftic.morpher.api.SpmApiRegistry.fireModelCleared(getEntity());
        this.currentModelHashId = 0;
        super.clearModel();
    }

    @Override
    public void setCurrentModel(ModelScenePose model) {
        super.setCurrentModel(model);
        MolangVarHolder varHolder = this.molangVarsMap.get(this.currentModelHashId);
        if (isLocalPlayerModel()) {
            // Local model settings must not depend on a server variable table.
            this.serverVarContainer = createLocalRoamingStruct(
                    this.currentModelHashId,
                    varHolder == null ? null : varHolder.currentVars
            );
            return;
        }
        if (varHolder != null && varHolder.currentVars != null) {
            this.serverVarContainer = RoamingStruct.readOnly(varHolder.currentVars);
            return;
        }
        this.serverVarContainer = null;
    }

    @Override
    public void setupAnim(float seekTime, boolean isFirstPerson) {
        ensureLocalSettingsRestored();
        super.setupAnim(seekTime, isFirstPerson);
    }

    @Override
    public void reset() {
        savePendingLocalSettings();
        this.serverVarContainer = null;
        this.pendingLocalSettingsRestore = false;
        this.localSettingsModelId = null;
        this.capturedRenderState = null;
        this.activeRenderState.remove();
        super.reset();
    }

    @Override
    public void applyHeadTracking(HostActionEvent<? extends HostAnimatable<Player>> event, boolean wasAnimEvaluated) {
        super.applyHeadTracking(event, wasAnimEvaluated);
        ModelScenePose model2 = getCurrentModel();
        if (model2 != null && isLocalPlayerModel()) {
            // A full-body first-person mod can render the local player from either animation pass, so the
            // camera decides visibility instead of the pass that happens to publish. But the decision must
            // stay scoped to the in-world body pass: this ModelScenePose is shared with the classic HUD
            // paper doll / GUI previews, which evaluate after the world in the same frame, and a hide flag
            // written here leaks into them (the doll renders without a head).
            boolean shouldHideHead = CameraUtil.shouldOccludeHeadForCamera(this);
            if (model2.allHeadBone() != null) {
                model2.allHeadBone().setHidden(shouldHideHead);
            }
            if (FirstPersonCompat.isLoaded()) {
                if (model2.viewLocatorBone() != null) {
                    FirstPersonCompat.setCameraDistance(model2.viewLocatorBone().getPivotY() * getWidthScale());
                } else if (wasAnimEvaluated && !model2.headBones().isEmpty()) {
                    ModelBoneView bone = model2.headBones().get(model2.headBones().size() - 1);
                    FirstPersonCompat.setCameraDistance(bone == null ? 24.0f : bone.getPivotY() * getWidthScale());
                }
            }
        }
    }

    @Override
    public void resetHeadTracking(boolean wasAnimEvaluated) {
        super.resetHeadTracking(wasAnimEvaluated);
        ModelScenePose model2 = getCurrentModel();
        if (model2 != null && isLocalPlayerModel()) {
            if (model2.allHeadBone() != null) {
                model2.allHeadBone().setHidden(false);
            }
        }
    }

    public void updateMolangVars(int i, Int2FloatOpenHashMap int2FloatOpenHashMap) {
        MolangVarHolder varHolder = this.molangVarsMap.computeIfAbsent(i, i2 -> {
            return new MolangVarHolder();
        });
        if (isLocalPlayerModel()) {
            if (varHolder.currentVars == null) {
                varHolder.currentVars = int2FloatOpenHashMap;
                varHolder.applyPendingDeltas();
                if (i == this.currentModelHashId) {
                    this.serverVarContainer = createLocalRoamingStruct(i, int2FloatOpenHashMap);
                    clearAnimationControllers();
                    return;
                }
                return;
            }
            return;
        }
        varHolder.currentVars = int2FloatOpenHashMap;
        varHolder.applyPendingDeltas();
        if (i == this.currentModelHashId) {
            this.serverVarContainer = RoamingStruct.readOnly(int2FloatOpenHashMap);
        }
    }

    public boolean hasMolangVars(int i) {
        return this.molangVarsMap.containsKey(i);
    }

    private void applyMolangDelta(int i, Int2FloatMap int2FloatMap) {
        if (i == this.currentModelHashId && this.entity.getVehicle() != null && this.entity.getVehicle().getFirstPassenger() == this.entity) {
            VehicleCapability.get(this.entity.getVehicle()).ifPresent(cap -> {
                cap.updateFloatMap(int2FloatMap);
            });
        }
    }

    public void enqueueMolangDelta(int i, Int2FloatMap int2FloatMap) {
        if (!isLocalPlayerModel() && !int2FloatMap.isEmpty()) {
            MolangVarHolder varHolder = this.molangVarsMap.computeIfAbsent(i, i2 -> {
                return new MolangVarHolder();
            });
            if (varHolder.currentVars != null) {
                varHolder.currentVars.putAll(int2FloatMap);
            } else {
                varHolder.pendingDeltas.enqueue(int2FloatMap);
            }
            applyMolangDelta(i, int2FloatMap);
        }
    }

    /** Called on the render thread while the first-person camera hides the body. */
    public void advanceCloudMotion() {
        awaitAsyncResult();
        captureFrameRenderState(this.entity.yBodyRot, 0);
        processAnimationImpl(0, false);
    }

    private int lastMotionRoamingRevision = -1;
    private java.util.Map<String, Float> cachedMotionRoamingMap = java.util.Map.of();

    public void tickAnimations() {
        if (isLocalPlayerModel() && this.currentModelHashId != 0) {
            RoamingStruct struct = this.serverVarContainer;
            if (struct != null) {
                RoamingStruct roamingStruct = struct;
                int rev = roamingStruct.revision();
                if (rev != this.lastMotionRoamingRevision) {
                    // 本地变量表不设名字上限（见 RoamingStruct / RoamingPublishWindow）：先收全量，
                    // 发布时再按报文窗口（64 项）显式截断并留 WARN，不再在这里按名字数静默丢弃。
                    java.util.Map<String, Float> current = new java.util.HashMap<>();
                    roamingStruct.forEachVar(name -> {
                        Object value = roamingStruct.getProperty(BoneIds.id(name));
                        if (!name.isBlank()
                                && name.length() <= RoamingStruct.MAX_VAR_NAME_LENGTH && value instanceof Number number
                                && Float.isFinite(number.floatValue())) current.put(name, number.floatValue());
                    });
                    java.util.Map<String, Float> published = RoamingPublishWindow.trim("player.motion.roaming", current);
                    this.cachedMotionRoamingMap = published.isEmpty() ? java.util.Map.of() : java.util.Collections.unmodifiableMap(published);
                    this.lastMotionRoamingRevision = rev;
                }
                ClientMotionSources.roaming(this, this.cachedMotionRoamingMap);
                if (roamingStruct.hasPendingChanges()) {
                    RoamingSyncBatch syncBatch = roamingStruct.consumePendingBoneData();
                    // 本地设置文件全量落盘（本机文件、不上报文，没有 64 限制）。
                    LocalModelSettingsStore.save(this.localSettingsModelId, syncBatch.changedVariables());
                    applyMolangDelta(syncBatch.modelHashId(), syncBatch.changedVariables());
                    java.util.Map<String, Float> changes = new java.util.HashMap<>();
                    for (Int2FloatMap.Entry entry : syncBatch.changedVariables().int2FloatEntrySet()) {
                        String name = BoneIds.name(entry.getIntKey());
                        if (!name.isBlank() && name.length() <= RoamingStruct.MAX_VAR_NAME_LENGTH
                                && Float.isFinite(entry.getFloatValue())) changes.put(name, entry.getFloatValue());
                    }
                    // 增量也要在发布点截断：PeerMotion / CloudPlayerMotion 对 >64 个名字会整批拒收
                    // （IllegalArgumentException -> 整帧运动丢失），截断 + WARN 比整批静默失败安全。
                    ClientMotionSources.roaming(this, RoamingPublishWindow.trim("player.motion.roaming.delta", changes));
                }
            }
        }
    }

    public void copyFrom(PlayerCapability playerCapability) {
        this.molangVarsMap.putAll(playerCapability.molangVarsMap);
        initModelWithTexture(playerCapability.getModelId(), playerCapability.currentTextureName);
        clearModelSwitch();
        getPositionTracker().reset();
        setForceDisabled(playerCapability.isForceDisabled());
        playerCapability.molangVarsMap.clear();
        playerCapability.serverVarContainer = null;
    }

    @Override
    @NotNull
    public LivingAnimatable<Player>.TexturedModelWrapper buildRenderShape(ModelAssembly modelAssembly, boolean isActive) {
        return new TexturedModelWrapper(modelAssembly, isActive, true, true, 600);
    }

    private static class MolangVarHolder {

        public volatile Int2FloatOpenHashMap currentVars;

        public final ObjectArrayFIFOQueue<Int2FloatMap> pendingDeltas = new ObjectArrayFIFOQueue<>(4);

        private MolangVarHolder() {
        }

        public void applyPendingDeltas() {
            while (!this.pendingDeltas.isEmpty()) {
                this.currentVars.putAll(this.pendingDeltas.dequeue());
            }
        }
    }

}
