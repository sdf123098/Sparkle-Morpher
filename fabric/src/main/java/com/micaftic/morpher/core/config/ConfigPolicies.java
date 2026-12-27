package com.micaftic.morpher.core.config;

import com.micaftic.morpher.client.action.ActionEngineMode;
import com.micaftic.morpher.config.GeneralConfig;
import com.micaftic.morpher.core.render.NativeSimdPolicy;
import com.micaftic.morpher.core.render.NativeSimdValidationMode;
import com.micaftic.morpher.core.api.config.ConfigValue;
import com.micaftic.morpher.core.render.SmRenderBackendMode;
import org.jetbrains.annotations.Nullable;

/** Stable policy boundary over legacy NeoForge ConfigSpec values. */
public final class ConfigPolicies {
    private static volatile RenderPolicy cachedRender;
    private static volatile MemoryPolicy cachedMemory;
    private static volatile DiagnosticsPolicy cachedDiagnostics;
    private static volatile PrivacyPolicy cachedPrivacy;
    private static volatile GraphicsPolicy cachedGraphics;
    private static volatile AudioPolicy cachedAudio;
    private static volatile FeaturePolicy cachedFeatures;
    private static volatile @Nullable ActionEngineMode actionEngineModeOverride;

    private ConfigPolicies() { }

    public static Snapshot snapshot() { return new Snapshot(render(), memory(), diagnostics(), privacy()); }

    public static RenderPolicy render() {
        boolean disableSelf = bool(GeneralConfig.DISABLE_SELF_MODEL, false);
        boolean disableOther = bool(GeneralConfig.DISABLE_OTHER_MODEL, false);
        boolean disableHands = bool(GeneralConfig.DISABLE_SELF_HANDS, false);
        boolean disableProj = bool(GeneralConfig.DISABLE_PROJECTILE_MODEL, false);
        boolean disableVeh = bool(GeneralConfig.DISABLE_VEHICLE_MODEL, false);
        boolean disableExtFp = bool(GeneralConfig.DISABLE_EXTERNAL_FP_ANIM, false);
        boolean disableGlow = bool(GeneralConfig.DISABLE_MODEL_GLOW_IN_SHADERPACK, true);
        boolean glowAdditive = bool(GeneralConfig.GLOW_ADDITIVE_BLEND, true);
        boolean animLod = bool(GeneralConfig.ANIMATION_DISTANCE_LOD, false);
        RenderPolicy c = cachedRender;
        if (c != null
                && c.disableSelfModel == disableSelf
                && c.disableOtherModel == disableOther
                && c.disableSelfHands == disableHands
                && c.disableProjectileModel == disableProj
                && c.disableVehicleModel == disableVeh
                && c.disableExternalFirstPersonAnimation == disableExtFp
                && c.disableModelGlowInShaderpack == disableGlow
                && c.glowAdditiveBlend == glowAdditive
                && c.animationDistanceLod == animLod) {
            return c;
        }
        RenderPolicy next = new RenderPolicy(disableSelf, disableOther, disableHands, disableProj, disableVeh, disableExtFp, false, true, disableGlow, glowAdditive, animLod);
        cachedRender = next;
        return next;
    }

    /** Face-cull escape hatch; default false keeps upstream bake semantics. */
    public static boolean disableModelFaceCulling() {
        return bool(GeneralConfig.DISABLE_MODEL_FACE_CULLING, false);
    }

    /** Developer-options panel-state writeback gate; default false keeps state immutable from the UI. */
    public static boolean developerStateWriteback() {
        return bool(GeneralConfig.DEVELOPER_STATE_WRITEBACK, false);
    }

