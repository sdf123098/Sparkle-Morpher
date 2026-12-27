package com.micaftic.morpher.config;

import com.micaftic.morpher.client.action.ActionEngineMode;
import com.micaftic.morpher.core.api.config.ConfigAccess;
import com.micaftic.morpher.core.api.config.ConfigSpec;
import com.micaftic.morpher.core.api.config.ConfigSpecBuilder;
import com.micaftic.morpher.core.api.config.ConfigValue;
import com.micaftic.morpher.core.render.SmRenderBackendMode;

public class GeneralConfig {

    public static ConfigValue<Boolean> DISCLAIMER_SHOW;

    public static ConfigValue<Boolean> PRINT_ANIMATION_ROULETTE_MSG;

    public static ConfigValue<Boolean> DISABLE_SELF_MODEL;

    public static ConfigValue<Boolean> DISABLE_OTHER_MODEL;

    public static ConfigValue<Boolean> DISABLE_SELF_HANDS;

    public static ConfigValue<Boolean> DISABLE_PROJECTILE_MODEL;

    public static ConfigValue<Boolean> DISABLE_VEHICLE_MODEL;

    public static ConfigValue<Boolean> DISABLE_EXTERNAL_FP_ANIM;

    public static ConfigValue<Boolean> USE_COMPATIBILITY_RENDERER;

    public static ConfigValue<Double> SOUND_VOLUME;

    public static ConfigValue<Boolean> SHOW_MODEL_ID_FIRST;

    public static ConfigValue<ModelPickerStyle> MODEL_PICKER_STYLE;

    public static ConfigValue<CardAnimationMode> CARD_ANIMATION_MODE;

    public static ConfigValue<dev.spm.core.scene.PreviewLimitMode> CARD_PREVIEW_LIMIT_MODE;

    public static ConfigValue<Boolean> SOPHISTICATEDBACKPACK;

    public static ConfigValue<Boolean> PARCOOL;

    public static ConfigValue<Boolean> USE_GPU_RENDERER;

    public static ConfigValue<NativeSimdPolicy> NATIVE_SIMD_POLICY;

    public static ConfigValue<NativeSimdValidationMode> NATIVE_SIMD_VALIDATION_MODE;

    public static ConfigValue<Boolean> NATIVE_SIMD_COMPATIBILITY_LOG;

    public static ConfigValue<Boolean> EXPERIMENTAL_JAVA_VECTOR_RENDERER;

    public static ConfigValue<SmRenderBackendMode> GRAPHICS_BACKEND_MODE;

    public static ConfigValue<Boolean> DISABLE_RAW_OPENGL_ON_NON_OPENGL;

    public static ConfigValue<Boolean> ENABLE_OPENGL_LEGACY_GPU_RENDERER;

    public static ConfigValue<Boolean> ENABLE_OPENGL_GUI_BLUR;

    public static ConfigValue<Boolean> ENABLE_BLAZE3D_ROULETTE_RENDERER;

    public static ConfigValue<Boolean> MODEL_MEMORY_PROFILER;

    public static ConfigValue<Boolean> MODEL_IMPORT_PERFORMANCE_LOG;

    public static ConfigValue<Boolean> ANIMATION_FRAME_PROFILER;

    public static ConfigValue<Boolean> ANIMATION_DEBUG_LOG;

    public static ConfigValue<Boolean> NEUTRALIZE_INERT_ANIMATION_CLIPS;

    public static ConfigValue<Boolean> ENGINE_BASIC_ACTION_FALLBACK;

    public static ConfigValue<Boolean> FIRST_PERSON_RENDER_DIAGNOSTICS;

    public static ConfigValue<Boolean> DEVELOPER_STATE_WRITEBACK;

    public static ConfigValue<Boolean> ANIMATION_ROULETTE_DEBUG_LOG;

    public static ConfigValue<Boolean> INPUT_STATE_DEBUG_LOG;

    public static ConfigValue<Boolean> EXPERIMENTAL_FALLBACK_ELYTRA_WITHOUT_LOCATOR;

