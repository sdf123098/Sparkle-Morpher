package com.micaftic.morpher.config;

import com.micaftic.morpher.client.action.ActionEngineMode;

public class GeneralConfig {

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DISCLAIMER_SHOW;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue PRINT_ANIMATION_ROULETTE_MSG;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DISABLE_SELF_MODEL;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DISABLE_OTHER_MODEL;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DISABLE_SELF_HANDS;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DISABLE_PROJECTILE_MODEL;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DISABLE_VEHICLE_MODEL;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DISABLE_EXTERNAL_FP_ANIM;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue USE_COMPATIBILITY_RENDERER;

    public static net.neoforged.neoforge.common.ModConfigSpec.DoubleValue SOUND_VOLUME;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue SHOW_MODEL_ID_FIRST;
    public static net.neoforged.neoforge.common.ModConfigSpec.EnumValue<ModelPickerStyle> MODEL_PICKER_STYLE;

    public static net.neoforged.neoforge.common.ModConfigSpec.EnumValue<CardAnimationMode> CARD_ANIMATION_MODE;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue SOPHISTICATEDBACKPACK;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue PARCOOL;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue USE_GPU_RENDERER;

    public static net.neoforged.neoforge.common.ModConfigSpec.EnumValue<NativeSimdPolicy> NATIVE_SIMD_POLICY;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DISABLE_MODEL_GLOW_IN_SHADERPACK;
    /** Glow bones in a translucent-emissive pass so soft alpha edges survive; see GlowAdditiveRenderTypes. */
    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue GLOW_ADDITIVE_BLEND;
    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DISABLE_MODEL_FACE_CULLING;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue ANIMATION_DISTANCE_LOD;

    /**
     * Cap the 60 Hz animation steps one render frame may execute and drop the remainder, instead of
     * catching up the whole wall-clock delta inside a single frame. Default false = full catch-up,
     * exactly the behaviour before this switch existed.
     */
    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue ANIMATION_STEP_BUDGET;

    /**
     * Timeline-script instruction ceiling per 60 Hz step (spm-core {@code TimelineBudget}). A looping
     * script clip shorter than one step (YSM ribbon/cloth physics) that exceeds it is spread over
     * several steps and the skipped cycles are dropped, never replayed. 0 disables the ceiling.
     */
    public static net.neoforged.neoforge.common.ModConfigSpec.IntValue ANIMATION_TIMELINE_BUDGET;

    public static net.neoforged.neoforge.common.ModConfigSpec.EnumValue<ActionEngineMode> ACTION_ENGINE_MODE;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue EXPERIMENTAL_JAVA_VECTOR_RENDERER;

    public static net.neoforged.neoforge.common.ModConfigSpec.EnumValue<RouletteContentMode> ROULETTE_CONTENT_MODE;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue ANIMATION_FRAME_PROFILER;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue ANIMATION_DEBUG_LOG;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue NEUTRALIZE_INERT_ANIMATION_CLIPS;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue ENGINE_BASIC_ACTION_FALLBACK;


    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue FIRST_PERSON_RENDER_DIAGNOSTICS;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue FIRST_PERSON_PUNCHY_ARM_BRIDGE;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue DEVELOPER_STATE_WRITEBACK;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue ANIMATION_ROULETTE_DEBUG_LOG;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue INPUT_STATE_DEBUG_LOG;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue WARN_REPEATED_ANIMATION_EVALUATION;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue RESOURCE_STATION_MONITOR_LOG;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue NETWORK_ONLINE_DEBUG_LOG;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue MODEL_MEMORY_PROFILER;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue MODEL_IMPORT_PERFORMANCE_LOG;

    public static net.neoforged.neoforge.common.ModConfigSpec.IntValue AUDIO_CACHE_MAX_BYTES;

    public static net.neoforged.neoforge.common.ModConfigSpec.IntValue MAX_CACHED_GPU_MODELS;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue LAZY_MODEL_LOADING;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue CLOUD_CDN_CACHE;
    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue CLOUD_DISK_CACHE;
    public static net.neoforged.neoforge.common.ModConfigSpec.IntValue CLOUD_DISK_CACHE_MEGABYTES;

    public static net.neoforged.neoforge.common.ModConfigSpec.EnumValue<com.micaftic.morpher.cloud.client.CloudClientPerformance.Preset> CLOUD_PERFORMANCE_PRESET;
    public static net.neoforged.neoforge.common.ModConfigSpec.IntValue CLOUD_UPLOAD_CONCURRENCY;
    public static net.neoforged.neoforge.common.ModConfigSpec.IntValue CLOUD_PROCESSING_CONCURRENCY;

