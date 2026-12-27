package com.micaftic.morpher.client.render;

import com.micaftic.morpher.util.data.MemoizationCache;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.function.Function;

/**
 * Glow-pass material for the 1.21.1 line.
 *
 * <p><b>Why this is not a custom pipeline.</b> 1.21.1 predates the render-pipeline rework that 26.3
 * uses; there is no {@code RenderPipelines} registration surface here, and building one locally is a
 * path that already crashed the 26.3 client twice. This line therefore reuses the vanilla,
 * already-compiled {@code entityTranslucentEmissive} material, which needs no registration and
 * cannot fail to load.</p>
 *
 * <p><b>What it fixes.</b> The glow bones used to be drawn with the plain cutout material, which
 * discards every texel below the cutout threshold — and glow textures are authored as soft radial
 * gradients (Trissy's halo is 24% partial alpha). Translucent + emissive keeps those soft edge
 * pixels and blends them, so the halo reads as a glow instead of a hard-edged grey shape.</p>
 */
public final class GlowAdditiveRenderTypes {

    private static final Function<ResourceLocation, RenderType> CACHE =
            MemoizationCache.memoize(GlowAdditiveRenderTypes::create);

    private GlowAdditiveRenderTypes() {
    }

    /**
     * Glow material for one model texture.
     *
     * @param texture the model texture already registered by the host
     * @return a cached render type, or {@code null} when the texture is null
     */
    public static @Nullable RenderType of(@Nullable ResourceLocation texture) {
        if (texture == null) {
            return null;
        }
        return CACHE.apply(texture);
    }

    private static RenderType create(ResourceLocation texture) {
        return RenderType.entityTranslucentEmissive(texture);
    }
}
