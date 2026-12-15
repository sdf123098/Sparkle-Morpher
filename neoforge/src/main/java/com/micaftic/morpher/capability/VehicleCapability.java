package com.micaftic.morpher.capability;

import com.micaftic.morpher.client.ClientModelManager;
import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;
import com.micaftic.morpher.client.entity.SpmVehicleEntity;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

public class VehicleCapability extends SpmVehicleEntity implements com.micaftic.morpher.client.entity.RoamingPropertyHolder {

    private static final ConcurrentMap<UUID, VehicleCapability> STORE = new ConcurrentHashMap<>();
    private static final AtomicLong LAST_CLEANUP_NANOS = new AtomicLong();

    public static Optional<VehicleCapability> get(Entity entity) {
        if (entity == null || !entity.level().isClientSide()) return Optional.empty();
        pruneStaleEntries();
        return Optional.of(STORE.compute(entity.getUUID(), (uuid, existing) ->
                existing != null && existing.entity == entity ? existing : new VehicleCapability(entity)));
    }

    public static Optional<VehicleCapability> getIfPresent(Entity entity) {
        if (STORE.isEmpty() || entity == null || !entity.level().isClientSide()) return Optional.empty();
        VehicleCapability existing = STORE.get(entity.getUUID());
        return existing != null && existing.entity == entity ? Optional.of(existing) : Optional.empty();
    }

    public static boolean hasAny() {
        return !STORE.isEmpty();
    }

    public static void clear() {
        STORE.clear();
    }

    private static void pruneStaleEntries() {
        if (STORE.isEmpty()) return;
        long now = System.nanoTime();
        long prev = LAST_CLEANUP_NANOS.get();
        if (now - prev > 1_000_000_000L && LAST_CLEANUP_NANOS.compareAndSet(prev, now)) {
            ClientLevel level = Minecraft.getInstance().level;
            if (level != null) {
                STORE.values().removeIf(cap -> cap.entity == null || level.getEntity(cap.entity.getId()) != cap.entity);
            }
        }
    }

    @Nullable
    private RoamingStruct floatProperties;

    public VehicleCapability(Entity entity) {
        super(entity);
    }

    @Override
    protected void refreshModel() {
        ClientModelManager.getModelContext(this.getModelId()).ifPresent(assembly -> {
            if (this.renderShape == null || this.renderShape.isDefault || assembly != this.renderShape.context) {
                this.renderShape = buildRenderShape(assembly, false);
            }
        });
        if (this.renderShape != null) {
            if ((this.renderShape.context != this.modelAssembly || this.renderShape.isDefault != this.loaded) && this.renderShape.isValid()) {
                this.modelAssembly = this.renderShape.context;
                this.loaded = this.renderShape.isDefault;
                onModelLoaded(this.modelAssembly);
                initAnimationControllers(getAnimationProcessor(), this.modelAssembly.getExpressionCache().getEvents());
                return;
            }
            return;
        }
        if (this.modelAssembly != null) {
            clearModel();
        }
    }

    public void setOwnerModelId(String str) {
        setModelId(str);
        markModelInitialized();
    }

    public void setFloatMap(@NotNull Int2FloatOpenHashMap int2FloatOpenHashMap) {
        this.floatProperties = RoamingStruct.readOnly(int2FloatOpenHashMap);
    }

    public void updateFloatMap(@NotNull Int2FloatMap int2FloatMap) {
        if (this.floatProperties == null) {
            this.floatProperties = RoamingStruct.readOnly(new Int2FloatOpenHashMap());
        }
        this.floatProperties.merge(int2FloatMap);
    }

    @Override
    @Nullable
    public com.micaftic.morpher.client.animation.molang.struct.RoamingStruct getServerVarContainer() {
        return this.floatProperties;
    }
}
