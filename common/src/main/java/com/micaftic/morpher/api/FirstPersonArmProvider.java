package com.micaftic.morpher.api;

/**
 * Third-party integration point for first-person arm rendering.
 *
 * <p>This is the supported alternative to cancelling SPM's first-person arm from a mixin. A mod that owns
 * first-person animations has exactly two options:</p>
 *
 * <ul>
 *   <li><b>Own the arm.</b> Return {@code true} from {@link #claimsArm}. SPM stops submitting its own hand
 *       for that frame and the vanilla arm render stays in place, so the claiming mod animates what it always
 *       animated. This is what the built-in Punchy! adapter does.</li>
 *   <li><b>Drive SPM's arm.</b> Return {@code false} from {@link #claimsArm} and write into
 *       {@link FirstPersonArmPose} from {@link #applyPose}. The pack's own arm geometry is kept and the
 *       provider's deltas are layered on top, which is the right shape for camera sway, weapon kick or any
 *       motion that should survive a model swap.</li>
 * </ul>
 *
 * <p>Both methods are called on the render thread once per arm per frame. Keep them allocation free and
 * never throw: an exception disables the provider for the rest of the session.</p>
 */
public interface FirstPersonArmProvider {

    /** Stable id for logs, conventionally the mod id. */
    String id();

    /**
     * Whether this provider takes the first-person arm for this frame.
     *
     * <p>Polled before SPM renders its hand. Returning {@code true} means "do not draw the SPM arm"; the
     * vanilla arm (and the claiming mod's own animation of it) is used instead.</p>
     */
    default boolean claimsArm(FirstPersonArmContext context) {
        return false;
    }

    /**
     * Layers this provider's motion onto SPM's arm pose. Only called when {@link #claimsArm} returned
     * {@code false}.
     */
    default void applyPose(FirstPersonArmContext context, FirstPersonArmPose pose) {
    }
}
