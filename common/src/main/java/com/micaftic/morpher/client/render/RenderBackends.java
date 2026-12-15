package com.micaftic.morpher.client.render;

import com.micaftic.morpher.core.gpu.Blaze3DGpuRenderBackend;
import com.micaftic.morpher.core.render.RenderBackend;
import com.micaftic.morpher.core.render.RenderBackendDecision;

/**
 * R10.1/R10.2 RenderBackend 注册表：Backend 决策 → 具体实现。
 *
 * <p>BLAZE3D_GPU 实现位于 core/gpu（依赖 Blaze3D 渲染路径），
 * NATIVE_SIMD/JAVA 实现与本类同包（依赖 ModelRendererBridge 内部入口）。
 * raw OpenGL 直绘路径已于 2026-12-14 整体移除，GPU 后端只有 Blaze3D 一条。
 */
public final class RenderBackends {

    private RenderBackends() {
    }

    public static RenderBackend get(RenderBackendDecision.Backend backend) {
        return switch (backend) {
            case BLAZE3D_GPU -> Blaze3DGpuRenderBackend.INSTANCE;
            case NATIVE_SIMD -> NativeSimdRenderBackend.INSTANCE;
            case JAVA -> JavaRenderBackend.INSTANCE;
        };
    }

    /** R10.2：GPU 后端（Blaze3D，持有 GPU mesh 资源，release 需经此 revoke 租约）。 */
    public static RenderBackend gpu() {
        return Blaze3DGpuRenderBackend.INSTANCE;
    }

    /** Blaze3D GPU 后端（持有 Blaze3D mesh 租约，release 需经此 revoke）。 */
    public static RenderBackend blaze3d() {
        return Blaze3DGpuRenderBackend.INSTANCE;
    }
}
