package com.micaftic.morpher.capability.fabric.client;

import com.micaftic.morpher.capability.VehicleCapability;
import net.minecraft.world.entity.Entity;
import com.micaftic.morpher.YesSteveModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

public final class VehicleCapabilityClientStore {

    private static final ConcurrentMap<UUID, VehicleCapability> STORE = new ConcurrentHashMap<>();

    /** Unloaded entities are pruned once a second, including small stores. */
    private static final AtomicLong LAST_CLEANUP_NANOS = new AtomicLong();

    private VehicleCapabilityClientStore() {
    }

    public static Optional<VehicleCapability> get(Entity entity) {
        if (!STORE.isEmpty() && System.nanoTime() - LAST_CLEANUP_NANOS.get() > 1_000_000_000L) {
            ClientLevel level = Minecraft.getInstance().level;
            if (level != null) {
                STORE.values().removeIf(cap -> cap.entity == null || level.getEntity(cap.entity.getId()) != cap.entity);
                LAST_CLEANUP_NANOS.set(System.nanoTime());
            }
        }
        return Optional.of(STORE.compute(entity.getUUID(), (uuid, existing) ->
                existing != null && existing.entity == entity ? existing : new VehicleCapability(entity)));
    }

    public static Optional<VehicleCapability> getIfPresent(Entity entity) {
        if (STORE.isEmpty() || entity == null) {
            return Optional.empty();
        }
        VehicleCapability existing = STORE.get(entity.getUUID());
        return existing != null && existing.entity == entity ? Optional.of(existing) : Optional.empty();
    }

    public static boolean hasAny() {
        return !STORE.isEmpty();
    }

    public static void clear() {
        clear("manual");
    }

    public static void clear(String reason) {
        int size = STORE.size();
        STORE.clear();
        if (size > 0) {
            YesSteveModel.LOGGER.info("[SM][Lifecycle] event=capabilityClientStoreClear store=vehicle reason={} size={}", reason, size);
        }
    }
}
