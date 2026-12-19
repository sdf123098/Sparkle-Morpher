package com.micaftic.morpher.core.gpu;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderPass;

/** Shared contract for Blaze3D GPU feature draws submitted through {@link VulkanModelFeatureRenderer} on 26.2. */
public interface Blaze3DGpuDraw extends AutoCloseable {
    void prepareView();

    void draw(RenderTarget target);

    void drawInto(RenderPass pass);

    @Override
    void close();
}
