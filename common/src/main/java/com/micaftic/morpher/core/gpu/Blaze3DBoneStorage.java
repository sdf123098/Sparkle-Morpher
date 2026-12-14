package com.micaftic.morpher.core.gpu;

import com.mojang.blaze3d.buffers.GpuBuffer;

/**
 * 26.1.2 的骨骼数据通道：uniform texel buffer。
 *
 * <p>26.1.2 的 GL 后端（{@code GlCommandEncoder}）只支持 {@code GL_TEXTURE_BUFFER} +
 * {@code glTexBuffer(GL_TEXTURE_BUFFER, internalFormat, buffer)} 这一条纹理缓冲路径，
 * 且 {@code TextureFormat} 只提供 RGBA8 / RED8 / RED8I / DEPTH32 —— 没有 RGBA32F。
 * 因此骨骼记录按字节装进 RGBA8（一个 texel = 一个 float 的 4 个字节），
 * 记录布局与 26.2/26.3 的 SSBO 版逐字节相同，devices 侧无需任何转换。</p>
 */
public final class Blaze3DBoneStorage {
    public static final String NAME = "SpmBoneStorage";

    private Blaze3DBoneStorage() {
    }

    public static int bufferUsage() {
        return GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER;
    }
}
