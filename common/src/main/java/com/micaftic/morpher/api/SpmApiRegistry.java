package com.micaftic.morpher.api;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.client.render.ModelScenePose;
import dev.spm.core.scene.MolangValue;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleUnaryOperator;

/**
 * Backing state of {@link SpmApi}. Host-internal: extensions go through {@code SpmApi}, the mod itself calls
 * {@link #registerMolangBindings}, {@link #claimsArm} and {@link #applyArmPose}.
 */
public final class SpmApiRegistry {

    private static final int API_VERSION = SpmApi.API_VERSION;

    private static final List<SpmExtension> EXTENSIONS = new CopyOnWriteArrayList<>();
    private static final List<FirstPersonArmProvider> ARM_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final List<ModelLifecycleListener> MODEL_LISTENERS = new CopyOnWriteArrayList<>();
    private static final Map<String, DoubleSupplier> VARIABLES = Collections.synchronizedMap(new LinkedHashMap<>());
    private static final Map<String, DoubleUnaryOperator> FUNCTIONS = Collections.synchronizedMap(new LinkedHashMap<>());
    private static final Set<FirstPersonArmProvider> DISABLED_PROVIDERS = ConcurrentHashMap.newKeySet();

    private static volatile String modVersion = "unknown";

    private SpmApiRegistry() {
    }

    /** Called once by each loader's client initialiser. */
    public static void installModVersion(@Nullable String version) {
        if (version != null && !version.isBlank()) {
            modVersion = version;
        }
    }

    public static int apiVersion() {
        return API_VERSION;
    }

    public static String modVersion() {
        return modVersion;
    }

    // ------------------------------------------------------------------ registration

    public static void registerExtension(SpmExtension extension) {
        if (extension == null || extension.id() == null || extension.id().isBlank()) {
            return;
        }
        for (SpmExtension existing : EXTENSIONS) {
            if (existing.id().equalsIgnoreCase(extension.id())) {
                return;
            }
        }
        EXTENSIONS.add(extension);
        YesSteveModel.LOGGER.info("[SM-API] extension registered: {} {} (api {})",
                extension.id(), extension.version(), extension.requiredApiVersion());
    }

    public static void registerArmProvider(FirstPersonArmProvider provider) {
        if (provider == null || provider.id() == null || provider.id().isBlank()) {
            return;
        }
        for (FirstPersonArmProvider existing : ARM_PROVIDERS) {
            if (existing.id().equalsIgnoreCase(provider.id())) {
                return;
            }
        }
        ARM_PROVIDERS.add(provider);
        YesSteveModel.LOGGER.info("[SM-API] first-person arm provider registered: {}", provider.id());
    }

    public static void registerMolangVariable(String qualifiedName, DoubleSupplier sampler) {
        String key = normalize(qualifiedName);
        if (key == null || sampler == null) {
            return;
        }
        VARIABLES.put(key, sampler);
    }

    public static void registerMolangFunction(String qualifiedName, DoubleUnaryOperator function) {
        String key = normalize(qualifiedName);
        if (key == null || function == null) {
            return;
        }
        FUNCTIONS.put(key, function);
    }

    public static void addModelListener(ModelLifecycleListener listener) {
        if (listener != null) {
            MODEL_LISTENERS.add(listener);
        }
    }

