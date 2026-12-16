package com.micaftic.morpher.client.core;

/**
 * Pure per-frame retry / degradation contract for {@link HostAnimationProcessor}.
 *
 * <p>The core evaluates a frame as one transaction. A failed transaction leaves the core clock and
 * pose untouched, so re-asking the same accumulated interval forever is the 4M-step lock-up seen on
 * a cold model switch. This policy never retries that interval: after a terminal STEPS failure the
 * processor rebuilds the collection and anchors the next frame at {@code now}. Previews get one
 * attempt per refresh and can learn missing host bindings across successive refreshes.</p>
 */
public final class HostAnimationRecoveryPolicy {
    public static final int WORLD_MAX_ATTEMPTS = 8;
    public static final int PREVIEW_MAX_ATTEMPTS = 1;
    public static final int MAX_STEPS_RETRIES_PER_FRAME = 1;

    public enum FailureKind {
        STEPS,
        UNRESOLVED_HOST_CALL,
        RUNTIME
    }

    private boolean rebuildRequired;
    private boolean previewDegraded;
    private int consecutiveFailures;
    private int rebuildCount;

    /** Whole-frame evaluation attempts allowed for one frame. */
    public static int maxAttempts(boolean preview) {
        return preview ? PREVIEW_MAX_ATTEMPTS : WORLD_MAX_ATTEMPTS;
    }

    /** Terminal failures keep the static cover; missing bindings get bounded discovery. */
    public boolean canEvaluate(boolean preview) {
        return !preview || !this.previewDegraded;
    }

    public boolean needsCollectionRebuild() {
        return this.rebuildRequired;
    }

    /** Consume the one-shot reanchor request; rebuild exactly once, not on every following frame. */
    public boolean consumeCollectionRebuild() {
        if (!this.rebuildRequired) {
            return false;
        }
        this.rebuildRequired = false;
        this.rebuildCount++;
        return true;
    }

    public void onFrameSuccess() {
        this.rebuildRequired = false;
        this.consecutiveFailures = 0;
    }

    /**
     * Called once when a frame has exhausted its attempt allowance. STEPS can never commit the
     * core clock, so only a fresh collection anchored at the live clock can break the loop.
     */
    public void onFrameAborted(FailureKind kind, boolean preview) {
        if (kind == null) {
            kind = FailureKind.RUNTIME;
        }
        this.consecutiveFailures++;
        if (preview && (kind != FailureKind.UNRESOLVED_HOST_CALL || consecutiveFailures >= WORLD_MAX_ATTEMPTS)) {
            this.previewDegraded = true;
        }
        if (kind == FailureKind.STEPS) {
            this.rebuildRequired = true;
        }
    }

    public void reset() {
        this.rebuildRequired = false;
        this.previewDegraded = false;
        this.consecutiveFailures = 0;
        this.rebuildCount = 0;
    }

    public int consecutiveFailures() {
        return this.consecutiveFailures;
    }

    public int rebuildCount() {
        return this.rebuildCount;
    }
}
