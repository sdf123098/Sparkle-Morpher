package com.micaftic.morpher.client.core;

import com.micaftic.morpher.core.config.ConfigPolicies;
import dev.spm.core.scene.CardScriptBudgetPolicy;
import dev.spm.core.scene.PreviewLimitMode;

/** Animate lightweight cards by default. Set cardPreviewLiveAnimation to false to opt out. */
public final class CardPreviewIsolationPolicy {
    public static final String LIVE_PREVIEW_PROPERTY = "sparkle_morpher.cardPreviewLiveAnimation";
    /** Kept for backward compatibility; dynamic sizing uses {@link CardScriptBudgetPolicy}. */
    public static final int CARD_PREVIEW_BUDGET_STEPS = CardScriptBudgetPolicy.DEFAULT_MIN_FRAME_STEPS;
    // Core 1.4.0+ reserves interpreter leases per expression. Large authored cards and UNLIMITED mode
    // receive the full ceiling so visibility channels evaluate cleanly before drawing.
    public static final int LOCAL_AUTHORED_STEPS = CardScriptBudgetPolicy.UNLIMITED_FRAME_STEPS;
    // Local previews with an explicit animation can depend on visibility keys to hide props.
    private static final int MAX_AUTHORED_LOCAL_BONES = 4096;
    public static final int MAX_LIVE_PREVIEW_BONES = CardScriptBudgetPolicy.DEFAULT_MAX_LIVE_BONES;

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
        return liveCardPreviewAllowed(boneCount, ConfigPolicies.cardPreviewLimitMode());
    }

    public static boolean liveCardPreviewAllowed(int boneCount, PreviewLimitMode mode) {
        return CardScriptBudgetPolicy.liveCardPreviewAllowed(boneCount, liveCardPreviewEnabled(), mode);
    }
}
