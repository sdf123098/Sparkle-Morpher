package com.micaftic.morpher.core.gpu;

import com.mojang.blaze3d.systems.RenderPass;

/** Shared contract for Blaze3D GPU draws flushed at the end of a feature phase on 26.1.2. */
public interface Blaze3DGpuDraw {
    boolean drawInto(RenderPass pass);
}
