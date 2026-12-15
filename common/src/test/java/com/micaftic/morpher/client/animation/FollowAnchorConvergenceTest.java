package com.micaftic.morpher.client.animation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract of the detached-follower feedback loop that packs write in Molang.
 *
 * <p>{@code follow_animation} closes over its own bone's absolute pivot:</p>
 * <pre>
 * def      = anchor * 0.7/16 + q.position                 // desired point
 * v.follow += min(0.2 * |def - v.follow|, 0.4)           // spring, at most 0.4 blocks per 0.01 s
 * position = (v.follow - q.position) * 16/0.7            // back to model pixels
 * </pre>
 *
 * <p>Both unit conversions cancel, so the loop's behaviour is decided entirely by what {@code anchor}
 * contains:</p>
 * <ul>
 *   <li>host reports the bone <b>anchor</b> (parent frame, own animation excluded): {@code def} is a small
 *       constant offset from the player, the spring reaches it and the part settles next to the player;</li>
 *   <li>host reports {@code anchor + own position} (pre-2.4.2): the spring has no fixed point — each tick it
 *       walks the full 0.4-block step away from the player, so the part "moves but runs away"
 *       (临战爱丽丝's 扫地机器人 parked ~17 blocks behind the player).</li>
 * </ul>
 *
 * <p>Pure math on purpose: it stays a fast regression guard without a corpus pack.</p>
 */
class FollowAnchorConvergenceTest {

    private static final double PX_PER_BLOCK = 16.0 / 0.7;
    private static final double ANCHOR_PX = -16.0;
    private static final double PLAYER_X = 623.269;
    private static final int STEPS = 400;

    @Test
    void anchorFeedbackSettlesNextToThePlayer() {
        double follow = PLAYER_X;
        double positionPx = 16.0 * PX_PER_BLOCK; // seeded 16 blocks away, the state the bug produced
        double previous = Double.MAX_VALUE;
        for (int step = 0; step < STEPS; step++) {
            double def = ANCHOR_PX / PX_PER_BLOCK + PLAYER_X;
            double delta = def - follow;
            double stepLength = Math.min(0.2 * Math.abs(delta), 0.4);
            follow += stepLength * Math.signum(delta);
            previous = positionPx;
            positionPx = (follow - PLAYER_X) * PX_PER_BLOCK;
        }
        double blocks = Math.abs(positionPx) / PX_PER_BLOCK;
        assertTrue(blocks <= 2.0, "follower must settle within 2 blocks, but parked at " + blocks);
        assertTrue(Math.abs(positionPx) <= Math.abs(previous) + 1e-6,
                "the loop must not grow once it is next to the player");
    }

    @Test
    void ownPositionFeedbackWalksAway() {
        double follow = PLAYER_X;
        double positionPx = 16.0 * PX_PER_BLOCK;
        for (int step = 0; step < STEPS; step++) {
            // Pre-fix host: the anchor the pack reads already contains the bone's own position.
            double def = (ANCHOR_PX + positionPx) / PX_PER_BLOCK + PLAYER_X;
            double delta = def - follow;
            double stepLength = Math.min(0.2 * Math.abs(delta), 0.4);
            follow += stepLength * Math.signum(delta);
            positionPx = (follow - PLAYER_X) * PX_PER_BLOCK;
        }
        double blocks = Math.abs(positionPx) / PX_PER_BLOCK;
        assertTrue(blocks > 2.0,
                "unit-gain loop is expected to keep growing (that is the bug); it collapsed to " + blocks
                        + " blocks, so this test needs revisiting");
    }
}