    /**
     * Fill a standard action the pack left empty with an engine-generated clip built from that
     * pack's own skeleton (see {@code EngineBasicActionClips}) instead of borrowing the default
     * model. Default true; amplitude is gated on {@code query.ground_speed}/{@code query.vertical_speed}.
     */
    public static boolean engineBasicActionFallback() {
        return bool(GeneralConfig.ENGINE_BASIC_ACTION_FALLBACK, true);
    }
    /**
     * Skip clips that cannot move anything (every authored channel targets a bone the skeleton does
     * not define, no sound/particle instruction, and no other clip reads the variables they write).
     *
     * <p>Default true: the clip's pose contribution is already zero, so only its evaluation cost
     * disappears — 莉奈娅 drops from 6.02 ms to 0.69 ms per step with a bit-identical pose. The
     * switch exists so a pack can be compared against the old behaviour without a rebuild.</p>
     */
    public static boolean neutralizeInertAnimationClips() {
        return bool(GeneralConfig.NEUTRALIZE_INERT_ANIMATION_CLIPS, true);
    }

    /** [FP-COMPAT] first-person arm diagnostics; default false keeps release builds silent. */
    public static boolean firstPersonRenderDiagnostics() {
        return bool(GeneralConfig.FIRST_PERSON_RENDER_DIAGNOSTICS, false);
    }

    /**
     * Model picker presentation default. The model screen seeds its per-session style from this
     * once and afterwards remembers the user's in-screen override.
     */
    public static GeneralConfig.ModelPickerStyle modelPickerStyle() {
        GeneralConfig.ModelPickerStyle style = value(GeneralConfig.MODEL_PICKER_STYLE, GeneralConfig.ModelPickerStyle.AUTO);
        return style == null ? GeneralConfig.ModelPickerStyle.AUTO : style;
    }

    /** Controls which visible 3D model list cards continuously play their preview animation. */
    public static GeneralConfig.CardAnimationMode cardAnimationMode() {
        GeneralConfig.CardAnimationMode mode = value(GeneralConfig.CARD_ANIMATION_MODE, GeneralConfig.CardAnimationMode.HOVER_ONLY);
        return mode == null ? GeneralConfig.CardAnimationMode.HOVER_ONLY : mode;
    }

    /** Controls card preview refresh and script budget limits (DEFAULT 60/30 Hz vs UNLIMITED). */
    public static dev.spm.core.scene.PreviewLimitMode cardPreviewLimitMode() {
        dev.spm.core.scene.PreviewLimitMode mode = value(GeneralConfig.CARD_PREVIEW_LIMIT_MODE, dev.spm.core.scene.PreviewLimitMode.DEFAULT);
        return mode == null ? dev.spm.core.scene.PreviewLimitMode.DEFAULT : mode;
    }

    public static boolean isGpuDebugLog() {
        return bool(GeneralConfig.GPU_DEBUG_LOG, false);
    }

    public static boolean isGpuDebugVerboseLog() {
        return bool(GeneralConfig.GPU_DEBUG_VERBOSE_LOG, false);
    }

    public static boolean isAnimationDistanceLod() {
        return bool(GeneralConfig.ANIMATION_DISTANCE_LOD, false);
    }

    /**
     * Per-render-frame 60 Hz step ceiling (default {@code false} = the unchanged full catch-up).
     * See {@code HostAnimationStepBudget} for the cap, the drop semantics and the default value.
     */
    public static boolean isAnimationStepBudget() {
        return bool(GeneralConfig.ANIMATION_STEP_BUDGET, false);
    }

    /**
     * Timeline-script instruction ceiling per 60 Hz step, forwarded to spm-core's
     * {@code TimelineBudget}. Heavy YSM ribbon/cloth scripts are spread over several steps instead of
     * running whole in every step; {@code 0} disables the ceiling.
     */
    public static int animationTimelineBudget() {
        try {
            return GeneralConfig.ANIMATION_TIMELINE_BUDGET == null
                    ? com.micaftic.morpher.client.core.TimelineBudgetBridge.DEFAULT_INSTRUCTIONS_PER_STEP
                    : GeneralConfig.ANIMATION_TIMELINE_BUDGET.get();
        } catch (RuntimeException unloaded) {
            return com.micaftic.morpher.client.core.TimelineBudgetBridge.DEFAULT_INSTRUCTIONS_PER_STEP;
        }
    }

