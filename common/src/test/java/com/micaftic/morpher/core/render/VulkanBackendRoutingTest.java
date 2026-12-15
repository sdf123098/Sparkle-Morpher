package com.micaftic.morpher.core.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RULE-GFX-5：Blaze3D portable 路径按「能力」选择，而不是按后端名字
 * （旧的 {@code backend == VULKAN} 判断已移除）。
 */
class VulkanBackendRoutingTest {

    private static SmGraphicsCapabilities caps(boolean portable, boolean rawOpenGl) {
        return new SmGraphicsCapabilities(
                portable, /*gpuMesh*/ portable, /*gpuSkinning*/ portable, /*customShader*/ portable,
                rawOpenGl, /*timestamp*/ false, /*asyncUpload*/ false, /*storageBuffer*/ portable);
    }

    @Test
    void usesPortablePathWhenRawOpenGlUnavailable() {
        // Vulkan 类设备：支持 portable、无法用 raw GL → 走 Blaze3D。
        assertTrue(RenderBackendDecision.supportsBlaze3DPortablePath(caps(true, false), true));
    }

    @Test
    void usesBlaze3DOnOpenGlToo() {
        // 2026-12-14：OpenGL 设备也走 Blaze3D。raw GpuRenderPath 在 26.x 上是死路径
        // （hasSubmitContext 恒真），而 Blaze3D 的骨骼通道换成 uniform texel buffer 后两端通用，
        // 于是 OpenGL 与 Vulkan 共用同一份 blaze3d_bone_skin 着色器（发光语义不再分叉）。
        assertTrue(RenderBackendDecision.supportsBlaze3DPortablePath(caps(true, true), true));
    }

    @Test
    void requiresPortablePipelineCapability() {
        // 无 portable 能力（旧版本 MC / 探测失败）时不得启用。
        assertFalse(RenderBackendDecision.supportsBlaze3DPortablePath(caps(false, false), true));
    }

    @Test
    void requiresBlaze3DVersionSupport() {
        // 该 MC 版本不提供 Blaze3D GPU 管线时不得启用。
        assertFalse(RenderBackendDecision.supportsBlaze3DPortablePath(caps(true, false), false));
    }
}
