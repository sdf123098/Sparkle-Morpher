package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.core.render.SmGraphicsBackend;
import com.micaftic.morpher.core.render.SmGraphicsBackendDetector;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlobalSettingsUniform;
import net.minecraft.world.phys.Vec3;

/**
 * Makes sure the engine-owned {@code Globals} uniform exists before a render pass asks for it.
 *
 * <p>The atlas upload and sprite-animation passes run during resource loading, which can
 * happen before the first frame has published {@code GameRenderer.globalSettingsUniform}.
 * 26.3's frontend pass drops a null uniform instead of forwarding it, so nothing crashes,
 * but those passes then render without the globals they expect.</p>
 *
 * <p>This lives behind {@link RenderSystem#bindDefaultUniforms}, the single engine choke
 * point every one of those passes goes through, instead of a mixin per call site. The first
 * real frame overwrites the contents; only the existence matters here.</p>
 */
public final class GlobalsUniformBinder {
    private static GlobalSettingsUniform own;
    private static boolean failing;

    private GlobalsUniformBinder() {}

    /** Called at the head of {@code RenderSystem.bindDefaultUniforms}. */
    public static void ensureBound() {
        if (failing || RenderSystem.getGlobalSettingsUniform() != null) return;
        if (SmGraphicsBackendDetector.currentBackend() != SmGraphicsBackend.VULKAN) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) return;
        try {
            if (own == null) own = new GlobalSettingsUniform();
            // 26.3 replaced the DeltaTracker argument with the partial tick itself.
            // update() publishes the buffer through RenderSystem.setGlobalSettingsUniform.
            own.update(mc.getWindow().getWidth(), mc.getWindow().getHeight(), mc.options.glintStrength().get(),
                    0L, mc.getDeltaTracker().getGameTimeDeltaPartialTick(false), 0, Vec3.ZERO, false);
        } catch (RuntimeException | LinkageError failure) {
            // A device that cannot allocate here is not worth crashing a resource load over;
            // the pass simply runs without globals, exactly as it did before this hook.
            failing = true;
        }
    }
}
