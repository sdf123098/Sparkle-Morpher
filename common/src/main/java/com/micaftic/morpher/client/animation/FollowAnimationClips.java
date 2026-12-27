package com.micaftic.morpher.client.animation;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Recognises the "detached follower" clip YSM packs ship as {@code follow_animation}.
 *
 * <p>Several Chinese-authored packs (临战爱丽丝's 扫地机器人, and any pack built from the same template)
 * put the world-space follow integrator of a detached part into one clip and never reference it from
 * an animation controller: the clip itself is played continuously by the engine. Its content is the
 * only place the {@code v.follow_*} targets are written:</p>
 *
 * <pre>{@code
 * "follow_animation": { "loop": true, "bones": {
 *     "6axis": { "position": ["(v.follow_6axis_x - q.position(0))*16/0.7*math.cos(...)", ...] },
 *     "Root_nobike2_follow_molang": { "scale": "v.follow_def_6axis_x = ysm.bone_pivot_abs('6axis').z*... " } } }
 * }</pre>
 *
 * <p>Without that clip being evaluated the {@code v.follow_*} variables stay 0 and the part's position
 * collapses to {@code -q.position(...)}, i.e. the follower parks near the world origin instead of
 * following the player. SPM has no controller-driven route to this clip, so it gets a permanent slot
 * of its own.</p>
 */
public final class FollowAnimationClips {

    /** Exact clip names YSM packs use, in priority order. */
    private static final List<String> EXACT = List.of(
            "follow_animation",
            "follow_anim",
            "follow"
    );

    private FollowAnimationClips() {
    }

    /** Whether a clip name is one of the recognised follow-integrator names. */
    public static boolean matches(String name) {
        return indexOf(name) >= 0;
    }

    /**
     * Picks the follow-integrator clip out of {@code clipNames}, preferring the canonical spelling and
     * falling back to a case-insensitive match. Returns {@code null} when the pack has none.
     */
    public static String pick(Collection<String> clipNames) {
        if (clipNames == null || clipNames.isEmpty()) {
            return null;
        }
        for (String exact : EXACT) {
            if (clipNames.contains(exact)) {
                return exact;
            }
        }
        String best = null;
        int bestRank = Integer.MAX_VALUE;
        for (String candidate : clipNames) {
            int rank = indexOf(candidate);
            if (rank >= 0 && rank < bestRank) {
                best = candidate;
                bestRank = rank;
            }
        }
        return best;
    }

    private static int indexOf(String name) {
        if (name == null) {
            return -1;
        }
        String trimmed = name.trim();
        if (trimmed.isEmpty()) {
            return -1;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        for (int i = 0; i < EXACT.size(); i++) {
            if (EXACT.get(i).equals(lower)) {
                return i;
            }
        }
        return -1;
    }
}
