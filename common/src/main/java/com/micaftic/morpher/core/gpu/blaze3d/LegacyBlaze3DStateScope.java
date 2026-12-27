package com.micaftic.morpher.core.gpu.blaze3d;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL11;

/**
 * Captures and restores Blaze3D {@link RenderSystem} / GL state touched during an opt-in
 * 1.21.1 Blaze3D draw call so surrounding world or HUD passes see zero state bleed.
 */
final class LegacyBlaze3DStateScope implements AutoCloseable {

    private final ShaderInstance previousShader;
    private final float[] previousColor;
    private final int previousTexture0;
    private final int previousTexture1;
    private final int previousTexture2;
    private final boolean previousDepthTest;
    private final boolean previousDepthMask;
    private final boolean previousBlend;
    private final boolean previousCull;

    private LegacyBlaze3DStateScope() {
        this.previousShader = RenderSystem.getShader();
        this.previousColor = RenderSystem.getShaderColor().clone();
        this.previousTexture0 = RenderSystem.getShaderTexture(0);
        this.previousTexture1 = RenderSystem.getShaderTexture(1);
        this.previousTexture2 = RenderSystem.getShaderTexture(2);
        this.previousDepthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        this.previousDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        this.previousBlend = GL11.glIsEnabled(GL11.GL_BLEND);
        this.previousCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
    }

    static LegacyBlaze3DStateScope capture() {
        return new LegacyBlaze3DStateScope();
    }

    @Override
    public void close() {
        RenderSystem.setShaderTexture(0, this.previousTexture0);
        RenderSystem.setShaderTexture(1, this.previousTexture1);
        RenderSystem.setShaderTexture(2, this.previousTexture2);
        RenderSystem.setShaderColor(
                this.previousColor[0],
                this.previousColor[1],
                this.previousColor[2],
                this.previousColor[3]);
        RenderSystem.setShader(() -> this.previousShader);
        RenderSystem.depthMask(this.previousDepthMask);
        if (this.previousDepthTest) {
            RenderSystem.enableDepthTest();
        } else {
            RenderSystem.disableDepthTest();
        }
        if (this.previousCull) {
            RenderSystem.enableCull();
        } else {
            RenderSystem.disableCull();
        }
        RenderSystem.defaultBlendFunc();
        if (this.previousBlend) {
            RenderSystem.enableBlend();
        } else {
            RenderSystem.disableBlend();
        }
    }
}
