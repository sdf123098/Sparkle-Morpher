package com.micaftic.morpher.core.gpu;

import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.renderer.oit.OitStage;

/** Shared contract for Blaze3D GPU feature draws submitted through {@link VulkanModelFeatureRenderer}. */
public interface Blaze3DGpuDraw extends AutoCloseable {
    void prepareView();

    void drawInto(RenderPass pass, OitStage stage);

    @Override
    void close();
}