    public static net.neoforged.neoforge.common.ModConfigSpec.BooleanValue PRIVACY_MODE;
    public static net.neoforged.neoforge.common.ModConfigSpec.EnumValue<com.micaftic.morpher.core.network.NetworkPreset> NETWORK_PRESET;
    public static net.neoforged.neoforge.common.ModConfigSpec.ConfigValue<String> PEER_LISTENERS;
    public static net.neoforged.neoforge.common.ModConfigSpec.ConfigValue<String> PEER_ENTRANCES;

    public static net.neoforged.neoforge.common.ModConfigSpec.IntValue MAX_RESIDENT_CPU_MODELS;

    public static net.neoforged.neoforge.common.ModConfigSpec.IntValue UNUSED_MODEL_TTL_SECONDS;

    public enum RouletteContentMode {
        ORIGINAL,
        CUSTOM
    }

    public enum NativeSimdPolicy {
        OFF,
        SAFE,
        AGGRESSIVE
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

    public enum CardAnimationMode {
        HOVER_ONLY,
        SELECTED_AND_HOVER,
        ALL,
        OFF
    }

    public static boolean safeGet(net.neoforged.neoforge.common.ModConfigSpec.BooleanValue value, boolean defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            return value.get();
        } catch (Exception e) {
            return defaultValue;
        }
    }

