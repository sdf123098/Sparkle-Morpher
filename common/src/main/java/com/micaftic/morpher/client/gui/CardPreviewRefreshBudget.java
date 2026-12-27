package com.micaftic.morpher.client.gui;

import dev.spm.core.scene.CardRefreshScheduler;
import dev.spm.core.scene.PreviewLimitMode;

/**
 * Host adapter over {@link CardRefreshScheduler} constants and rules in {@code spm-core}.
 *
 * <p>Focused cards (hovered/selected) run on an isolated 60 Hz priority lane in {@code DEFAULT}
 * mode; unfocused cards target 30 Hz with EMA-scaled concurrency; {@code UNLIMITED} removes all
 * interval, count, and frame-time caps. Advances the rotating cursor monotonically by the number
 * of unfocused updates so wrap-around callers cannot skip tail slots, and preserves
 * {@code skippedDirtySlot} across idle frames.</p>
 */
final class CardPreviewRefreshBudget {
    static final int MAX_REFRESHES = CardRefreshScheduler.DEFAULT_MAX_UNFOCUSED_REFRESHES;
    static final long MAX_WORK_NANOS = CardRefreshScheduler.DEFAULT_UNFOCUSED_BUDGET_NANOS;
    static final long ANIMATION_INTERVAL = CardRefreshScheduler.UNFOCUSED_INTERVAL_NANOS;
    private static final long HIGH_COST_NANOS = 2_500_000L;
    private static final long MEDIUM_COST_NANOS = 1_200_000L;
    private static final long MAX_DEBT_NANOS = MAX_WORK_NANOS * 2L;
    private static final long MAX_DEBT_SLICE_NANOS = MAX_WORK_NANOS / 2L;

    private long nextSyntheticFrameId;
    private long lastFrameId = Long.MIN_VALUE;
    private int cursor;
    private int start;
    private int slots;
    private int updates;
    private int lastFrameUpdates;
    private int maxRefreshesThisFrame = MAX_REFRESHES;
    private long workNanos;
    private long debtNanos;
    private long emaCardNanos = 500_000L;
    private int skippedDirtySlot = -1;
    private PreviewLimitMode currentMode = PreviewLimitMode.DEFAULT;
    private boolean rotateFirst;

    void beginFrame(long now, int visibleSlots) {
        beginFrame(++nextSyntheticFrameId, now, visibleSlots, 0L, PreviewLimitMode.DEFAULT);
    }

    void beginFrame(long now, int visibleSlots, long previousRenderNanos) {
        beginFrame(++nextSyntheticFrameId, now, visibleSlots, previousRenderNanos, PreviewLimitMode.DEFAULT);
    }

    void beginFrame(long frameId, long now, int visibleSlots, long previousRenderNanos, PreviewLimitMode mode) {
        if (frameId == lastFrameId) {
            return;
        }
        lastFrameId = frameId;
        currentMode = mode == null ? PreviewLimitMode.DEFAULT : mode;
        slots = Math.max(0, visibleSlots);
        updates = 0;

        if (currentMode == PreviewLimitMode.UNLIMITED) {
            debtNanos = 0L;
            workNanos = 0L;
            maxRefreshesThisFrame = Integer.MAX_VALUE;
            lastFrameUpdates = 0;
            skippedDirtySlot = -1;
            start = 0;
            return;
        }

        if (lastFrameUpdates > 0 && previousRenderNanos > 0L) {
            long perCard = previousRenderNanos / lastFrameUpdates;
            emaCardNanos = (emaCardNanos * 3L + perCard) / 4L;
        }
        if (previousRenderNanos > MAX_WORK_NANOS) {
            debtNanos = Math.min(MAX_DEBT_NANOS, debtNanos + (previousRenderNanos - MAX_WORK_NANOS));
        } else if (previousRenderNanos == 0L && lastFrameUpdates == 0 && debtNanos > 0L) {
            debtNanos = Math.max(0L, debtNanos - MAX_DEBT_SLICE_NANOS);
        }

        long debtSlice = Math.min(debtNanos, MAX_DEBT_SLICE_NANOS);
        debtNanos -= debtSlice;

        if (emaCardNanos > HIGH_COST_NANOS) {
            maxRefreshesThisFrame = 2;
        } else if (emaCardNanos > MEDIUM_COST_NANOS) {
            maxRefreshesThisFrame = 4;
        } else {
            maxRefreshesThisFrame = MAX_REFRESHES;
        }

        // Preserve skippedDirtySlot across idle frames before resetting it for the new frame.
        if (lastFrameUpdates == 0 && skippedDirtySlot >= 0 && slots > 0) {
            cursor = Math.floorMod(skippedDirtySlot, slots);
        }
        skippedDirtySlot = -1;
        lastFrameUpdates = 0;
        workNanos = debtSlice;
        start = slots == 0 ? 0 : Math.floorMod(cursor, slots);
    }

