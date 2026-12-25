package com.micaftic.morpher.client.action.binding;

import com.micaftic.morpher.client.model.BuiltinBbmodelActionPreset;
import com.micaftic.morpher.client.model.BuiltinDefaultActionPreset;
import com.micaftic.morpher.client.model.ModelSourceFormat;
import dev.spm.core.api.action.ActionAvailabilityReport;
import dev.spm.core.api.action.ActionBindingTable;
import dev.spm.core.api.action.ActionCatalog;
import dev.spm.core.api.action.ActionFormatKind;
import dev.spm.core.api.action.ActionId;
import dev.spm.core.api.action.ActionPerspective;
import dev.spm.core.api.action.ActionResolver;
import dev.spm.core.api.action.EngineActionLibrary;
import dev.spm.core.api.action.FormatBinder;
import dev.spm.core.api.action.ModelClipInventory;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;

/**
 * Assembly-time compiler that turns a model's clip inventory, source format, and optional explicit
 * bindings into immutable {@code spm-core} 1.3.8 action metadata ({@link ActionBindingTable},
 * {@link EngineActionLibrary}, and {@link ActionAvailabilityReport}).
 */
public final class ModelBindingCompiler {

    public record CompiledModelActions(
            ActionCatalog catalog,
            ActionFormatKind format,
            ActionBindingTable bindingTable,
            EngineActionLibrary engineLibrary,
            ActionResolver resolver,
            ActionAvailabilityReport thirdPersonReport,
            ActionAvailabilityReport firstPersonReport) {
    }

    private ModelBindingCompiler() {
    }

    public static CompiledModelActions compile(
            @Nullable String modelId,
            @Nullable ModelSourceFormat sourceFormat,
            @Nullable Collection<String> thirdPersonClips,
            @Nullable Collection<String> firstPersonClips) {
        return compile(modelId, sourceFormat, thirdPersonClips, firstPersonClips, Map.of(), Map.of(), null);
    }

    public static CompiledModelActions compile(
            @Nullable String modelId,
            @Nullable ModelSourceFormat sourceFormat,
            @Nullable Collection<String> thirdPersonClips,
            @Nullable Collection<String> firstPersonClips,
            @Nullable Map<ActionId, String> explicitThirdPerson,
            @Nullable Map<ActionId, String> explicitFirstPerson,
            @Nullable EngineActionLibrary engineLibraryOverride) {
        ActionCatalog catalog = ActionCatalog.defaultCatalog();
        ActionFormatKind format = toActionFormatKind(sourceFormat);
        ModelClipInventory inventory = ModelClipInventory.of(thirdPersonClips, firstPersonClips);
        Map<ActionId, String> effectiveExplicitTp = buildEffectiveExplicitThirdPerson(
                format, inventory.thirdPersonClips(), explicitThirdPerson);
        FormatBinder binder = FormatBinder.forFormat(format);
        ActionBindingTable bindingTable = binder.bind(
                catalog,
                inventory,
                effectiveExplicitTp,
                explicitFirstPerson == null ? Map.of() : explicitFirstPerson);
        EngineActionLibrary engineLibrary = engineLibraryOverride != null
                ? engineLibraryOverride
                : defaultEngineLibraryFor(format);
        ActionResolver resolver = new ActionResolver(catalog, engineLibrary);
        String safeModelId = (modelId == null || modelId.isEmpty()) ? "unknown" : modelId;
        ActionAvailabilityReport thirdPersonReport = resolver.inspect(
                safeModelId, format, bindingTable, ActionPerspective.THIRD_PERSON);
        ActionAvailabilityReport firstPersonReport = resolver.inspect(
                safeModelId, format, bindingTable, ActionPerspective.FIRST_PERSON);
        return new CompiledModelActions(
                catalog,
                format,
                bindingTable,
                engineLibrary,
                resolver,
                thirdPersonReport,
                firstPersonReport);
    }

    public static ActionFormatKind toActionFormatKind(@Nullable ModelSourceFormat sourceFormat) {
        if (sourceFormat == null) {
            return ActionFormatKind.YSM;
        }
        return switch (sourceFormat) {
            case YSM_NATIVE, BUILTIN_SAMPLE, UNKNOWN -> ActionFormatKind.YSM;
            case BBMODEL, CPM_LEGACY, CPM_REMAKE -> ActionFormatKind.BBMODEL;
            case FIGURA_BBMODEL -> ActionFormatKind.FIGURA;
        };
    }

    public static EngineActionLibrary defaultEngineLibraryFor(ActionFormatKind format) {
        Objects.requireNonNull(format, "format");
        return switch (format) {
            case BBMODEL, FIGURA -> BuiltinBbmodelActionPreset.engineActionLibrary();
            case YSM -> BuiltinDefaultActionPreset.engineActionLibrary();
        };
    }

    /**
     * Supplements YSM model inventories with standard YSM legacy clip conventions (mace {@code $minecraft:mace},
     * trident {@code :spear}, shield {@code use_mainhand:shield}) so Tier-1 {@code MODEL} resolution binds
     * directly instead of falling through to {@code generic} regex matches. Caller-supplied explicit bindings
     * always take precedence.
     */
    private static Map<ActionId, String> buildEffectiveExplicitThirdPerson(
            ActionFormatKind format,
            java.util.Set<String> thirdPersonClips,
            @Nullable Map<ActionId, String> callerExplicit) {
        if (format != ActionFormatKind.YSM || thirdPersonClips.isEmpty()) {
            return callerExplicit == null ? Map.of() : callerExplicit;
        }
        java.util.LinkedHashMap<ActionId, String> merged = new java.util.LinkedHashMap<>();
        if (!thirdPersonClips.contains("hold_mainhand:mace") && thirdPersonClips.contains("hold_mainhand$minecraft:mace")) {
            merged.put(ActionId.of("action.item_hold:mace"), "hold_mainhand$minecraft:mace");
        }
        if (!thirdPersonClips.contains("swing:mace") && thirdPersonClips.contains("swing$minecraft:mace")) {
            merged.put(ActionId.of("action.item_swing:mace"), "swing$minecraft:mace");
        }
        if (!thirdPersonClips.contains("hold_mainhand:trident") && thirdPersonClips.contains("hold_mainhand:spear")) {
            merged.put(ActionId.of("action.item_hold:trident"), "hold_mainhand:spear");
        }
        if (!thirdPersonClips.contains("use_mainhand:trident") && thirdPersonClips.contains("use_mainhand:spear")) {
            merged.put(ActionId.of("action.item_use:trident"), "use_mainhand:spear");
        }
        if (!thirdPersonClips.contains("swing:trident") && thirdPersonClips.contains("swing:spear")) {
            merged.put(ActionId.of("action.item_swing:trident"), "swing:spear");
        }
        if (!thirdPersonClips.contains("use_mainhand:block") && thirdPersonClips.contains("use_mainhand:shield")) {
            merged.put(ActionId.of("action.item_use:block"), "use_mainhand:shield");
        }
        if (callerExplicit != null && !callerExplicit.isEmpty()) {
            merged.putAll(callerExplicit);
        }
        return merged;
    }
}
