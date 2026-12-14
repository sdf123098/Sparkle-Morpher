package com.micaftic.morpher.core.render;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.renderer.ModelPreviewRenderer;
import com.micaftic.morpher.client.renderer.SubmitRenderContext;
import com.micaftic.morpher.core.api.version.VersionAdapters;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.core.compat.oculus.OculusCompat;
import com.micaftic.morpher.core.acceleration.AccelerationCapability;

public final class RenderBackendDecision {
    public enum Backend {
        GPU,
        NATIVE_SIMD,
        JAVA
    }

    public final Backend backend;
    public final String reason;

    private RenderBackendDecision(Backend backend, String reason) {
        this.backend = backend;
        this.reason = reason;
    }

    public static RenderBackendDecision choose(
            BuiltModel model,
            boolean allowDirectGpuRenderer,
            boolean translucentTexture,
            boolean disableGlow,
            Object textureLocation,
            NativeSimdPolicy nativePolicy
    ) {
        boolean isPreview = com.micaftic.morpher.client.render.RenderContext.isAnyPreview();
        boolean firstPerson = ModelPreviewRenderer.isFirstPerson();
        boolean worldRender = ModelPreviewRenderer.isWorldRender();
        boolean compatibilityRenderer = ConfigPolicies.render().useCompatibilityRenderer();
        boolean gpuConfigured = ConfigPolicies.render().useGpuRenderer();
        SmRenderBackendMode backendMode = ConfigPolicies.graphics().backendMode();
        SmGraphicsBackend graphicsBackend = SmGraphicsBackendDetector.currentBackend();
        boolean conservativeRenderOnly = model != null && model.ensureConservativeRenderOnly();

        if (backendMode == SmRenderBackendMode.VANILLA_PIPELINE_ONLY) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: graphics backend mode VANILLA_PIPELINE_ONLY");
        }
        if (backendMode == SmRenderBackendMode.DISABLED_GPU_ACCELERATION) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "raw OpenGL GPU acceleration disabled by backend mode");
        }
        // 2026-12-14：Blaze3D 是 26.1.2 唯一的 GPU 路径，默认启用。
        // raw OpenGL 直绘（GpuRenderPath + bone_skin.*）已整体移除：它在 submit 上下文里永远不可达，
        // 而 Blaze3D 正好是那个上下文里能走 GPU 的通道；两端共用同一份 blaze3d_bone_skin 语义。
        if (com.micaftic.morpher.core.gpu.Blaze3DRenderPath.isEnabled()) {
            boolean blazePreviewReady = isPreview
                    && com.micaftic.morpher.client.renderer.WorldRenderState.isPreviewProjectionActive()
                    && com.micaftic.morpher.core.gpu.Blaze3DRenderPath.hasActivePreviewTarget();
            if (isPreview && !blazePreviewReady) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture,
                        compatibilityRenderer, disableGlow, "Blaze3D GPU disabled for preview");
            }
            if (!allowDirectGpuRenderer) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture,
                        compatibilityRenderer, disableGlow, "Blaze3D GPU disabled by caller");
            }
            if (textureLocation == null) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture,
                        compatibilityRenderer, disableGlow, "Blaze3D GPU missing texture");
            }
            if (model.bakedBones == null || model.bakedBones.isEmpty()) {
                return new RenderBackendDecision(Backend.JAVA, "java fallback: no baked bones");
            }
            if (disableGlow) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture,
                        compatibilityRenderer, disableGlow, "Blaze3D GPU disabled by shaderpack glow compatibility");
            }
            if (compatibilityRenderer) {
                return new RenderBackendDecision(Backend.JAVA, "java fallback: compatibility renderer enabled");
            }
            if (!gpuConfigured) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture,
                        false, disableGlow, "Blaze3D GPU config disabled");
            }
            return new RenderBackendDecision(Backend.GPU, "Blaze3D GPU path (mcBackend=" + graphicsBackend + ")");
        }
        // 26.1.2 起 GPU 路径只有 Blaze3D 一条：raw OpenGL 直绘已随 GpuRenderPath / bone_skin.* 整体移除。
        // 走到这里说明 Blaze3D 不可用（后端不是 OpenGL、图形 API 探测失败、或配置关闭）。
        return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture,
                compatibilityRenderer, disableGlow,
                "Blaze3D GPU unavailable for mcBackend=" + graphicsBackend);
    }

    private static RenderBackendDecision nativeOrJava(
            NativeSimdPolicy nativePolicy,
            boolean conservativeRenderOnly,
            boolean isPreview,
            boolean firstPerson,
            boolean translucentTexture,
            boolean compatibilityRenderer,
            boolean disableGlow,
            String gpuReason
    ) {
        // OFF: kill switch - always Java when the GPU path is not used.
        if (nativePolicy == NativeSimdPolicy.OFF) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD policy OFF");
        }

        // AGGRESSIVE: prefer Native SIMD whenever the native runtime is loaded and
        // the compatibility renderer is disabled, except documented unsafe cases
        // kept on Java until validated (NATIVE_SIMD_26X_AGGRESSIVE_ROLLOUT_PLAN Phase 4).
        if (nativePolicy == NativeSimdPolicy.AGGRESSIVE) {
            if (compatibilityRenderer) {
                return new RenderBackendDecision(Backend.JAVA, "java fallback: compatibility renderer enabled");
            }
            if (!AccelerationCapability.canRenderSimd()) {
                return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD unavailable: " + AccelerationCapability.getReason());
            }
            if (translucentTexture) {
                return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD disabled for translucent texture (unvalidated)");
            }
            if (disableGlow) {
                return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD disabled by shaderpack glow compatibility (unvalidated)");
            }
            // STRICT_FALLBACK validation can force Java at runtime; see NativeSimdValidator.
            if (NativeSimdValidator.shouldForceJavaForSession()) {
                return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD disabled by STRICT_FALLBACK validation");
            }
            return new RenderBackendDecision(Backend.NATIVE_SIMD, "native SIMD aggressive path: " + gpuReason);
        }

        // SAFE: keep the current 26.x conservative gates.
        if (isPreview) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD disabled for preview");
        }
        if (translucentTexture) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD disabled for translucent texture");
        }
        if (compatibilityRenderer) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: compatibility renderer enabled");
        }
        if (disableGlow) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD disabled by shaderpack glow compatibility");
        }
        if (!AccelerationCapability.canRenderSimd()) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD unavailable: " + AccelerationCapability.getReason());
        }
        if (NativeSimdValidator.shouldForceJavaForSession()) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD disabled by STRICT_FALLBACK validation");
        }
        return new RenderBackendDecision(Backend.NATIVE_SIMD, "native SIMD safe path: " + gpuReason);
    }
}