    public static ConfigValue<Boolean> EXPERIMENTAL_ENABLE_ELYTRA_FOR_DEFAULT_AND_MISC_MODELS;

    public static ConfigValue<Boolean> WARN_REPEATED_ANIMATION_EVALUATION;

    public static ConfigValue<Boolean> RESOURCE_STATION_MONITOR_LOG;

    public static ConfigValue<Boolean> NETWORK_ONLINE_DEBUG_LOG;

    public static ConfigValue<Boolean> GPU_DEBUG_LOG;

    public static ConfigValue<Boolean> GPU_DEBUG_VERBOSE_LOG;

    public static ConfigValue<Boolean> VULKAN_EXPERIMENTAL_CAPABILITY_PROBE;

    public static ConfigValue<Integer> MAX_CACHED_GPU_MODELS;

    public static ConfigValue<Boolean> LAZY_MODEL_LOADING;

    public static ConfigValue<Boolean> CLOUD_CDN_CACHE;
    public static ConfigValue<Boolean> CLOUD_DISK_CACHE;
    public static ConfigValue<Integer> CLOUD_DISK_CACHE_MEGABYTES;

    public static ConfigValue<com.micaftic.morpher.cloud.client.CloudClientPerformance.Preset> CLOUD_PERFORMANCE_PRESET;
    public static ConfigValue<Integer> CLOUD_UPLOAD_CONCURRENCY;
    public static ConfigValue<Integer> CLOUD_PROCESSING_CONCURRENCY;

    public static ConfigValue<Boolean> PRIVACY_MODE;
    public static ConfigValue<com.micaftic.morpher.core.network.NetworkPreset> NETWORK_PRESET;
    public static ConfigValue<String> PEER_LISTENERS;
    public static ConfigValue<String> PEER_ENTRANCES;

    public static ConfigValue<Integer> MAX_RESIDENT_CPU_MODELS;

    public static ConfigValue<Integer> UNUSED_MODEL_TTL_SECONDS;

    public static ConfigValue<Integer> AUDIO_CACHE_MAX_BYTES;

    public static ConfigValue<Boolean> DISABLE_MODEL_GLOW_IN_SHADERPACK;
    /** Additive glow pass for {@code ysmGlow*} bones; see {@code GlowAdditiveRenderTypes}. */
    public static ConfigValue<Boolean> GLOW_ADDITIVE_BLEND;
    public static ConfigValue<Boolean> DISABLE_MODEL_FACE_CULLING;

    public static ConfigValue<Boolean> ANIMATION_DISTANCE_LOD;

    /**
     * Cap the 60 Hz animation steps one render frame may execute and drop the remainder, instead of
     * catching up the whole wall-clock delta inside a single frame. Default false = full catch-up,
     * exactly the behaviour before this switch existed.
     */
    public static ConfigValue<Boolean> ANIMATION_STEP_BUDGET;

    /**
     * Timeline-script instruction ceiling per 60 Hz step (spm-core {@code TimelineBudget}). A looping
     * script clip shorter than one step (YSM ribbon/cloth physics) that exceeds it is spread over
     * several steps and the skipped cycles are dropped, never replayed. 0 disables the ceiling.
     */
    public static ConfigValue<Integer> ANIMATION_TIMELINE_BUDGET;

    public static ConfigValue<ActionEngineMode> ACTION_ENGINE_MODE;

    public static ConfigValue<RouletteContentMode> ROULETTE_CONTENT_MODE;

    public enum RouletteContentMode {
        ORIGINAL,
        CUSTOM
    }

    /**
     * Native SIMD renderer policy (NATIVE_SIMD_26X_AGGRESSIVE_ROLLOUT_PLAN Phase 3).
     * OFF       - always Java fallback when the GPU path is not used (kill switch).
     * SAFE      - current 26.x conservative gates (troubleshooting / rollback).
     * AGGRESSIVE - prefer Native SIMD whenever the native runtime is loaded and the
     *             compatibility renderer is disabled, except documented unsafe cases.
     *             Intended release default.
     */
    public enum NativeSimdPolicy {
        OFF,
        SAFE,
        AGGRESSIVE
    }

