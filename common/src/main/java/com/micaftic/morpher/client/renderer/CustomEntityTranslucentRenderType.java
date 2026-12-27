package com.micaftic.morpher.client.renderer;

import com.micaftic.morpher.client.renderer.preview.LegacyCardPreviewCache;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.Util;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.function.Function;

public class CustomEntityTranslucentRenderType extends RenderType {

    private static final Function<ResourceLocation, CustomEntityTranslucentRenderType> CACHE = Util.memoize(texture -> new CustomEntityTranslucentRenderType(texture));

    private static final Function<ResourceLocation, RenderType> UNLIT_CUTOUT = Util.memoize(texture -> {
        RenderType base = RenderType.entityCutoutNoCull(texture);
        // Keep cutout depth writes. Only replace the shader that applies directional lighting.
        return new CustomEntityTranslucentRenderType(base, false);
    });

    static RenderType unlitCutout(ResourceLocation texture) {
        return UNLIT_CUTOUT.apply(texture);
    }

    private final boolean useBlend;

    private final Optional<RenderType> renderType;

    private CustomEntityTranslucentRenderType(ResourceLocation resourceLocation) {
        this(RenderType.entityTranslucent(resourceLocation), true);
    }

    private CustomEntityTranslucentRenderType(RenderType renderType, boolean translucent) {
        super("entity_translucent_ysm", renderType.format(), renderType.mode(), renderType.bufferSize(), renderType.affectsCrumbling(), false, () -> {
            renderType.setupRenderState();
            if (LegacyCardPreviewCache.isDrawing()) {
                if (translucent) LegacyCardPreviewCache.setupTranslucency();
                if (LegacyCardPreviewCache.isUnlit()) {
                    RenderSystem.setShader(GameRenderer::getRendertypeEntityTranslucentEmissiveShader);
                }
            }
        }, renderType::clearRenderState);
        this.useBlend = renderType.isOutline();
        this.renderType = renderType.outline();
    }

    public boolean isOutline() {
        return this.useBlend;
    }

    @NotNull
    public Optional<RenderType> outline() {
        return this.renderType;
    }

    public static CustomEntityTranslucentRenderType get(ResourceLocation resourceLocation) {
        return CACHE.apply(resourceLocation);
    }
}