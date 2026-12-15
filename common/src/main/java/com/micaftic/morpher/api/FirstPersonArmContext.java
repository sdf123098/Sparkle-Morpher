package com.micaftic.morpher.api;

import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;

/**
 * Per-frame state handed to {@link FirstPersonArmProvider}s while the local player's first-person arm is
 * being rendered.
 *
 * @param player     the local player the arm belongs to
 * @param arm        which arm is being rendered this pass
 * @param modelId    the SPM model currently worn by {@code player}
 * @param partialTick render partial tick, so providers can interpolate their own curves
 * @param preview    true when the arm is drawn into a GUI preview rather than the world
 */
public record FirstPersonArmContext(Player player, HumanoidArm arm, String modelId, float partialTick,
                                    boolean preview) {
}
