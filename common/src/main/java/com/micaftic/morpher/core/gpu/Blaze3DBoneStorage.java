package com.micaftic.morpher.core.gpu;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.UniformType;

/** Shared public-API description of the single RGBA32F bone texel-buffer channel. */
public final class Blaze3DBoneStorage {
    public static final UniformType DESCRIPTOR_TYPE = UniformType.TEXEL_BUFFER;
    public static final GpuFormat FORMAT = GpuFormat.RGBA32_FLOAT;
    public static final int TEXEL_BYTES = 16;
    public static final String NAME = "SpmBoneStorage";
    /**
     * Both RenderPearl backends map this official usage bit: Vulkan gets
     * {@code VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT}, OpenGL gets a texel-buffer-storable buffer.
     */
    public static final int USAGE = GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_COPY_DST;

    private Blaze3DBoneStorage() {
    }

    /** Check a descriptor against the public enum/bits actually exposed by this runtime. */
    /** Validate the pipeline descriptor and usage against the public 26.3 graphics API. */
    public static boolean supports(UniformType descriptorType, GpuFormat format, int usage) {
        return descriptorType == DESCRIPTOR_TYPE && format == FORMAT
                && (usage & GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER) != 0
                && (usage & ~(GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_COPY_DST)) == 0;
    }

    public static int bufferUsage() {
        return USAGE;
    }
}
