package com.micaftic.morpher.api;

import net.minecraft.world.entity.player.Player;

/**
 * Notification that a player's SPM model changed.
 *
 * <p>Called on the client thread. Implementations must be fast and must not touch rendering state; prepare
 * per-model assets here, draw them elsewhere.</p>
 */
public interface ModelLifecycleListener {

    /** {@code modelId} is now installed (and its assembly is available) on {@code player}. */
    default void onModelInstalled(Player player, String modelId) {
    }

    /** {@code player} no longer wears an SPM model, or the model failed to load. */
    default void onModelCleared(Player player) {
    }
}
