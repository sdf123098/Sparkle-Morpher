package com.micaftic.morpher.client.core;

/** Animate lightweight cards by default. Set cardPreviewLiveAnimation to false to opt out. */
public final class CardPreviewIsolationPolicy {
    public static final String LIVE_PREVIEW_PROPERTY = "sparkle_morpher.cardPreviewLiveAnimation";
    /** Initial script allowance per card refresh. */
    public static final int CARD_PREVIEW_BUDGET_STEPS = 200_000;
    // Core 1.4.0 reserves interpreter leases per expression. Large authored cards need a higher
    // ceiling to evaluate visibility channels before the mesh is drawn.
    public static final int LOCAL_AUTHORED_STEPS = 16_000_000;
    // Local previews with an explicit animation can depend on visibility keys to hide props.
    private static final int MAX_AUTHORED_LOCAL_BONES = 4096;
    public static final int MAX_LIVE_PREVIEW_BONES = 2_048;

    static boolean largeAuthoredPreviewAllowed(int bones, boolean local, String animation, boolean dualRig) {
        return local && animation != null && !animation.isBlank() && liveCardPreviewEnabled()
                && bones > MAX_LIVE_PREVIEW_BONES && (bones <= MAX_AUTHORED_LOCAL_BONES || dualRig);
    }

    private CardPreviewIsolationPolicy() {
    }

    public static boolean liveCardPreviewEnabled() {
        return Boolean.parseBoolean(System.getProperty(LIVE_PREVIEW_PROPERTY, "true"));
    }

    public static boolean liveCardPreviewAllowed(int boneCount) {
        return liveCardPreviewEnabled() && boneCount > 0 && boneCount <= MAX_LIVE_PREVIEW_BONES;
    }
}
