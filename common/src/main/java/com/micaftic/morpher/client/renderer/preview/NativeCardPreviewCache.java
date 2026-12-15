package com.micaftic.morpher.client.renderer.preview;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.pip.GuiEntityRenderer;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState;

/** Keeps one vanilla PIP texture per card, rather than sharing the single vanilla entity texture. */
public final class NativeCardPreviewCache {
    // Cap per-card physical render texture to 256px on each axis (matching 1.21.1) so 4K / high GUI scales
    // cannot exhaust the 8M-pixel cache pool and trigger LRU thrashing.
    static final int MAX_PHYSICAL_SIZE = 256;
    // Per-frame hard wall-clock budget for card PIP redraws; ready cards beyond this deadline blit cached pixels.
    static final long MAX_PREPARE_NANOS_PER_FRAME = 3_000_000L;
    // PIP owns an RGBA8 and a depth32 texture: 8M pixels bounds their storage to 64 MiB.
    private static final CardPreviewTexturePool<CachedRenderer> CACHE = new CardPreviewTexturePool<>(96, 8_388_608L);
    private static long pendingPrepareNanos;
    private static long framePrepareNanos;

    private NativeCardPreviewCache() { }

    public static void beginFrame() {
        CACHE.beginFrame();
        framePrepareNanos = 0L;
    }

    public static void clear() {
        CACHE.clear();
        pendingPrepareNanos = 0L;
        framePrepareNanos = 0L;
    }

    public static long consumePrepareNanos() {
        long elapsed = pendingPrepareNanos;
        pendingPrepareNanos = 0L;
        return elapsed;
    }

    static int effectiveScale(int width, int height, int guiScale) {
        int clampedGuiScale = Math.max(1, guiScale);
        int maxScaleW = Math.max(1, MAX_PHYSICAL_SIZE / Math.max(1, width));
        int maxScaleH = Math.max(1, MAX_PHYSICAL_SIZE / Math.max(1, height));
        return Math.max(1, Math.min(clampedGuiScale, Math.min(maxScaleW, maxScaleH)));
    }

    /**
     * Read-only dirtiness check so callers can avoid spending refresh budget or constructing preview
     * entities for cards that already have an up-to-date cached texture.
     */
    public static boolean needsRefresh(Object stableKey, int width, int height, long revision) {
        if (stableKey == null || width <= 0 || height <= 0) {
            return false;
        }
        int guiScale = effectiveScale(width, height, Minecraft.getInstance().getWindow().getGuiScale());
        var key = new TextureKey(stableKey, width, height, guiScale);
        CachedRenderer renderer = CACHE.get(key);
        return renderer == null || !renderer.ready || renderer.revision != revision;
    }

    public static Object reserve(Object stableKey, int width, int height, boolean refreshAllowed) {
        int guiScale = effectiveScale(width, height, Minecraft.getInstance().getWindow().getGuiScale());
        var key = new TextureKey(stableKey, width, height, guiScale);
        CachedRenderer renderer = CACHE.get(key);
        if (renderer == null && refreshAllowed) {
            renderer = CACHE.acquire(key, (long) width * height * guiScale * guiScale,
                    () -> new CachedRenderer());
        }
        return renderer != null && (renderer.ready || refreshAllowed) ? key : null;
    }

    /** Called only for the ordinary shared renderer; dedicated instances must continue into vanilla prepare. */
    public static boolean isDedicatedRenderer(Object renderer) { return renderer instanceof CachedRenderer; }

    public static boolean prepare(GuiEntityRenderState state, GuiRenderState gui,
                                  FeatureRenderDispatcher dispatcher, int scale) {
        PreviewRenderBridge.CardPreviewRequest request = PreviewRenderBridge.cardPreview(state.renderState());
        if (request == null) return false;
        try {
            CachedRenderer renderer = CACHE.get(request.key());
            if (renderer != null) {
                int clampedScale = request.key() instanceof TextureKey tk
                        ? tk.guiScale()
                        : effectiveScale(state.x1() - state.x0(), state.y1() - state.y0(), scale);
                renderer.prepareCard(state, gui, dispatcher, clampedScale, request);
            }
        } finally {
            // Cached-only states and failed refreshes must not retain model/animation closures in the bridge.
            PreviewRenderBridge.finishGuiState(state.renderState());
        }
        return true;
    }

    private record TextureKey(Object stableKey, int width, int height, int guiScale) { }

    private static final class CachedRenderer extends GuiEntityRenderer {
        private boolean ready;
        private long revision;

        CachedRenderer() { super(Minecraft.getInstance().getEntityRenderDispatcher()); }

        void prepareCard(GuiEntityRenderState state, GuiRenderState gui, FeatureRenderDispatcher dispatcher,
                         int scale, PreviewRenderBridge.CardPreviewRequest request) {
            if (ready && (!request.refreshAllowed() || revision == request.revision())) {
                // Blitting retains the current bounds, layer and scissor without touching the entity/model.
                blitTexture(state, gui);
                return;
            }
            if (ready && framePrepareNanos >= MAX_PREPARE_NANOS_PER_FRAME) {
                // Per-frame hard deadline exceeded: composite cached pixels and defer refresh to next frame.
                blitTexture(state, gui);
                return;
            }
            if (!request.refreshAllowed()) return;
            long started = System.nanoTime();
            super.prepare(state, gui, dispatcher, scale);
            long elapsed = Math.max(0L, System.nanoTime() - started);
            framePrepareNanos += elapsed;
            pendingPrepareNanos += elapsed;
            revision = request.revision();
            ready = true;
        }
    }
}