    public static boolean isExperimentalJavaVectorRenderer() {
        return bool(GeneralConfig.EXPERIMENTAL_JAVA_VECTOR_RENDERER, false);
    }

    public static boolean isAnimationDebugLog() {
        return bool(GeneralConfig.ANIMATION_DEBUG_LOG, false);
    }

    public static boolean isAnimationFrameProfiler() {
        return bool(GeneralConfig.ANIMATION_FRAME_PROFILER, false);
    }

    /** 2.4.0 action engine switch; defaults to {@link ActionEngineMode#NEW}. */
    public static ActionEngineMode actionEngineMode() {
        ActionEngineMode override = actionEngineModeOverride;
        if (override != null) {
            return override;
        }
        ActionEngineMode configured = value(GeneralConfig.ACTION_ENGINE_MODE, ActionEngineMode.NEW);
        return configured == null ? ActionEngineMode.NEW : configured;
    }

    /** Deterministic test-time override for {@link #actionEngineMode()}. Pass {@code null} to clear. */
    public static void setActionEngineModeOverride(@Nullable ActionEngineMode mode) {
        actionEngineModeOverride = mode;
    }

    public static void clearActionEngineModeOverride() {
        actionEngineModeOverride = null;
    }

    public static MemoryPolicy memory() {
        int audioBytes = integer(GeneralConfig.AUDIO_CACHE_MAX_BYTES, 64 * 1024 * 1024);
        int maxGpu = integer(GeneralConfig.MAX_CACHED_GPU_MODELS, 0);
        boolean lazy = bool(GeneralConfig.LAZY_MODEL_LOADING, true);
        int maxCpu = integer(GeneralConfig.MAX_RESIDENT_CPU_MODELS, 64);
        int ttl = integer(GeneralConfig.UNUSED_MODEL_TTL_SECONDS, 300);
        MemoryPolicy c = cachedMemory;
        if (c != null
                && c.audioCacheMaxBytes == audioBytes
                && c.maxCachedGpuModels == maxGpu
                && c.lazyModelLoading == lazy
                && c.maxResidentCpuModels == maxCpu
                && c.unusedModelTtlSeconds == ttl) {
            return c;
        }
        MemoryPolicy next = new MemoryPolicy(audioBytes, maxGpu, lazy, maxCpu, ttl);
        cachedMemory = next;
        return next;
    }

    public static DiagnosticsPolicy diagnostics() {
        boolean frameProf = bool(GeneralConfig.ANIMATION_FRAME_PROFILER, false);
        boolean animDebug = bool(GeneralConfig.ANIMATION_DEBUG_LOG, false);
        boolean warnRepeat = bool(GeneralConfig.WARN_REPEATED_ANIMATION_EVALUATION, true);
        boolean resStation = bool(GeneralConfig.RESOURCE_STATION_MONITOR_LOG, false);
        boolean netOnline = bool(GeneralConfig.NETWORK_ONLINE_DEBUG_LOG, false);
        boolean memProf = bool(GeneralConfig.MODEL_MEMORY_PROFILER, false);
        boolean importPerf = bool(GeneralConfig.MODEL_IMPORT_PERFORMANCE_LOG, false);
        boolean inputDebug = bool(GeneralConfig.INPUT_STATE_DEBUG_LOG, false);
        DiagnosticsPolicy c = cachedDiagnostics;
        if (c != null
                && c.animationFrameProfiler == frameProf
                && c.animationDebugLog == animDebug
                && c.warnRepeatedAnimationEvaluation == warnRepeat
                && c.resourceStationMonitorLog == resStation
                && c.networkOnlineDebugLog == netOnline
                && c.modelMemoryProfiler == memProf
                && c.modelImportPerformanceLog == importPerf
                && c.inputStateDebugLog == inputDebug) {
            return c;
        }
        DiagnosticsPolicy next = new DiagnosticsPolicy(frameProf, animDebug, warnRepeat, resStation, netOnline, memProf, importPerf, inputDebug);
        cachedDiagnostics = next;
        return next;
    }