    private static String normalize(String qualifiedName) {
        if (qualifiedName == null) {
            return null;
        }
        String trimmed = qualifiedName.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty() || trimmed.indexOf('.') < 0) {
            YesSteveModel.LOGGER.warn("[SM-API] ignoring extension molang name '{}': expected '<owner>.<name>'", qualifiedName);
            return null;
        }
        return trimmed;
    }

    // ------------------------------------------------------------------ host wiring

    /**
     * Publishes every registered extension variable/function into the Molang binding table under
     * {@code ext.<owner>.<name>}. Called once when the host builds its bindings.
     */
    public static void registerMolangBindings(HostMolangSink sink) {
        if (sink == null) {
            return;
        }
        Map<String, DoubleSupplier> variables;
        synchronized (VARIABLES) {
            variables = new LinkedHashMap<>(VARIABLES);
        }
        for (Map.Entry<String, DoubleSupplier> entry : variables.entrySet()) {
            String key = entry.getKey();
            DoubleSupplier sampler = entry.getValue();
            sink.var(key, event -> {
                try {
                    double value = sampler.getAsDouble();
                    return Double.isFinite(value) ? MolangValue.number(value) : MolangValue.missing();
                } catch (RuntimeException e) {
                    logOnce(key, e);
                    return MolangValue.missing();
                }
            });
        }
        Map<String, DoubleUnaryOperator> functions;
        synchronized (FUNCTIONS) {
            functions = new LinkedHashMap<>(FUNCTIONS);
        }
        for (Map.Entry<String, DoubleUnaryOperator> entry : functions.entrySet()) {
            String key = entry.getKey();
            DoubleUnaryOperator function = entry.getValue();
            sink.function(key, (event, args) -> {
                try {
                    double argument = args.isEmpty() ? 0.0 : args.get(0).number();
                    double value = function.applyAsDouble(argument);
                    return Double.isFinite(value) ? MolangValue.number(value) : MolangValue.missing();
                } catch (RuntimeException e) {
                    logOnce(key, e);
                    return MolangValue.missing();
                }
            });
        }
        if (!variables.isEmpty() || !functions.isEmpty()) {
            YesSteveModel.LOGGER.info("[SM-API] published {} extension variables and {} functions under ext.*",
                    variables.size(), functions.size());
        }
    }

    private static final Set<String> LOGGED_FAILURES = ConcurrentHashMap.newKeySet();

    private static void logOnce(String key, Throwable error) {
        if (LOGGED_FAILURES.add(key)) {
            YesSteveModel.LOGGER.warn("[SM-API] extension value '{}' failed; further failures are silent", key, error);
        }
    }

    /** True when at least one first-person arm provider is registered. */
    public static boolean hasArmProviders() {
        return !ARM_PROVIDERS.isEmpty();
    }

    /** True when a provider claims the first-person arm for this frame. */
    public static boolean claimsArm(FirstPersonArmContext context) {
        for (FirstPersonArmProvider provider : ARM_PROVIDERS) {
            if (DISABLED_PROVIDERS.contains(provider)) {
                continue;
            }
            try {
                if (provider.claimsArm(context)) {
                    return true;
                }
            } catch (RuntimeException e) {
                DISABLED_PROVIDERS.add(provider);
                YesSteveModel.LOGGER.error("[SM-API] arm provider '{}' failed in claimsArm; disabled for this session",
                        provider.id(), e);
            }
        }
        return false;
    }

    /** Applies every non-claiming provider's pose deltas onto the submitted arm pose. */
    public static void applyArmPose(FirstPersonArmContext context, @Nullable ModelScenePose pose, float[] boneParams) {
        if (ARM_PROVIDERS.isEmpty() || pose == null || boneParams == null) {
            return;
        }
        MutableArmPose mutable = new MutableArmPose(pose, boneParams);
        for (FirstPersonArmProvider provider : ARM_PROVIDERS) {
            if (DISABLED_PROVIDERS.contains(provider)) {
                continue;
            }
            try {
                provider.applyPose(context, mutable);
            } catch (RuntimeException e) {
                DISABLED_PROVIDERS.add(provider);
                YesSteveModel.LOGGER.error("[SM-API] arm provider '{}' failed in applyPose; disabled for this session",
                        provider.id(), e);
            }
        }
    }

    public static void fireModelInstalled(Player player, String modelId) {
        for (ModelLifecycleListener listener : MODEL_LISTENERS) {
            try {
                listener.onModelInstalled(player, modelId);
            } catch (RuntimeException e) {
                YesSteveModel.LOGGER.warn("[SM-API] model listener failed in onModelInstalled", e);
            }
        }
    }

    public static void fireModelCleared(Player player) {
        for (ModelLifecycleListener listener : MODEL_LISTENERS) {
            try {
                listener.onModelCleared(player);
            } catch (RuntimeException e) {
                YesSteveModel.LOGGER.warn("[SM-API] model listener failed in onModelCleared", e);
            }
        }
    }

    // ------------------------------------------------------------------ introspection

    public static List<String> describe() {
        List<String> lines = new ArrayList<>();
        lines.add("api=" + API_VERSION + " spm=" + modVersion
                + " extensions=" + EXTENSIONS.size()
                + " armProviders=" + ARM_PROVIDERS.size()
                + " listeners=" + MODEL_LISTENERS.size());
        for (SpmExtension extension : EXTENSIONS) {
            lines.add("  ext " + extension.id() + " " + extension.version()
                    + " (needs api " + extension.requiredApiVersion() + ")");
        }
        for (FirstPersonArmProvider provider : ARM_PROVIDERS) {
            lines.add("  arm " + provider.id() + (DISABLED_PROVIDERS.contains(provider) ? " [disabled]" : ""));
        }
        synchronized (VARIABLES) {
            for (String name : VARIABLES.keySet()) {
                lines.add("  var ext." + name);
            }
        }
        synchronized (FUNCTIONS) {
            for (String name : FUNCTIONS.keySet()) {
                lines.add("  fn ext." + name + "(x)");
            }
        }
        return lines;
    }

    /** Count of extension-provided Molang entries, for the compact {@code /spm status} line. */
    public static int molangEntryCount() {
        synchronized (VARIABLES) {
            synchronized (FUNCTIONS) {
                return VARIABLES.size() + FUNCTIONS.size();
            }
        }
    }

    public static List<SpmExtension> extensions() {
        return List.copyOf(EXTENSIONS);
    }
}
