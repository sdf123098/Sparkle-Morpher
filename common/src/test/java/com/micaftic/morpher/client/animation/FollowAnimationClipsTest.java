package com.micaftic.morpher.client.animation;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code follow_animation} is the clip a pack uses for its detached-follower integrator. It is never
 * referenced by a controller, so the host has to find it by name; a miss means every world-anchored
 * part of the model stops following the player.
 */
class FollowAnimationClipsTest {

    @Test
    void picksTheCanonicalClipName() {
        Set<String> clips = new LinkedHashSet<>(List.of("idle", "walk", "follow_animation", "run"));
        assertEquals("follow_animation", FollowAnimationClips.pick(clips));
    }

    @Test
    void canonicalNameWinsOverFallbacksRegardlessOfIterationOrder() {
        Set<String> clips = new LinkedHashSet<>(List.of("follow", "follow_animation", "follow_anim"));
        assertEquals("follow_animation", FollowAnimationClips.pick(clips));
    }

    @Test
    void acceptsFallbacksWhenTheCanonicalNameIsAbsent() {
        assertEquals("follow_anim", FollowAnimationClips.pick(List.of("follow_anim")));
        assertEquals("follow", FollowAnimationClips.pick(List.of("follow")));
    }

    @Test
    void isCaseInsensitiveAndTrims() {
        assertEquals("Follow_Animation", FollowAnimationClips.pick(List.of("Follow_Animation")));
        assertEquals(" follow ", FollowAnimationClips.pick(List.of(" follow ")));
    }

    @Test
    void ignoresUnrelatedFollowLikeNames() {
        assertNull(FollowAnimationClips.pick(List.of("follow_pose", "followers", "idle")));
        assertFalse(FollowAnimationClips.matches("follow_pose"));
        assertTrue(FollowAnimationClips.matches("follow_animation"));
    }

    @Test
    void missingClipsAreReportedAsNull() {
        assertNull(FollowAnimationClips.pick(null));
        assertNull(FollowAnimationClips.pick(List.of()));
        assertNull(FollowAnimationClips.pick(List.of("idle", "walk")));
    }
}