    public static PrivacyPolicy privacy() {
        boolean enabled = bool(GeneralConfig.PRIVACY_MODE, false);
        PrivacyPolicy c = cachedPrivacy;
        if (c != null && c.enabled == enabled) {
            return c;
        }
        PrivacyPolicy next = new PrivacyPolicy(enabled);
        cachedPrivacy = next;
        return next;
    }

    public static GraphicsPolicy graphics() {
        SmRenderBackendMode mode = value(GeneralConfig.GRAPHICS_BACKEND_MODE, SmRenderBackendMode.AUTO);
        boolean glLegacy = bool(GeneralConfig.ENABLE_OPENGL_LEGACY_GPU_RENDERER, false);
        boolean disableRawGl = bool(GeneralConfig.DISABLE_RAW_OPENGL_ON_NON_OPENGL, true);
        boolean glBlur = bool(GeneralConfig.ENABLE_OPENGL_GUI_BLUR, false);
        NativeSimdPolicy simd = nativeSimdPolicy(value(GeneralConfig.NATIVE_SIMD_POLICY, GeneralConfig.NativeSimdPolicy.OFF));
        NativeSimdValidationMode simdVal = nativeSimdValidationMode(value(GeneralConfig.NATIVE_SIMD_VALIDATION_MODE, GeneralConfig.NativeSimdValidationMode.OFF));
        boolean javaVec = bool(GeneralConfig.EXPERIMENTAL_JAVA_VECTOR_RENDERER, false);
        boolean simdLog = bool(GeneralConfig.NATIVE_SIMD_COMPATIBILITY_LOG, false);
        boolean gpuLog = bool(GeneralConfig.GPU_DEBUG_LOG, false);
        boolean gpuVerbose = bool(GeneralConfig.GPU_DEBUG_VERBOSE_LOG, false);
        boolean roulette = bool(GeneralConfig.ENABLE_BLAZE3D_ROULETTE_RENDERER, false);
        GraphicsPolicy c = cachedGraphics;
        if (c != null
                && c.backendMode == mode
                && c.openGlLegacyGpuRenderer == glLegacy
                && c.disableRawOpenGlOnNonOpenGl == disableRawGl
                && c.openGlGuiBlur == glBlur
                && c.nativeSimdPolicy == simd
                && c.nativeSimdValidationMode == simdVal
                && c.experimentalJavaVectorRenderer == javaVec
                && c.nativeSimdCompatibilityLog == simdLog
                && c.gpuDebugLog == gpuLog
                && c.gpuDebugVerboseLog == gpuVerbose
                && c.blaze3dRouletteRenderer == roulette) {
            return c;
        }
        GraphicsPolicy next = new GraphicsPolicy(mode, glLegacy, disableRawGl, glBlur, simd, simdVal, javaVec, simdLog, gpuLog, gpuVerbose, roulette);
        cachedGraphics = next;
        return next;
    }

    public static AudioPolicy audio() {
        double vol = decimal(GeneralConfig.SOUND_VOLUME, 100.0);
        AudioPolicy c = cachedAudio;
        if (c != null && Double.compare(c.soundVolumePercent, vol) == 0) {
            return c;
        }
        AudioPolicy next = new AudioPolicy(vol);
        cachedAudio = next;
        return next;
    }