    boolean mayRefresh(int slot) {
        return mayRefreshDirty(slot, false);
    }

    boolean mayRefreshDirty(int slot, boolean focused) {
        if (slots <= 0 || slot < 0 || slot >= slots) {
            return false;
        }
        if (currentMode == PreviewLimitMode.UNLIMITED || focused) {
            return true;
        }
        if (updates >= maxRefreshesThisFrame || workNanos >= MAX_WORK_NANOS) {
            if (skippedDirtySlot < 0) {
                skippedDirtySlot = slot;
            }
            return false;
        }
        int window = Math.min(slots, maxRefreshesThisFrame);
        if (Math.floorMod(slot - start, slots) < window) {
            return true;
        }
        if (skippedDirtySlot < 0) {
            skippedDirtySlot = slot;
        }
        return false;
    }

    boolean mayRefreshDirty(int slot, boolean focused, int totalDirtySlots) {
        if (totalDirtySlots <= Math.max(1, maxRefreshesThisFrame)) {
            return mayRefreshDirty(slot, true);
        }
        return mayRefreshDirty(slot, focused);
    }

    void recordRefresh(long elapsedNanos) {
        recordRefresh(slots > 0 ? Math.floorMod(start + updates, slots) : 0, false, elapsedNanos);
    }

    void recordRefresh(int slot, long elapsedNanos) {
        recordRefresh(slot, false, elapsedNanos);
    }

    void recordRefresh(int slot, boolean focused, long elapsedNanos) {
        if (currentMode == PreviewLimitMode.UNLIMITED || focused) {
            return;
        }
        updates++;
        lastFrameUpdates = updates;
        long clamped = Math.max(0L, elapsedNanos);
        workNanos += clamped;
        if (clamped > 0L) {
            emaCardNanos = (emaCardNanos * 3L + clamped) / 4L;
        }
        if (slots > 0) {
            // Advance monotonically from start by the number of unfocused updates this frame so
            // wrap-around callers visiting slot 0 before tail slots (e.g. 18, 19) cannot skip them.
            cursor = (start + updates) % slots;
        }
    }

    int maxRefreshesThisFrame() {
        return maxRefreshesThisFrame;
    }

    int cursor() {
        return cursor;
    }

    int firstSlot(int focus) {
        if (focus < 0 || slots < 2) return focus;
        rotateFirst = !rotateFirst;
        return rotateFirst ? focus : start;
    }

    static int slotAt(int order, int focus) {
        if (focus < 0 || order > focus) return order;
        return order == 0 ? focus : order - 1;
    }

    static long animationInterval(boolean focused) {
        return animationInterval(focused, PreviewLimitMode.DEFAULT);
    }

    static long animationInterval(boolean focused, PreviewLimitMode mode) {
        return CardRefreshScheduler.animationIntervalNanos(focused, mode);
    }

    static long animationRevision(long now, int slot) {
        return animationRevision(0L, now, slot, ANIMATION_INTERVAL);
    }

    static long animationRevision(long now, int slot, long intervalNanos) {
        return animationRevision(0L, now, slot, intervalNanos);
    }

    static long animationRevision(long frameId, long now, int slot, long intervalNanos) {
        return CardRefreshScheduler.animationRevision(frameId, now, slot, intervalNanos);
    }
}
