package com.micaftic.morpher.client.gui;

import com.micaftic.morpher.util.MathClamp;
/** Screen-local admission control. A slow parse gets a proportional quiet period
 * before the next speculative load. Deliberate hover bypasses that delay. */
final class LocalPreviewSchedule {
    private String active;
    private long started;
    private long nextWarm;
    private boolean delayed;

    String active() { return active; }

    void pageChanged(long now) {
        defer(now, 600_000_000L);
    }

    private void defer(long now, long delay) {
        if (!delayed || nextWarm - now < delay) nextWarm = now + delay;
        delayed = true;
    }

    boolean ready(long now, boolean busy, boolean hover) {
        if (active != null) {
            if (busy) return false;
            active = null;
            defer(now, MathClamp.clamp(now - started, 300_000_000L, 1_500_000_000L));
        }
        return hover || !delayed || now - nextWarm >= 0;
    }

    void started(String id, long now) {
        active = id;
        started = now;
    }
}
