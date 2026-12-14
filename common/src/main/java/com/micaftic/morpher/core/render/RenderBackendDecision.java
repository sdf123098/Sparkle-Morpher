package com.micaftic.morpher.core.render;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.renderer.ModelPreviewRenderer;
import com.micaftic.morpher.client.renderer.SubmitRenderContext;
import com.micaftic.morpher.core.api.version.VersionAdapters;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.core.compat.oculus.OculusCompat;
import com.micaftic.morpher.core.gpu.Blaze3DRenderPath;
import com.micaftic.morpher.core.gpu.GpuCapability;
import com.micaftic.morpher.core.acceleration.AccelerationCapability;

public final class RenderBackendDecision {
    public enum Backend {
        BLAZE3D_GPU,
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
        if (!SmGraphicsBackendDetector.isRawOpenGlAllowed()) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow,
                    "raw OpenGL disabled for mcBackend=" + graphicsBackend + " (" + SmGraphicsBackendDetector.reason() + ")");
        }
        if (!SmGraphicsBackendDetector.isOpenGlLegacyGpuRendererEnabled()) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow,
                    "OpenGL legacy GPU renderer config disabled; mcBackend=" + graphicsBackend);
        }

        if (!allowDirectGpuRenderer) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "gpu disabled by caller");
        }
        if (textureLocation == null) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "gpu missing texture");
        }
        if (model.bakedBones == null || model.bakedBones.isEmpty()) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: no baked bones");
        }
        if (translucentTexture && OculusCompat.isShaderPackInUse()) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "gpu unsupported translucent texture under shaderpack");
        }
        if (disableGlow) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "gpu disabled by shaderpack glow compatibility");
        }
        if (hasSubmitContext) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "gpu disabled inside submit render context");
        }
        if (!worldRender) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "gpu disabled outside world render");
        }
        if (isPreview) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, compatibilityRenderer, disableGlow, "gpu disabled for preview");
        }
        if (firstPerson) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, true, translucentTexture, compatibilityRenderer, disableGlow, "gpu disabled for first person");
        }
        if (compatibilityRenderer) {
            return new RenderBackendDecision(Backend.JAVA, "java fallback: compatibility renderer enabled");
        }
        if (!gpuConfigured) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, false, disableGlow, "gpu config disabled");
        }
        if (!GpuCapability.isAvailable()) {
            return nativeOrJava(nativePolicy, conservativeRenderOnly, isPreview, firstPerson, translucentTexture, false, disableGlow, "gpu unavailable: " + GpuCapability.getReason());
        }
        return new RenderBackendDecision(Backend.GPU, OculusCompat.isShaderPackInUse() ? "gpu iris path" : "gpu direct path");
    }

    /**
     * Whether the native SIMD writer may be used on this OS.
     *
     * <p>macOS is excluded: Apple's OpenGL stack stops at 4.1 (no SSBO, so no GL GPU path), and the
     * macOS native dylib is outside the validated matrix — a 6965-bone pack intermittently reached the
     * vertex stage with garbage bone matrices on macOS + OpenGL. The Java writer is the reference
     * implementation and produces identical results, so this is a correctness guard, not a feature cut.</p>
     */
    static boolean nativeSimdAllowedOnThisPlatform() {
        String osName = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        return !osName.contains("mac") && !osName.contains("darwin");
    }

    /**
     * RULE-GFX-5：按能力而非后端名字决定是否走 Blaze3D portable 路径。
     *
     * <p>条件是「本版本提供 Blaze3D 管线」+「设备支持 portable pipeline」+「当前无法使用
     * raw OpenGL 直绘」。最后一项保证 OpenGL 后端继续走它更快的 raw GL 快路径，而
     * Vulkan 等没有 raw GL 的后端改走 backend-neutral 的 Blaze3D——这正是历史
     * {@code backend == VULKAN} 判断想表达的语义，但不依赖后端名字。</p>
     */
    static boolean supportsBlaze3DPortablePath(SmGraphicsCapabilities capabilities, boolean blaze3dVersionSupported) {
        // 2026-12-14：不再要求「当前后端没有 raw OpenGL」。OpenGL 后端同样走 Blaze3D——
        // raw GpuRenderPath 在 26.x 上本来就是死路径（hasSubmitContext 恒真，见 :117），
        // 而 Blaze3D 的骨髅数据通道换成 uniform texel buffer 后两端通用，
        // 这条路让 OpenGL 与 Vulkan 共用同一份 blaze3d_bone_skin 着色器（发光语义随之一致）。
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
        // macOS caps OpenGL at 4.1 (no SSBO), so the native block is the only accelerated path there and
        // it is not covered by the Windows/Linux validation matrix. Measured on macOS: a 6965-bone pack
        // intermittently renders as one giant blob on the GL backend (wrong bone matrices reaching the
        // vertex stage), while the reference Java writer is correct. Keep macOS on Java until the macOS
        // native build is validated; the cost is CPU skinning, which macOS pays anyway because it cannot
        // use the SSBO GPU path.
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
