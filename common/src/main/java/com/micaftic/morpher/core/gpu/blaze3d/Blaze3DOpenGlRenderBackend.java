package com.micaftic.morpher.core.gpu.blaze3d;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelRendererBridge;
import com.micaftic.morpher.client.renderer.preview.LegacyCardPreviewCache;
import com.micaftic.morpher.core.render.RenderBackend;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;

import java.util.function.Supplier;

/**
 * Opt-in 1.20.1 Blaze3D OpenGL render path (disabled by default; Raw GL remains primary).
 */
public final class Blaze3DOpenGlRenderBackend implements RenderBackend {

    public static final Blaze3DOpenGlRenderBackend INSTANCE = new Blaze3DOpenGlRenderBackend();

    private static final int INITIAL_BUFFER_BYTES = 64 * 1024;
    private static BufferBuilder sharedBuilder;

    private Blaze3DOpenGlRenderBackend() {
    }

    @Override
    public boolean tryRender(RenderRequest request) {
        if (request == null || request.model() == null || request.textureLocation() == null) {
            return false;
        }
        if (!RenderSystem.isOnRenderThread()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gameRenderer == null || mc.getTextureManager() == null) {
            return false;
        }
        Supplier<ShaderInstance> shaderSupplier = LegacyCardPreviewCache.isUnlit()
                ? GameRenderer::getRendertypeEntityTranslucentEmissiveShader
                : request.translucentTexture()
                ? GameRenderer::getRendertypeEntityTranslucentShader
                : GameRenderer::getRendertypeEntityCutoutNoCullShader;
        ShaderInstance shader = shaderSupplier.get();
        if (shader == null) {
            return false;
        }

        BufferBuilder builder = ensureBuilder();
        try (LegacyBlaze3DStateScope ignored = LegacyBlaze3DStateScope.capture()) {
            builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            ModelRendererBridge.renderModel(
                    builder,
                    request.pose(),
                    request.projectionModelViewMatrix(),
                    request.isCompatMode(),
                    request.model(),
                    request.boneParams(),
                    request.stateBuffer(),
                    request.textureIndex(),
                    request.renderPartMask(),
                    request.packedLight(),
                    request.packedOverlay(),
                    request.red(),
                    request.green(),
                    request.blue(),
                    request.alpha(),
                    request.isPreview(),
                    request.pass());
            BufferBuilder.RenderedBuffer rendered = builder.endOrDiscardIfEmpty();
            if (rendered == null) {
                return true;
            }
            RenderSystem.setShader(shaderSupplier);
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.setShaderTexture(0, request.textureLocation());
            mc.gameRenderer.overlayTexture().setupOverlayColor();
            mc.gameRenderer.lightTexture().turnOnLightLayer();
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            if (request.translucentTexture()) {
                RenderSystem.enableBlend();
                LegacyCardPreviewCache.setupTranslucency();
            } else {
                RenderSystem.disableBlend();
            }
            BufferUploader.drawWithShader(rendered);
            return true;
        } finally {
            builder.clear();
        }
    }

    @Override
    public void release(BuiltModel model) {
        if (model == null && sharedBuilder != null && RenderSystem.isOnRenderThread()) {
            sharedBuilder.clear();
            sharedBuilder = null;
        }
    }

    private static BufferBuilder ensureBuilder() {
        if (sharedBuilder == null) {
            sharedBuilder = new BufferBuilder(INITIAL_BUFFER_BYTES);
        }
        return sharedBuilder;
    }
}