    /**
     * Validation diagnostics comparing Java and native model state without changing
     * the rendered path (Phase 2). Used to hunt mismatches around the AGGRESSIVE flip.
     * OFF             - no comparison.
     * LOG_MISMATCH    - render normally, log a compact mismatch summary.
     * STRICT_FALLBACK - disable Native SIMD for the session when mismatches occur.
     * CRASH_TEST      - development only; throws on mismatch.
     */
    public enum NativeSimdValidationMode {
        OFF,
        LOG_MISMATCH,
        STRICT_FALLBACK,
        CRASH_TEST
    }

    /**
     * 模型选择页的展示偏好默认值（可用模型页工具栏按钮当场覆盖，覆盖后不再回读本项）。
     * AUTO  - 列表区面积够就画 3D 卡片、不够自动回退图标+文字网格（默认）。
     * CARDS - 强制卡片目录；面积不足时放宽到 1×1 并改用滚动，仅在完全放不下时回退。
     * LIST  - 强制经典图标+文字网格（低配 / 怀旧）。
     */
    public enum ModelPickerStyle {
        AUTO,
        CARDS,
        LIST
    }

    /**
     * Controls which visible 3D model list cards continuously play their preview animation.
     * HOVER_ONLY         - Only the hovered card animates; others stay cached on their cover pose (default).
     * SELECTED_AND_HOVER - Both the selected card and hovered card animate.
     * ALL                - Every visible card with a preview animation animates (dynamically throttled when dense).
     * OFF                - All cards stay static on their initial cover pose.
     */
    public enum CardAnimationMode {
        HOVER_ONLY,
        SELECTED_AND_HOVER,
        ALL,
        OFF
    }

    public static boolean safeGet(ConfigValue<Boolean> value) {
        return safeGet(value, false);
    }

    public static boolean safeGet(ConfigValue<Boolean> value, boolean fallback) {
        try { return value == null ? fallback : value.get(); } catch (IllegalStateException e) { return fallback; }
    }

    public static <T extends Enum<T>> T safeGet(ConfigValue<T> value, T fallback) {
        try { return value == null ? fallback : value.get(); } catch (IllegalStateException e) { return fallback; }
    }

    public static ConfigSpec buildSpec() {
        ConfigSpecBuilder builder = ConfigAccess.builder();
        defineGeneral(builder);
        ExtraPlayerRenderConfig.define(builder);
        return builder.build();
    }

