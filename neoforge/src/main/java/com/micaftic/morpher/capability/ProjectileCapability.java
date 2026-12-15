package com.micaftic.morpher.capability;

import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;
import com.micaftic.morpher.client.entity.SpmProjectileEntity;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;

import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

public class ProjectileCapability extends SpmProjectileEntity {

    private static final ConcurrentMap<UUID, ProjectileCapability> STORE = new ConcurrentHashMap<>();
    private static final AtomicLong LAST_CLEANUP_NANOS = new AtomicLong();

    public static Optional<ProjectileCapability> get(Entity entity) {
        if (!(entity instanceof Projectile projectile)) {
            return Optional.empty();
        }
        return get(projectile);
    }

    public static Optional<ProjectileCapability> get(Projectile projectile) {
        if (projectile == null || !projectile.level().isClientSide()) return Optional.empty();
        pruneStaleEntries();
        return Optional.of(STORE.compute(projectile.getUUID(), (uuid, existing) ->
                existing != null && existing.entity == projectile ? existing : new ProjectileCapability(projectile)));
    }

    public static Optional<ProjectileCapability> getIfPresent(Entity entity) {
        if (STORE.isEmpty() || !(entity instanceof Projectile projectile)) return Optional.empty();
        return getIfPresent(projectile);
    }

    public static Optional<ProjectileCapability> getIfPresent(Projectile projectile) {
        if (STORE.isEmpty() || projectile == null || !projectile.level().isClientSide()) return Optional.empty();
        ProjectileCapability existing = STORE.get(projectile.getUUID());
        return existing != null && existing.entity == projectile ? Optional.of(existing) : Optional.empty();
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

    public ProjectileCapability(Projectile projectile) {
        super(projectile);
    }

    public void updateModelId(String str) {
        setModelId(str);
        markModelInitialized();
    }

    public void setFloatProperties(Int2FloatOpenHashMap int2FloatOpenHashMap) {
        if (int2FloatOpenHashMap != null) {
            this.floatProperties = RoamingStruct.readOnly(int2FloatOpenHashMap);
        } else {
            this.floatProperties = null;
        }
    }

    @Override
    public void setupAnim(float seekTime, boolean isFirstPerson) {
        super.setupAnim(seekTime, isFirstPerson);
        getEvaluationContext().setRoamingProperties(this.floatProperties);
    }
}
