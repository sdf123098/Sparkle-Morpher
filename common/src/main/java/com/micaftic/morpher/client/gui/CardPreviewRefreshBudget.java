package com.micaftic.morpher.client.gui;

/**
 * Fair, bounded card preview refresh scheduler; the main preview is independent of this grid budget.
 *
 * <p>Key invariants:
 * <ul>
 *   <li>Dirty-only admission: callers check cache dirtiness before requesting budget so static
 *       cached cards never consume refresh slots or stall hovered/cold cards.</li>
 *   <li>Adaptive concurrency cap: an EMA of per-card render time scales concurrency between
 *       {@code 4 -> 2 -> 1} when heavy models dominate a page.</li>
 *   <li>Amortized cross-frame debt: an expensive previous frame trims budget smoothly without
 *       hard-locking the entire next frame or advancing the round-robin cursor past skipped slots.</li>
 * </ul>
 */
final class CardPreviewRefreshBudget {
    static final int MAX_REFRESHES = 4;
    static final long MAX_WORK_NANOS = 3_000_000L;
    static final long ANIMATION_INTERVAL = 100_000_000L;
    private static final long HIGH_COST_NANOS = 2_000_000L;
    private static final long MEDIUM_COST_NANOS = 900_000L;
    private static final long MAX_DEBT_NANOS = MAX_WORK_NANOS * 3L;
    private static final long MAX_DEBT_SLICE_PER_FRAME = MAX_WORK_NANOS / 2L;

    private int cursor;
    private int start;
    private int slots;
    private int updates;
    private int lastFrameUpdates;
    private int maxRefreshesThisFrame = MAX_REFRESHES;
    private long workNanos;
    private long debtNanos;
    private long emaCardNanos = 500_000L;
    private int lastRefreshedSlot = -1;
    private int skippedDirtySlot = -1;

    void beginFrame(long now, int visibleSlots) {
        beginFrame(now, visibleSlots, 0L);
    }

    void beginFrame(long now, int visibleSlots, long previousRenderNanos) {
        if (lastFrameUpdates > 0 && previousRenderNanos > 0L) {
            long perCard = previousRenderNanos / lastFrameUpdates;
            emaCardNanos = (emaCardNanos * 3L + perCard) / 4L;
        }
        if (previousRenderNanos > MAX_WORK_NANOS) {
            debtNanos = Math.min(MAX_DEBT_NANOS, debtNanos + (previousRenderNanos - MAX_WORK_NANOS));
        } else if (previousRenderNanos == 0L && lastFrameUpdates == 0 && debtNanos > 0L) {
            debtNanos = Math.max(0L, debtNanos - MAX_DEBT_SLICE_PER_FRAME);
        }

        long debtSlice = Math.min(debtNanos, MAX_DEBT_SLICE_PER_FRAME);
        debtNanos -= debtSlice;

        if (emaCardNanos > HIGH_COST_NANOS) {
            maxRefreshesThisFrame = 1;
        } else if (emaCardNanos > MEDIUM_COST_NANOS) {
            maxRefreshesThisFrame = 2;
        } else {
            maxRefreshesThisFrame = MAX_REFRESHES;
        }

        if (lastFrameUpdates == 0 && skippedDirtySlot >= 0) {
            cursor = skippedDirtySlot;
        }
        slots = Math.max(0, visibleSlots);
        updates = 0;
        lastFrameUpdates = 0;
        lastRefreshedSlot = -1;
        skippedDirtySlot = -1;
        workNanos = debtSlice;
        start = slots == 0 ? 0 : Math.floorMod(cursor, slots);
    }

    /**
     * Checks whether a slot may refresh under the rotating window (legacy / full-dirty contract).
     */
    boolean mayRefresh(int slot) {
        return mayRefreshDirty(slot, false);
    }

    /**
     * Checks whether a known-dirty slot may refresh this frame.
     *
     * <p>Priority dirty slots (e.g., hovered card or when the frame has plenty of remaining cap)
     * are admitted immediately without waiting for the rotating window to sweep clean slots.</p>
     */
    boolean mayRefreshDirty(int slot, boolean priority) {
        if (slots <= 0 || slot < 0 || slot >= slots) {
            return false;
        }
        if (updates >= maxRefreshesThisFrame || workNanos >= MAX_WORK_NANOS) {
            return false;
        }
        if (priority) {
            return true;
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

    /**
     * Admits a dirty slot regardless of rotating window when the total dirty set is small,
     * falling back to the rotating cursor window only under dense contention.
     */
    boolean mayRefreshDirty(int slot, boolean priority, int totalDirtySlots) {
        if (totalDirtySlots <= maxRefreshesThisFrame) {
            return mayRefreshDirty(slot, true);
        }
        return mayRefreshDirty(slot, priority);
    }

    void recordRefresh(long elapsedNanos) {
        int slot = lastRefreshedSlot >= 0 ? (lastRefreshedSlot + 1) : (start + updates);
        recordRefresh(slots > 0 ? Math.floorMod(slot, slots) : 0, elapsedNanos);
    }

    void recordRefresh(int slot, long elapsedNanos) {
        updates++;
        lastFrameUpdates = updates;
        long clamped = Math.max(0L, elapsedNanos);
        workNanos += clamped;
        if (clamped > 0L) {
            emaCardNanos = (emaCardNanos * 3L + clamped) / 4L;
        }
        if (slots > 0 && slot >= 0 && slot < slots) {
            lastRefreshedSlot = slot;
            if (Math.floorMod(slot - start, slots) < Math.min(slots, maxRefreshesThisFrame)) {
                cursor = (slot + 1) % slots;
            }
        }
    }

    int maxRefreshesThisFrame() {
        return maxRefreshesThisFrame;
    }

    int cursor() {
        return cursor;
    }

    private boolean rotateFirst;

    int firstSlot(int focus) {
        if (focus < 0 || slots < 2) return focus;
        // A single costly focused portrait must not take the first draw every frame.
        rotateFirst = !rotateFirst;
        return rotateFirst ? focus : start;
    }

    static int slotAt(int order, int focus) {
        if (focus < 0 || order > focus) return order;
        return order == 0 ? focus : order - 1;
    }

    static long animationInterval(boolean focused) {
        return focused ? 16_666_667L : 33_333_333L;
    }

    static long animationRevision(long now, int slot) {
        return animationRevision(now, slot, ANIMATION_INTERVAL);
    }

    static long animationRevision(long now, int slot, long intervalNanos) {
        long safeInterval = Math.max(16_000_000L, intervalNanos);
        return Math.floorDiv(now + Math.floorMod(slot, 27) * 16_000_000L, safeInterval);
    }
}
