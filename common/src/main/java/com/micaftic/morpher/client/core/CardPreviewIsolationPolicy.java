package com.micaftic.morpher.client.core;

/**
 * Card covers are deliberately static by default: a model-list grid must not run world-grade
 * timelines or build heavy PIP meshes. Detail preview and the world are not affected.
 *
 * <p>Rollback / opt-in: {@code -Dsparkle_morpher.cardPreviewLiveAnimation=true} re-enables live
 * card animation for lightweight skeletons only, with a much smaller script budget. Heavy cards
 * stay static instead of spending a 4M-step frame in the render loop.</p>
 */
public final class CardPreviewIsolationPolicy {
    public static final String LIVE_PREVIEW_PROPERTY = "sparkle_morpher.cardPreviewLiveAnimation";
    /** Enough for ordinary idle clips (default ~4k), far below spark (~335k) and Alice (~69k + mesh). */
    public static final int CARD_PREVIEW_BUDGET_STEPS = 200_000;
    public static final int MAX_LIVE_PREVIEW_BONES = 2_048;

    private CardPreviewIsolationPolicy() {
    }

    public static boolean liveCardPreviewEnabled() {
        return Boolean.getBoolean(LIVE_PREVIEW_PROPERTY);
    }

    public static boolean liveCardPreviewAllowed(int boneCount) {
        return liveCardPreviewEnabled() && boneCount > 0 && boneCount <= MAX_LIVE_PREVIEW_BONES;
    }
}
