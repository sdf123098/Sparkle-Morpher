package com.micaftic.morpher.client.render;

import com.micaftic.morpher.util.data.MemoizationCache;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.function.Function;

/**
 * Glow-pass material for this Minecraft line.
 *
 * <p><b>Why this is not a custom pipeline here.</b> The 26.3 line renders through
 * {@code com.mojang.renderpearl.api.pipeline}, but 26.2 / 26.1.2 / 1.21.1 still use
 * {@code com.mojang.blaze3d.pipeline}; a pipeline built for one line does not exist on the other, so
 * a shared additive implementation cannot compile everywhere. Creating a locally-built pipeline is
 * also not free: on 26.3 that path crashed the client twice (a malformed pipeline id, then
 * {@code Failed to find or load pipeline} because a lazily built pipeline never joins the startup
 * shader pass). This line therefore reuses the vanilla, already-compiled
 * {@code entityTranslucentEmissive} material, which needs no registration and cannot fail to load.</p>
 *
 * <p><b>What it still fixes.</b> The glow bones used to be drawn with the plain cutout material,
 * which discards every texel below the cutout threshold — and glow textures are authored as soft
 * radial gradients (Trissy's halo is 24% partial alpha). Translucent + emissive keeps those soft
 * edge pixels and blends them, so the halo reads as a glow instead of a hard-edged grey shape.</p>
 */
public final class GlowAdditiveRenderTypes {

    private static final Function<Identifier, RenderType> CACHE =
            MemoizationCache.memoize(GlowAdditiveRenderTypes::create);

    private GlowAdditiveRenderTypes() {
    }

    /**
     * Glow material for one model texture.
     *
     * @param texture the model texture already registered by the host
     * @return a cached render type, or {@code null} when the texture is null
     */
    public static @Nullable RenderType of(@Nullable Identifier texture) {
        if (texture == null) {
            return null;
        }
        return CACHE.apply(texture);
    }

    private static RenderType create(Identifier texture) {
        return RenderTypes.entityTranslucentEmissive(texture);
    }
}
