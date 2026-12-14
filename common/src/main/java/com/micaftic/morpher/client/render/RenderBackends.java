package com.micaftic.morpher.client.render;

import com.micaftic.morpher.core.gpu.Blaze3DGpuRenderBackend;
import com.micaftic.morpher.core.render.RenderBackend;
import com.micaftic.morpher.core.render.RenderBackendDecision;

/**
 * R10.1 RenderBackend 注册表：Backend 决策 → 具体实现。
 *
 * <p>GPU 后端只有 Blaze3D 一条（raw OpenGL 直绘已于 2026-12-14 整体移除），
 * NATIVE_SIMD/JAVA 实现与本类同包（依赖 ModelRendererBridge 内部入口）。
 */
public final class RenderBackends {

    private RenderBackends() {
    }

    public static RenderBackend get(RenderBackendDecision.Backend backend) {
        return switch (backend) {
            case GPU -> Blaze3DGpuRenderBackend.INSTANCE;
            case NATIVE_SIMD -> NativeSimdRenderBackend.INSTANCE;
            case JAVA -> JavaRenderBackend.INSTANCE;
        };
    }

    /** R10.2：GPU 后端（Blaze3D，持有 GPU mesh 资源，release 需经此 revoke 租约）。 */
    public static RenderBackend gpu() {
        return Blaze3DGpuRenderBackend.INSTANCE;
    }
}