    public static void defineGeneral(ConfigSpecBuilder builder) {
        builder.push("general");
        builder.comment("Whether to display disclaimer GUI");
        DISCLAIMER_SHOW = builder.define("DisclaimerShow", false);
        builder.comment("Whether to print animation roulette play message");
        PRINT_ANIMATION_ROULETTE_MSG = builder.define("PrintAnimationRouletteMsg", false);
        builder.comment("Prevents rendering of self player's model");
        DISABLE_SELF_MODEL = builder.define("DisableSelfModel", false);
        builder.comment("Prevents rendering of other player's model");
        DISABLE_OTHER_MODEL = builder.define("DisableOtherModel", false);
        builder.comment("Prevents rendering of self player's hand");
        DISABLE_SELF_HANDS = builder.define("DisableSelfHands", false);
        builder.comment("Prevents rendering of projectile model");
        DISABLE_PROJECTILE_MODEL = builder.define("DisableProjectileModel", false);
        builder.comment("Prevents rendering of vehicle model");
        DISABLE_VEHICLE_MODEL = builder.define("DisableVehicleModel", false);
        builder.comment("Disable first person animation from other mods.");
        DISABLE_EXTERNAL_FP_ANIM = builder.define("DisableExternalFirstPersonAnim", false);
        builder.comment("If rendering errors occur, try turning on this.");
        USE_COMPATIBILITY_RENDERER = builder.define("UseCompatibilityRenderer", false);
        builder.comment("GPU skinning renderer master switch (Blaze3D on both OpenGL and Vulkan backends). Enabled by default (true); also gated by UseCompatibilityRenderer and GraphicsBackendMode.");
        USE_GPU_RENDERER = builder.define("UseGpuRenderer", true);
        GRAPHICS_BACKEND_MODE = builder.comment("Graphics backend policy. AUTO uses Minecraft's detected device, VANILLA_PIPELINE_ONLY disables raw OpenGL paths, OPENGL_LEGACY_COMPAT permits legacy OpenGL acceleration only on OpenGL, DISABLED_GPU_ACCELERATION disables raw OpenGL acceleration.")
                .defineEnum("GraphicsBackendMode", SmRenderBackendMode.AUTO);
        DISABLE_RAW_OPENGL_ON_NON_OPENGL = builder.comment("Prevent raw OpenGL probes/renderers when Minecraft is not using an OpenGL backend.")
                .define("DisableRawOpenGlOnNonOpenGl", true);
        ENABLE_OPENGL_LEGACY_GPU_RENDERER = builder.comment("Retained raw OpenGL policy compatibility switch. Model and preview GPU skinning use the shared Blaze3D render path; this switch does not select a fallback for Blaze3D bone storage.")
                .define("EnableOpenGlLegacyGpuRenderer", true);
        ENABLE_OPENGL_GUI_BLUR = builder.comment("Allow raw OpenGL GUI blur/shader effects on OpenGL. Disabled by default for Vulkan compatibility.")
                .define("EnableOpenGlGuiBlur", false);
        ENABLE_BLAZE3D_ROULETTE_RENDERER = builder.comment("Experimental 1.2.2 Blaze3D portable roulette (pie) renderer: CPU-triangulated ring segments submitted via 26.2 CommandEncoder, unified across OpenGL/Vulkan (replaces per-scanline graphics.fill on non-OpenGL). Disabled by default while the GUI pass timing is being validated.")
                .define("EnableBlaze3DRouletteRenderer", false);
        builder.comment("Native SIMD renderer policy. OFF uses the direct Java/GPU path without per-frame off-heap vertex marshaling (default). SAFE and AGGRESSIVE opt back into native CPU vertex transformation.");
        NATIVE_SIMD_POLICY = builder.defineEnum("NativeSimdPolicy", NativeSimdPolicy.OFF);
        builder.comment("Compare Java and native model state to hunt mismatches without changing the rendered path. OFF disables. LOG_MISMATCH logs a compact summary. STRICT_FALLBACK disables Native SIMD for the session on mismatch. CRASH_TEST throws on mismatch (development only).");
        NATIVE_SIMD_VALIDATION_MODE = builder.defineEnum("NativeSimdValidationMode", NativeSimdValidationMode.OFF);
        builder.comment("Render ysmGlow bones with normal entity lighting while a shader pack is active. DEFAULT ON: with a shader pack loaded, glow bones stop glowing unless this is set to false.");
        DISABLE_MODEL_GLOW_IN_SHADERPACK = builder.define("DisableModelGlowInShaderpack", true);
        builder.comment("Draw ysmGlow bones as an additive (light-accumulating) pass instead of vanilla's cutout + full lightmap. DEFAULT ON: glow textures with soft alpha edges finally read as glow instead of hard grey blocks. Turn off to fall back to the plain full-bright cutout look.");
        GLOW_ADDITIVE_BLEND = builder.define("GlowAdditiveBlend", false);
        builder.comment("Disable the per-cube face cull baked into models. Turn this on if a model loses faces/parts at certain angles. Changing it reloads models.");
        DISABLE_MODEL_FACE_CULLING = builder.define("DisableModelFaceCulling", false);
        ROULETTE_CONTENT_MODE = builder.defineEnum("RouletteContentMode", RouletteContentMode.ORIGINAL);
        builder.comment("The amount of volume when the animation is played.");
        SOUND_VOLUME = builder.defineInRange("SoundVolume", 100.0d, 0.0d, 100.0d);
        builder.comment("Whether to display model ID first in the model selection screen, instead of the model name filled in by the model author.");
        SHOW_MODEL_ID_FIRST = builder.define("ShowModelIdFirst", false);
        builder.comment("Default presentation of the model selection grid. AUTO shows 3D cards when the list area is big enough and falls back to the classic icon+text grid otherwise. CARDS forces the card catalog (falls back only when not even one readable card fits). LIST forces the classic grid.");
        MODEL_PICKER_STYLE = builder.defineEnum("ModelPickerStyle", ModelPickerStyle.AUTO);
        builder.comment("Controls which visible 3D model cards animate in the model list. HOVER_ONLY animates only the hovered card while keeping other cards cached on their cover pose (default). SELECTED_AND_HOVER also animates the selected card. ALL animates all visible cards. OFF keeps all cards static.");
        CARD_ANIMATION_MODE = builder.defineEnum("CardAnimationMode", CardAnimationMode.HOVER_ONLY);
        builder.comment("Card preview refresh limit mode. DEFAULT prioritizes focused cards at 60 Hz and unfocused cards at 30 Hz within bounded budgets. UNLIMITED removes interval, card-count, frame-time, and card-specific script/bone caps.");
        CARD_PREVIEW_LIMIT_MODE = builder.defineEnum("CardPreviewLimitMode", dev.spm.core.scene.PreviewLimitMode.DEFAULT);
        builder.pop();
        builder.push("Integration");
        SOPHISTICATEDBACKPACK = builder.define("SophisticatedBackpack", true);
        PARCOOL = builder.define("Parcool", true);
        builder.pop();
        builder.push("ExperimentalTesting");
        builder.comment("Log model loading memory checkpoints. Intended for diagnostics only.");
        MODEL_MEMORY_PROFILER = builder.define("ModelMemoryProfiler", false);
        builder.comment("Print [SM][Perf] timing logs for model import, upload, and reload checkpoints. Intended for diagnostics only.");
        MODEL_IMPORT_PERFORMANCE_LOG = builder.define("ModelImportPerformanceLog", false);
        builder.comment("Collect animation timing/evaluation diagnostics. Intended for diagnostics only.");
        ANIMATION_FRAME_PROFILER = builder.define("AnimationFrameProfiler", false);
        builder.comment("Print one [SM-ANIM] line for each animation evaluation when AnimationFrameProfiler is enabled.");
        ANIMATION_DEBUG_LOG = builder.define("AnimationDebugLog", false);
        builder.comment("Skip the body of clips that only drive bones the skeleton does not define and whose Molang variables nothing else reads. Such clips cannot move anything, but a pack may still pay for them every step (Linnea re-runs 1.2 MB of ribbon physics per tick for a hair chain its geometry dropped). Timing and loop stay untouched. Client-side only.");
        NEUTRALIZE_INERT_ANIMATION_CLIPS = builder.define("NeutralizeInertAnimationClips", true);
        builder.comment("Fill a standard action the pack left empty (idle/walk/run/jump/sneak/sit/swim/fly/climb) with an engine-generated clip driven by this pack's own skeleton and gated on the entity state, instead of borrowing the default model's clip. Amplitude follows query.ground_speed / query.vertical_speed, so a pack that plays one of these names as its rest state still stands still. Client-side only.");
        ENGINE_BASIC_ACTION_FALLBACK = builder.define("EngineBasicActionFallback", true);
        builder.comment("Print [FP-COMPAT] first-person arm render decisions (FP-COMPAT-PUNCHY-001). Logs on state change plus a 5s heartbeat. Client-side only.");
        FIRST_PERSON_RENDER_DIAGNOSTICS = builder.define("FirstPersonRenderDiagnostics", false);
        builder.comment("Allow panel-state writeback in the developer group. Default off; enabling it lets a model author reproduce a captured panel state. Client-side only.");
        DEVELOPER_STATE_WRITEBACK = builder.define("DeveloperStateWriteback", false);
        builder.comment("Print [SM-ROULETTE] diagnostics for animation roulette clicks, server resolution, and client playback resolution. Default off.");
        ANIMATION_ROULETTE_DEBUG_LOG = builder.define("AnimationRouletteDebugLog", false);
        builder.comment("Print [SM-INPUT] diagnostics for attack/use mouse clicks, key state, vanilla swing/use state, and local animation pulses.");
        INPUT_STATE_DEBUG_LOG = builder.define("InputStateDebugLog", false);
        builder.comment("Allow fallback elytra rendering for models without ElytraLocator. Experimental and may not align perfectly.");
        EXPERIMENTAL_FALLBACK_ELYTRA_WITHOUT_LOCATOR = builder.define("ExperimentalFallbackElytraWithoutLocator", false);
        builder.comment("Re-enable elytra rendering for default and misc built-in models, plus models whose ElytraLocator is nested under an Elytra display bone.");
        EXPERIMENTAL_ENABLE_ELYTRA_FOR_DEFAULT_AND_MISC_MODELS = builder.define("ExperimentalEnableElytraForDefaultAndMiscModels", false);
        builder.comment("Warn when the same entity evaluates animation more than once in the same render frame.");
        WARN_REPEATED_ANIMATION_EVALUATION = builder.define("WarnRepeatedAnimationEvaluation", true);
        builder.comment("Reduce animation update rates for distant entities. Disabled by default for smoother animation.");
        ANIMATION_DISTANCE_LOD = builder.define("AnimationDistanceLod", false);
        builder.comment("Cap the 60Hz animation steps one render frame may execute (2 steps = a 30 Hz floor) and drop the rest of that frame's catch-up instead of carrying it to the next frame. Disabled by default: the default behaviour is the unchanged full catch-up.");
        ANIMATION_STEP_BUDGET = builder.define("AnimationStepBudget", true);
        builder.comment("Timeline-script instructions one clip may run per 60Hz step. DEFAULT 0 = off: many YSM packs compute the whole visible pose inside that per-step script (v.mhair_*/bone_rot_*), so spending it over several steps makes the model look frozen even though the frame gets cheaper. Raise it (e.g. 4000) only for packs whose script is pure physics, to trade motion rate for frame time.");
        ANIMATION_TIMELINE_BUDGET = builder.defineInRange("AnimationTimelineBudget", 0, 0, 2000000);
        builder.comment("Action engine selection mode: NEW (2.4.0 semantic ActionStateMachine, default), SHADOW (dual-run diff recording), or LEGACY (escape hatch to legacy predicate stack).");
        ACTION_ENGINE_MODE = builder.defineEnum("ActionEngineMode", ActionEngineMode.NEW);
        builder.comment("Use the incubating Java Vector API for part of the Java fallback renderer. Experimental and default off; if the module is unavailable, Sparkle Morpher automatically falls back to scalar Java math.");
        EXPERIMENTAL_JAVA_VECTOR_RENDERER = builder.define("ExperimentalJavaVectorRenderer", false);
        builder.comment("Print [SM-NATIVE-COMPAT] diagnostics when a model uses Native SIMD compatibility culling safeguards. Intended for model troubleshooting only.");
        NATIVE_SIMD_COMPATIBILITY_LOG = builder.define("NativeSimdCompatibilityLog", false);
        builder.comment("Print detailed [SM-RESOURCE] logs for resource station listing, HTTP, preview, and download diagnostics.");
        RESOURCE_STATION_MONITOR_LOG = builder.define("ResourceStationMonitorLog", false);
        builder.comment("Print detailed client/server online model sync diagnostics. Default off.");
        NETWORK_ONLINE_DEBUG_LOG = builder.define("NetworkOnlineDebugLog", false);
        builder.comment("Print [SM-GPU] diagnostics for GPU renderer path selection, mesh build, draw counts, and GL errors. Intended for diagnostics only.");
        GPU_DEBUG_LOG = builder.define("GpuDebugLog", false);
        builder.comment("Print verbose per-draw [SM-GPU] diagnostics. Requires GpuDebugLog and may be noisy.");
        GPU_DEBUG_VERBOSE_LOG = builder.define("GpuDebugVerboseLog", false);
        builder.comment("Run a 26.2-only Vulkan backend capability probe at client startup. Diagnostics only: no rendering, no compute dispatch, default off.");
        VULKAN_EXPERIMENTAL_CAPABILITY_PROBE = builder.define("VulkanExperimentalCapabilityProbe", false);
        builder.comment("Maximum client models allowed to keep GPU/native render caches. 0 disables LRU unloading.");
        MAX_CACHED_GPU_MODELS = builder.defineInRange("MaxCachedGpuModels", 0, 0, 512);
        builder.comment("Load local and cached server models only when they are first rendered or selected.");
        LAZY_MODEL_LOADING = builder.define("LazyModelLoading", true);
        builder.comment("Use the public CDN-cached content route for Cloud assets explicitly marked PUBLIC.");
        CLOUD_CDN_CACHE = builder.define("CloudCdnCache", true);
        builder.comment("Keep downloaded Cloud assets in a local cache so a reopened model needs no network request. Only the dedicated cloud-cache directory is written.");
        CLOUD_DISK_CACHE = builder.define("CloudDiskCache", true);
        builder.comment("Size limit of the Cloud disk cache in megabytes. Model bytes and card images share this budget; the least recently used entries are evicted first.");
        CLOUD_DISK_CACHE_MEGABYTES = builder.defineInRange("CloudDiskCacheMegabytes", 512, 64, 8192);
        builder.comment("Use local models only and block all Sparkle Morpher client-to-server traffic.");
        PRIVACY_MODE = builder.define("PrivacyMode", false);
        CLOUD_PERFORMANCE_PRESET = builder.comment("Client-side SPM Cloud performance preset. UNLIMITED adds no client concurrency cap; server limits still apply.").defineEnum("CloudPerformancePreset", com.micaftic.morpher.cloud.client.CloudClientPerformance.Preset.UNLIMITED);
        CLOUD_UPLOAD_CONCURRENCY = builder.comment("Concurrent Cloud uploads in CUSTOM mode. 0 means unlimited.").defineInRange("CloudUploadConcurrency", 0, 0, 64);
        CLOUD_PROCESSING_CONCURRENCY = builder.comment("Concurrent Cloud model imports in CUSTOM mode. 0 means unlimited.").defineInRange("CloudProcessingConcurrency", 0, 0, 64);
        NETWORK_PRESET = builder.comment("Network permissions and ready model source priority. AUTO preserves automatic LAN and existing Cloud. Credentials are retained.").defineEnum("NetworkPreset", com.micaftic.morpher.core.network.NetworkPreset.AUTO);
        PEER_LISTENERS = builder.comment("Explicit model TCP listeners, at most two local wildcard/loopback host:port entries separated by commas. IPv6 uses brackets.").define("PeerModelListeners", "0.0.0.0:26437");
        PEER_ENTRANCES = builder.comment("Explicit advertised model TCP endpoints, separated by commas. Sakura model mapping is independent of the Minecraft game mapping. No invitation secrets are saved.").define("PeerModelEntrances", "");
        builder.comment("Maximum models whose CPU geometry and animation data stay resident. Idle models reload from their source when used again.");
        MAX_RESIDENT_CPU_MODELS = builder.defineInRange("MaxResidentCpuModels", 64, 1, 512);
        builder.comment("Minimum idle time before an unused client model GPU/native cache can be unloaded by LRU.");
        UNUSED_MODEL_TTL_SECONDS = builder.defineInRange("UnusedModelTtlSeconds", 300, 30, 86400);
        builder.comment("Maximum decoded audio cache bytes across all client models. 0 disables decoded audio caching.");
        AUDIO_CACHE_MAX_BYTES = builder.defineInRange("AudioCacheMaxBytes", 64 * 1024 * 1024, 0, 512 * 1024 * 1024);
        builder.pop();
    }
}
