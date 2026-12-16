package com.micaftic.morpher.core.render;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.renderer.ModelPreviewRenderer;
import com.micaftic.morpher.client.renderer.SubmitRenderContext;
import com.micaftic.morpher.core.api.version.VersionAdapters;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.core.compat.oculus.OculusCompat;
import com.micaftic.morpher.core.gpu.Blaze3DRenderPath;
import com.micaftic.morpher.core.acceleration.AccelerationCapability;

public final class RenderBackendDecision {
    public enum Backend {
        BLAZE3D_GPU,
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
        boolean hasSubmitContext = VersionAdapters.current().supportsSubmitNodeCollector() && SubmitRenderContext.get() != null;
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
        if (supportsBlaze3DPortablePath(SmGraphicsCapabilities.current(),
                        VersionAdapters.current().supportsBlaze3dGpuPipeline())
                && Blaze3DRenderPath.isEnabled()) {
            if (!allowDirectGpuRenderer) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "Blaze3D GPU disabled by caller");
            }
            if (textureLocation == null) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "Blaze3D GPU missing texture");
            }
            if (model.bakedBones == null || model.bakedBones.isEmpty()) {
                return new RenderBackendDecision(Backend.JAVA, "java fallback: no baked bones");
            }
            // Blaze3D handles translucent models via TRANSLUCENT_PIPELINE (entity-translucent
            // blend state), so translucent textures are no longer rejected here.
            if (disableGlow) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "Blaze3D GPU disabled by shaderpack glow compatibility");
            }
            if (hasSubmitContext) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "Blaze3D GPU disabled inside submit render context");
            }
            if (!worldRender) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "Blaze3D GPU disabled outside world render");
            }
            if (isPreview) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "Blaze3D GPU disabled for preview");
            }
            if (firstPerson) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, true, translucentTexture, compatibilityRenderer, disableGlow, "Blaze3D GPU disabled for first person");
            }
            if (compatibilityRenderer) {
                return new RenderBackendDecision(Backend.JAVA, "java fallback: compatibility renderer enabled");
            }
            if (!gpuConfigured) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, false, disableGlow, "Blaze3D GPU config disabled");
            }
            if (!Blaze3DRenderPath.hasStableGraphicsApi()) {
                return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, false, disableGlow, "Blaze3D GPU API unavailable");
            }
            return new RenderBackendDecision(Backend.BLAZE3D_GPU, "Blaze3D Vulkan GPU path for mcBackend=" + graphicsBackend);
        }
        // 2026-12-14：raw OpenGL 直绘（GpuRenderPath + bone_skin.*）已整体移除。
        // 26.3 起 GPU 加速只有 Blaze3D 一条路；Blaze3D 不可用时回落到 native SIMD / Java。
        return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture,
                compatibilityRenderer, disableGlow,
                "Blaze3D GPU unavailable for mcBackend=" + graphicsBackend);
    }

    /**
     * Whether the native SIMD writer may be used on this OS.
     *
     * <p>macOS is excluded from the native SIMD path, and the macOS native dylib is outside the
     * validated matrix — a 6965-bone pack intermittently reached the vertex stage with garbage bone
     * matrices on macOS + OpenGL. The Java writer is the reference
     * implementation and produces identical results, so this is a correctness guard, not a feature cut.</p>
     */
    static boolean nativeSimdAllowedOnThisPlatform() {
        String osName = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        return !osName.contains("mac") && !osName.contains("darwin");
    }

    /**
     * RULE-GFX-5：按能力而非后端名字决定是否走 Blaze3D portable 路径。
     *
     * <p>条件是「本版本提供 Blaze3D 管线」+「设备支持 portable pipeline」。两个后端共用
     * 同一份 texel 骨骼着色器与管线布局；不需要 raw OpenGL，也不按后端名字选择。</p>
     */
    static boolean supportsBlaze3DPortablePath(SmGraphicsCapabilities capabilities, boolean blaze3dVersionSupported) {
        return blaze3dVersionSupported && capabilities.supportsPortablePipeline();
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
        // The macOS native block is outside the Windows/Linux validation matrix. Measured on macOS:
        // a 6965-bone pack intermittently renders as one giant blob on the native path, while the
        // reference Java writer is correct. Keep macOS native SIMD disabled until that build is validated.
        if (!nativeSimdAllowedOnThisPlatform()) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: " + gpuReason + "; native SIMD disabled on macOS (unvalidated)");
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