    public static <T extends Enum<T>> T safeGet(net.neoforged.neoforge.common.ModConfigSpec.EnumValue<T> value, T defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            return value.get();
        } catch (Exception e) {
            return defaultValue;
        }
    }

    public static int safeInt(net.neoforged.neoforge.common.ModConfigSpec.IntValue value, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            return value.get();
        } catch (Exception e) {
            return defaultValue;
        }
    }

    public static net.neoforged.neoforge.common.ModConfigSpec buildSpec() {
        net.neoforged.neoforge.common.ModConfigSpec.Builder builder = new net.neoforged.neoforge.common.ModConfigSpec.Builder();
        defineGeneral(builder);
        ExtraPlayerRenderConfig.define(builder);
        return builder.build();
    }

    public static void defineGeneral(net.neoforged.neoforge.common.ModConfigSpec.Builder builder) {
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
        builder.comment("Test renderer.");
        USE_GPU_RENDERER = builder.define("UseGpuRenderer", true);
        builder.comment("Native SIMD renderer policy. OFF uses the direct Java/GPU path without per-frame off-heap vertex marshaling (default). SAFE and AGGRESSIVE opt back into native CPU vertex transformation.");
        NATIVE_SIMD_POLICY = builder.defineEnum("NativeSimdPolicy", NativeSimdPolicy.OFF);
        builder.comment("Render ysmGlow bones with normal entity lighting while a shader pack is active.");
        DISABLE_MODEL_GLOW_IN_SHADERPACK = builder.define("DisableModelGlowInShaderpack", true);
        builder.comment("Draw ysmGlow bones in a translucent-emissive pass so a glow texture's soft alpha edges survive instead of being flattened by the cutout threshold. DEFAULT ON; turn off to fall back to the plain cutout look.");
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
        builder.pop();
        builder.push("Integration");
        SOPHISTICATEDBACKPACK = builder.define("SophisticatedBackpack", true);
        PARCOOL = builder.define("Parcool", true);
        builder.pop();
        builder.push("ExperimentalTesting");
        builder.comment("Per-frame animation profiler for diagnosing animation stutter. Default off.");
        ANIMATION_FRAME_PROFILER = builder.define("AnimationFrameProfiler", false);
        builder.comment("Verbose per-evaluation [SM-ANIM] debug log. Very noisy, default off.");
        ANIMATION_DEBUG_LOG = builder.define("AnimationDebugLog", false);
        builder.comment("Skip the body of clips that only drive bones the skeleton does not define and whose Molang variables nothing else reads. Such clips cannot move anything, but a pack may still pay for them every step (Linnea re-runs 1.2 MB of ribbon physics per tick for a hair chain its geometry dropped). Timing and loop stay untouched. Client-side only.");
        NEUTRALIZE_INERT_ANIMATION_CLIPS = builder.define("NeutralizeInertAnimationClips", true);
        builder.comment("Fill a standard action the pack left empty (idle/walk/run/jump/sneak/sit/swim/fly/climb) with an engine-generated clip driven by this pack's own skeleton and gated on the entity state, instead of borrowing the default model's clip. Amplitude follows query.ground_speed / query.vertical_speed, so a pack that plays one of these names as its rest state still stands still. Client-side only.");
        ENGINE_BASIC_ACTION_FALLBACK = builder.define("EngineBasicActionFallback", true);
        builder.comment("Print [FP-COMPAT] first-person arm render decisions (FP-COMPAT-PUNCHY-001). Logs on state change plus a 5s heartbeat. Client-side only.");
        FIRST_PERSON_RENDER_DIAGNOSTICS = builder.define("FirstPersonRenderDiagnostics", false);
        builder.comment("Render Sparkle Morpher's custom first-person arm inside Punchy!'s animated arm pass (Punchy 2.8g only). Default off; any failure or unsupported Punchy version leaves Punchy's own arm untouched. Client-side only.");
        FIRST_PERSON_PUNCHY_ARM_BRIDGE = builder.define("FirstPersonPunchyArmBridge", false);
        builder.comment("Allow panel-state writeback in the developer group. Default off; enabling it lets a model author reproduce a captured panel state. Client-side only.");
        DEVELOPER_STATE_WRITEBACK = builder.define("DeveloperStateWriteback", false);
        builder.comment("Print [SM-ROULETTE] diagnostics for animation roulette clicks, server resolution, and client playback resolution. Default off.");
        ANIMATION_ROULETTE_DEBUG_LOG = builder.define("AnimationRouletteDebugLog", false);
        builder.comment("Print [SM-INPUT] diagnostics for attack/use mouse clicks, key state, vanilla swing/use state, and local animation pulses.");
        INPUT_STATE_DEBUG_LOG = builder.define("InputStateDebugLog", false);
        builder.comment("Warn when the same entity is fully evaluated more than once in a single render frame.");
        WARN_REPEATED_ANIMATION_EVALUATION = builder.define("WarnRepeatedAnimationEvaluation", true);
        builder.comment("Reduce animation update rates for distant entities. Disabled by default for smoother animation.");
        ANIMATION_DISTANCE_LOD = builder.define("AnimationDistanceLod", false);
        builder.comment("Cap the 60Hz animation steps one render frame may execute (2 steps = a 30 Hz floor) and drop the rest of that frame's catch-up instead of carrying it to the next frame. Disabled by default: the default behaviour is the unchanged full catch-up.");
        ANIMATION_STEP_BUDGET = builder.define("AnimationStepBudget", true);
        builder.comment("Timeline-script instructions one clip may run per 60Hz step. DEFAULT 0 = off: many YSM packs compute the whole visible pose inside that per-step script (v.mhair_*/bone_rot_*), so spending it over several steps makes the model look frozen even though the frame gets cheaper. Raise it (e.g. 4000) only for packs whose script is pure physics, to trade motion rate for frame time.");
        ANIMATION_TIMELINE_BUDGET = builder.defineInRange("AnimationTimelineBudget", 0, 0, 2000000);
        builder.comment("Action engine selection mode: NEW (2.4.0 semantic ActionStateMachine, default), SHADOW (dual-run diff recording), or LEGACY (escape hatch to legacy predicate stack).");
        ACTION_ENGINE_MODE = builder.defineEnum("ActionEngineMode", ActionEngineMode.NEW);
        builder.comment("Use the incubating Java Vector API for part of the Java fallback renderer. Experimental, default off, and requires launching with --add-modules jdk.incubator.vector.");
        EXPERIMENTAL_JAVA_VECTOR_RENDERER = builder.define("ExperimentalJavaVectorRenderer", false);
        builder.comment("Verbose resource station network/probe logging. Default off.");
        RESOURCE_STATION_MONITOR_LOG = builder.define("ResourceStationMonitorLog", false);
        builder.comment("Verbose client/server online model sync diagnostics. Default off.");
        NETWORK_ONLINE_DEBUG_LOG = builder.define("NetworkOnlineDebugLog", false);
        builder.comment("Model memory profiler for read/decrypt/parse/texture/GPU/LRU checkpoints. Default off.");
        MODEL_MEMORY_PROFILER = builder.define("ModelMemoryProfiler", false);
        builder.comment("Print [SM][Perf] timing logs for model import, upload, and reload checkpoints. Default off.");
        MODEL_IMPORT_PERFORMANCE_LOG = builder.define("ModelImportPerformanceLog", false);
        builder.comment("Maximum decoded audio cache bytes across all client models. 0 disables decoded audio caching.");
        AUDIO_CACHE_MAX_BYTES = builder.defineInRange("AudioCacheMaxBytes", 64 * 1024 * 1024, 0, 512 * 1024 * 1024);
       builder.comment("Maximum models whose GPU/native render caches stay resident. 0 disables LRU trimming.");
        MAX_CACHED_GPU_MODELS = builder.defineInRange("MaxCachedGpuModels", 24, 0, 512);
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
        builder.comment("Minimum idle time before GPU/native render caches can be trimmed.");
        UNUSED_MODEL_TTL_SECONDS = builder.defineInRange("UnusedModelTtlSeconds", 300, 30, 86400);
        builder.pop();
    }
}
