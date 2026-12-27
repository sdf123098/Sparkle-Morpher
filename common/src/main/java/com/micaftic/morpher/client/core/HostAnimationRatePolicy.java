package com.micaftic.morpher.client.core;

/**
 * Distance / visibility sampling tiers for animation evaluation, mirroring upstream YSM
 * {@code AnimatableEntity#getFrameRateLimit()}:
 *
 * <pre>
 *   previous frame not rendered      -> 10 Hz
 *   distance to the local player > 64 -> 30 Hz
 *   distance to the local player > 40 -> 60 Hz
 *   otherwise                         -> monitor refresh rate
 * </pre>
 *
 * <p>Kept as a pure function so the ladder is testable without a Minecraft client; the caller
 * ({@link HostAnimatable#getRefreshRate()}) only supplies distance and visibility facts, and the
 * resulting value is pushed into the existing {@link HostRateLimiter} — no second clock.</p>
 *
 * <p>Gated by {@code ANIMATION_DISTANCE_LOD} (default off). Notes on the boundaries: the distance
 * comparisons are strict ({@code > 64}, {@code > 40}), so an entity exactly 40 blocks away still runs
 * at the refresh rate; and the local player is exempt from the "not rendered last frame" tier, whose
 * first-person camera legitimately skips the third-person model.</p>
 */
public final class HostAnimationRatePolicy {

    /** Previous render frame did not draw this animatable at all (culled / off screen). */
    public static final int HIDDEN_HZ = 10;

    /** Farther than {@link #FAR_DISTANCE} blocks. */
    public static final int FAR_HZ = 30;

    /** Farther than {@link #MID_DISTANCE} blocks. */
    public static final int MID_HZ = 60;

    public static final double FAR_DISTANCE = 64.0;

    public static final double MID_DISTANCE = 40.0;

    private static final double FAR_DISTANCE_SQR = FAR_DISTANCE * FAR_DISTANCE;

    private static final double MID_DISTANCE_SQR = MID_DISTANCE * MID_DISTANCE;

    private HostAnimationRatePolicy() {
    }

    /**
     * @param refreshRateHz          monitor refresh rate, the ceiling for every tier
     * @param hasPreviousFrame       {@code false} until the animatable has been drawn once (no tiering yet)
     * @param renderedInPreviousFrame whether the renderer drew this animatable in the previous scene frame
     * @param localPlayer            {@code true} for the client's own model
     * @param distanceSquared        squared distance to the local player (ignored when {@code localPlayer})
     * @return sampling ceiling in Hz, never above {@code refreshRateHz}
     */
    public static int frameRateLimit(
            int refreshRateHz,
            boolean hasPreviousFrame,
            boolean renderedInPreviousFrame,
            boolean localPlayer,
            double distanceSquared) {
        int limit = refreshRateHz;
        if (hasPreviousFrame && !renderedInPreviousFrame && !localPlayer) {
            limit = HIDDEN_HZ;
        } else if (distanceSquared > FAR_DISTANCE_SQR) {
            limit = FAR_HZ;
        } else if (distanceSquared > MID_DISTANCE_SQR) {
            limit = MID_HZ;
        }
        return Math.min(limit, refreshRateHz);
    }
}
