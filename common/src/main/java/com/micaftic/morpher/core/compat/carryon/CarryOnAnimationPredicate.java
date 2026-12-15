package com.micaftic.morpher.core.compat.carryon;

import com.micaftic.morpher.client.animation.IAnimationPredicate;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * Plays the Carry On compatibility clips shipped inside {@code carryon.animation.json}.
 *
 * <p>YSM's documented clip set (the one packs author against) is:</p>
 * <ul>
 *   <li>{@code carryon:block} — carrying a block, looping;</li>
 *   <li>{@code carryon:entity} — carrying a mob, looping;</li>
 *   <li>{@code carryon:player} — carrying another player, looping;</li>
 *   <li>{@code carryon:princess} — <em>this</em> player being carried, looping.</li>
 * </ul>
 *
 * <p>{@code player.carry_on} is registered by {@code PlayerAnimationController} only when
 * {@link CarryOnCompat#getControllerFactory()} returns a factory, so this predicate is never
 * instantiated without the mod present.</p>
 */
public final class CarryOnAnimationPredicate implements IAnimationPredicate<CustomPlayerEntity> {

    public static final String CLIP_BLOCK = "carryon:block";
    public static final String CLIP_ENTITY = "carryon:entity";
    public static final String CLIP_PLAYER = "carryon:player";
    public static final String CLIP_PRINCESS = "carryon:princess";

    @Override
    public HostPlayState.Decision predicate(HostActionEvent<CustomPlayerEntity> event) {
        CustomPlayerEntity animatable = event.getAnimatable();
        Player player = animatable == null ? null : animatable.getEntity();
        if (player == null) {
            return HostPlayState.Decision.STOP;
        }
        CarryOnDataHelper.CarryType type = CarryOnDataHelper.getCarryType(player);
        if (type == null || type == CarryOnDataHelper.CarryType.NONE) {
            // Not carrying anything: the only remaining Carry On state is being carried ourselves.
            Entity vehicle = player.getVehicle();
            if (vehicle instanceof Player && CarryOnDataHelper.isPlayerCarrying((Player) vehicle)) {
                return IAnimationPredicate.playLoopAnimation(event, CLIP_PRINCESS);
            }
            return HostPlayState.Decision.STOP;
        }
        String clip = switch (type) {
            case BLOCK -> CLIP_BLOCK;
            case ENTITY -> CLIP_ENTITY;
            case PLAYER -> CLIP_PLAYER;
            case NONE -> null;
        };
        if (clip == null) {
            return HostPlayState.Decision.STOP;
        }
        return IAnimationPredicate.playLoopAnimation(event, clip);
    }
}
