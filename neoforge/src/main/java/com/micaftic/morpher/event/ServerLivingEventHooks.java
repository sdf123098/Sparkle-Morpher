package com.micaftic.morpher.event;

import com.micaftic.morpher.core.api.entity.EntityDataBridge;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.LivingEntity;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ServerLivingEventHooks {
    public static final String SHIELD_BLOCK_COOLDOWN_TAG = "ysm$shield_block_cooldown";
    private static final int MAX_TRACKED_ENTITIES = 64;
    private static final ConcurrentHashMap<UUID, Boolean> ACTIVE_COOLDOWNS = new ConcurrentHashMap<>();

    private ServerLivingEventHooks() {
    }

    public static void onShieldBlock(LivingEntity entity) {
        if (ACTIVE_COOLDOWNS.size() >= MAX_TRACKED_ENTITIES) {
            ACTIVE_COOLDOWNS.clear();
        }
        EntityDataBridge.getPersistentData(entity).putInt(SHIELD_BLOCK_COOLDOWN_TAG, 5);
        ACTIVE_COOLDOWNS.put(entity.getUUID(), Boolean.TRUE);
    }

    public static void onLivingTick(LivingEntity entity) {
        if (ACTIVE_COOLDOWNS.isEmpty() || !ACTIVE_COOLDOWNS.containsKey(entity.getUUID())) {
            return;
        }
        CompoundTag data = EntityDataBridge.getPersistentData(entity);
        if (data.contains(SHIELD_BLOCK_COOLDOWN_TAG)) {
            int ticks = data.getInt(SHIELD_BLOCK_COOLDOWN_TAG).orElse(0);
            if (ticks > 0) {
                data.putInt(SHIELD_BLOCK_COOLDOWN_TAG, ticks - 1);
            } else {
                data.remove(SHIELD_BLOCK_COOLDOWN_TAG);
                ACTIVE_COOLDOWNS.remove(entity.getUUID());
            }
        } else {
            ACTIVE_COOLDOWNS.remove(entity.getUUID());
        }
    }

    public static boolean isShieldBlockOnCooldown(LivingEntity livingEntity) {
        if (ACTIVE_COOLDOWNS.isEmpty() || !ACTIVE_COOLDOWNS.containsKey(livingEntity.getUUID())) {
            return false;
        }
        return EntityDataBridge.getPersistentData(livingEntity).contains(SHIELD_BLOCK_COOLDOWN_TAG);
    }
}