    public static FeaturePolicy features() {
        boolean fbElytra = bool(GeneralConfig.EXPERIMENTAL_FALLBACK_ELYTRA_WITHOUT_LOCATOR, false);
        boolean enElytra = bool(GeneralConfig.EXPERIMENTAL_ENABLE_ELYTRA_FOR_DEFAULT_AND_MISC_MODELS, false);
        boolean vkProbe = bool(GeneralConfig.VULKAN_EXPERIMENTAL_CAPABILITY_PROBE, false);
        boolean rouletteLog = bool(GeneralConfig.ANIMATION_ROULETTE_DEBUG_LOG, false);
        FeaturePolicy c = cachedFeatures;
        if (c != null
                && c.experimentalFallbackElytraWithoutLocator == fbElytra
                && c.experimentalEnableElytraForDefaultAndMiscModels == enElytra
                && c.vulkanExperimentalCapabilityProbe == vkProbe
                && c.animationRouletteDebugLog == rouletteLog) {
            return c;
        }
        FeaturePolicy next = new FeaturePolicy(fbElytra, enElytra, vkProbe, true, rouletteLog);
        cachedFeatures = next;
        return next;
    }

    private static NativeSimdPolicy nativeSimdPolicy(GeneralConfig.NativeSimdPolicy value) { return value == null ? NativeSimdPolicy.OFF : NativeSimdPolicy.valueOf(value.name()); }
    private static NativeSimdValidationMode nativeSimdValidationMode(GeneralConfig.NativeSimdValidationMode value) { return value == null ? NativeSimdValidationMode.OFF : NativeSimdValidationMode.valueOf(value.name()); }
    private static boolean bool(ConfigValue<Boolean> value, boolean fallback) { if (value == null) return fallback; try { return value.get(); } catch (Exception ignored) { return fallback; } }
    private static int integer(ConfigValue<Integer> value, int fallback) { if (value == null) return fallback; try { return value.get(); } catch (Exception ignored) { return fallback; } }
    private static double decimal(ConfigValue<Double> value, double fallback) { if (value == null) return fallback; try { return value.get(); } catch (Exception ignored) { return fallback; } }
    private static <T> T value(ConfigValue<T> value, T fallback) { if (value == null) return fallback; try { T result = value.get(); return result == null ? fallback : result; } catch (Exception ignored) { return fallback; } }

    public record Snapshot(RenderPolicy render, MemoryPolicy memory, DiagnosticsPolicy diagnostics, PrivacyPolicy privacy) { }
    public record RenderPolicy(boolean disableSelfModel, boolean disableOtherModel, boolean disableSelfHands, boolean disableProjectileModel, boolean disableVehicleModel, boolean disableExternalFirstPersonAnimation, boolean useCompatibilityRenderer, boolean useGpuRenderer, boolean disableModelGlowInShaderpack, boolean glowAdditiveBlend, boolean animationDistanceLod) { }
    public record MemoryPolicy(int audioCacheMaxBytes, int maxCachedGpuModels, boolean lazyModelLoading, int maxResidentCpuModels, int unusedModelTtlSeconds) { }
    public record DiagnosticsPolicy(boolean animationFrameProfiler, boolean animationDebugLog, boolean warnRepeatedAnimationEvaluation, boolean resourceStationMonitorLog, boolean networkOnlineDebugLog, boolean modelMemoryProfiler, boolean modelImportPerformanceLog, boolean inputStateDebugLog) { }
    public record PrivacyPolicy(boolean enabled) { }
    public record GraphicsPolicy(SmRenderBackendMode backendMode, boolean openGlLegacyGpuRenderer, boolean disableRawOpenGlOnNonOpenGl, boolean openGlGuiBlur, NativeSimdPolicy nativeSimdPolicy, NativeSimdValidationMode nativeSimdValidationMode, boolean experimentalJavaVectorRenderer, boolean nativeSimdCompatibilityLog, boolean gpuDebugLog, boolean gpuDebugVerboseLog, boolean blaze3dRouletteRenderer) { }
    public record AudioPolicy(double soundVolumePercent) { }
    public record FeaturePolicy(boolean experimentalFallbackElytraWithoutLocator, boolean experimentalEnableElytraForDefaultAndMiscModels, boolean vulkanExperimentalCapabilityProbe, boolean worldRendererHook, boolean animationRouletteDebugLog) { }
}
