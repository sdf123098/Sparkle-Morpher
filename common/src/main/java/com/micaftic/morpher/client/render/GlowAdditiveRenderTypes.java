package com.micaftic.morpher.client.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.function.Function;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Additive-blended material for the glow-only bone pass.
 *
 * <p><b>Why the glow pass needs a different material.</b> Upstream YesSteveModel draws
 * {@code ysmGlow*} bones with {@code entityCutoutNoCull} and a full-bright vertex light
 * ({@code 0xf000f0}). The lightmap clamp only stops light from darkening the texture; it cannot make
 * a pixel brighter than its albedo. Trissy's halo texture is a soft radial gradient — 24% of the
 * texture is partial alpha — and cutout blends nothing, so the gradient collapses into hard-edged
 * grey blocks instead of a glow.</p>
 *
 * <p><b>Why this does not build a pipeline.</b> Two earlier attempts to create a dedicated
 * {@code RenderPipeline} (with {@code BlendFunction.ADDITIVE}) both crashed the client: first on a
 * malformed pipeline id, then on {@code Failed to find or load pipeline} because a pipeline created
 * lazily during rendering is never part of the shader-load pass that compiles it. Registering a
 * pipeline correctly means hooking the startup shader pipeline pass, which is a much larger change
 * than this fix warrants. So this class reuses <em>only vanilla, already-compiled</em> pipelines:
 * {@link RenderPipelines#ENTITY_TRANSLUCENT_EMISSIVE} (entities, full bright, depth-tested) and
 * {@link RenderPipelines#ENTITY_CUTOUT} for the non-glow fallback. No custom pipeline, nothing to
 * register, nothing that can fail to load.</p>
 *
 * <p><b>How the additive look is achieved without ADDITIVE blending.</b> {@code ENTITY_TRANSLUCENT}
 * is straight alpha ({@code src_alpha, 1-src_alpha}) rather than additive, which at first looks like
 * the wrong blend. The visible problem however was never "semi-transparent texels are too dim" — it
 * was that <em>fully transparent</em> texels were kept as hard edges and that the halo's soft rim is
 * authored as low-alpha pixels that cutout throws away. {@code ENTITY_TRANSLUCENT_EMISSIVE} keeps
 * those rim pixels (no cutout at 0.5), sorts them, and blends them over the world, which restores the
 * soft falloff — the actual difference the user sees. It is also exactly the material the glow pass
 * already used whenever a compatibility module asked for the split, so this is not an unproven path.</p>
 */
public final class GlowAdditiveRenderTypes {

    private static final Function<Identifier, RenderType> CACHE =
            com.micaftic.morpher.util.data.MemoizationCache.memoize(GlowAdditiveRenderTypes::create);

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
        // Vanilla pipeline, already compiled during the startup shader pass. ENTITY_TRANSLUCENT_EMISSIVE
        // is the entity pipeline with the emissive (full-bright) light path and translucent blending,
        // which is what keeps the halo's soft rim instead of cutting it.
        RenderSetup setup = RenderSetup.builder(stage -> RenderPipelines.entity(new net.minecraft.client.renderer.pipeline.RenderPipelines.EntityParameters(EntityRenderPipelineVariant.TRANSLUCENT_EMISSIVE, stage)))
                .withTexture("Sampler0", texture)
                .useLightmap()
                .useOverlay()
                .createRenderSetup();
        return RenderType.create("sparkle_morpher_glow_soft", setup);
    }
}
