package com.micaftic.morpher.client.gui;

/**
 * Read-only card browsing must not parse a page of models. A card becomes eligible for one
 * on-demand load only after it has been the hovered card continuously for 250 ms. Clicking takes
 * the existing explicit apply path, which is independently single-flight in the model manager.
 */
final class LazyCardHoverGate {
    static final long HOVER_DELAY_NANOS = 250_000_000L;

    private String hoveredModel;
    private long hoveredSinceNanos;
    private boolean requested;

    /** @return true exactly once when this hover matures into a load request */
    boolean update(String modelId, boolean hovered, long nowNanos) {
        if (modelId == null || modelId.isBlank() || !hovered) {
            if (modelId != null && modelId.equals(this.hoveredModel)) {
                clear();
            }
            return false;
        }
        if (!modelId.equals(this.hoveredModel)) {
            this.hoveredModel = modelId;
            this.hoveredSinceNanos = nowNanos;
            this.requested = false;
            return false;
        }
        if (this.requested || nowNanos - this.hoveredSinceNanos < HOVER_DELAY_NANOS) {
            return false;
        }
        this.requested = true;
        return true;
    }

    void clear() {
        this.hoveredModel = null;
        this.hoveredSinceNanos = 0L;
        this.requested = false;
    }
}
