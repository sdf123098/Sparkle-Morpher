package com.micaftic.morpher.core.compat.carryon;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/**
 * Shared entry point for "is this player carrying something" inside the host.
 *
 * <p>Delegates to {@link CarryOnCompat}, which is where the version-tolerant detection lives (passenger
 * scan plus a guarded {@code CarryOnData} capability probe). An earlier stub returned {@code NONE} /
 * {@code null} for everything, so every {@code carryon:*} clip in a pack was dead and {@code ctrl.}
 * bindings reported "not carrying" even while the player was visibly holding a block.</p>
 */
public final class CarryOnDataHelper {

    public enum CarryType {
        ENTITY,
        BLOCK,
        PLAYER,
        NONE
    }

    private CarryOnDataHelper() {
    }

    public static boolean isPlayerCarrying(LivingEntity livingEntity) {
        return livingEntity instanceof Player player && CarryOnCompat.isPlayerCarrying(player);
    }

    public static CarryType getCarryType(Player player) {
        return CarryOnCompat.getCarryType(player);
    }
}
