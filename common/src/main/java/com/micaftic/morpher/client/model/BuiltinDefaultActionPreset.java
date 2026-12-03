package com.micaftic.morpher.client.model;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.resource.bundle.AnimationMapper;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.action.ActionBindingTable;
import dev.spm.core.api.action.ActionCatalog;
import dev.spm.core.api.action.ActionDescriptor;
import dev.spm.core.api.action.ActionId;
import dev.spm.core.api.action.ActionPerspective;
import dev.spm.core.api.action.EngineActionLibrary;
import dev.spm.core.api.action.ModelClipInventory;
import dev.spm.core.api.action.YsmBinder;
import it.unimi.dsi.fastutil.objects.Object2ReferenceLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMaps;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Shared YSM actions own their resources independently of any bundled model. */
public final class BuiltinDefaultActionPreset {

    private static final String BASE_PATH = "/assets/sparkle_morpher/action_presets/ysm/animations/";
    private static final Map<String, String> PLAYER_ANIMATION_FILES = createPlayerAnimationFiles();

    private static volatile Map<String, AnimationClipSet> playerAnimations;
    private static volatile Map<ActionId, ClipSpec> cachedMainActionsById;
    private static volatile Map<ActionId, ClipSpec> cachedArmActionsById;
    private static volatile EngineActionLibrary cachedEngineLibrary;

    private BuiltinDefaultActionPreset() {
    }

    public static Map<String, AnimationClipSet> playerAnimations() {
        Map<String, AnimationClipSet> cached = playerAnimations;
        if (cached == null) {
            synchronized (BuiltinDefaultActionPreset.class) {
                cached = playerAnimations;
                if (cached == null) {
                    cached = loadPlayerAnimations();
                    playerAnimations = cached;
                }
            }
        }
        return cached;
    }

    public static Object2ReferenceMap<String, ClipSpec> mainAnimations() {
        Object2ReferenceLinkedOpenHashMap<String, ClipSpec> animations = new Object2ReferenceLinkedOpenHashMap<>();
        for (Map.Entry<String, AnimationClipSet> entry : playerAnimations().entrySet()) {
            if (!"fp_arm".equals(entry.getKey())) {
                animations.putAll(entry.getValue().getAnimations());
            }
        }
        return Object2ReferenceMaps.unmodifiable(animations);
    }

    public static Object2ReferenceMap<String, ClipSpec> armAnimations() {
        AnimationClipSet armFile = playerAnimations().get("fp_arm");
        if (armFile == null) {
            return Object2ReferenceMaps.emptyMap();
        }
        return Object2ReferenceMaps.unmodifiable(new Object2ReferenceLinkedOpenHashMap<>(armFile.getAnimations()));
    }

    /** 2.4.0 语义动作映射：YSM 内置主动作预设按 {@link ActionId} 索引（含 {@code extraN -> emote_slot:N}）。 */
    public static Map<ActionId, ClipSpec> mainActionsById() {
        Map<ActionId, ClipSpec> cached = cachedMainActionsById;
        if (cached == null) {
            synchronized (BuiltinDefaultActionPreset.class) {
                cached = cachedMainActionsById;
                if (cached == null) {
                    ensureActionIndexLoaded();
                    cached = cachedMainActionsById;
                }
            }
        }
        return cached;
    }

    /** 2.4.0 语义动作映射：YSM 内置第一人称手臂预设按 {@link ActionId} 索引。 */
    public static Map<ActionId, ClipSpec> armActionsById() {
        Map<ActionId, ClipSpec> cached = cachedArmActionsById;
        if (cached == null) {
            synchronized (BuiltinDefaultActionPreset.class) {
                cached = cachedArmActionsById;
                if (cached == null) {
                    ensureActionIndexLoaded();
                    cached = cachedArmActionsById;
                }
            }
        }
        return cached;
    }

    /** 2.4.0 内核 {@link EngineActionLibrary} 适配视图，供 {@code ActionResolver} 二级回落使用。 */
    public static EngineActionLibrary engineActionLibrary() {
        EngineActionLibrary cached = cachedEngineLibrary;
        if (cached == null) {
            synchronized (BuiltinDefaultActionPreset.class) {
                cached = cachedEngineLibrary;
                if (cached == null) {
                    ensureActionIndexLoaded();
                    cached = cachedEngineLibrary;
                }
            }
        }
        return cached;
    }

    private static void ensureActionIndexLoaded() {
        Object2ReferenceMap<String, ClipSpec> main = mainAnimations();
        Object2ReferenceMap<String, ClipSpec> arm = armAnimations();
        ActionCatalog catalog = ActionCatalog.defaultCatalog();

        LinkedHashMap<ActionId, String> explicitTp = new LinkedHashMap<>();
        if (main.containsKey("hold_mainhand$minecraft:mace")) {
            explicitTp.put(ActionId.of("action.item_hold:mace"), "hold_mainhand$minecraft:mace");
        }
        if (main.containsKey("swing$minecraft:mace")) {
            explicitTp.put(ActionId.of("action.item_swing:mace"), "swing$minecraft:mace");
        }
        // YSM 历史命名口径：三叉戟使用 :spear、举盾使用 use_mainhand:shield。
        if (!main.containsKey("hold_mainhand:trident") && main.containsKey("hold_mainhand:spear")) {
            explicitTp.put(ActionId.of("action.item_hold:trident"), "hold_mainhand:spear");
        }
        if (!main.containsKey("use_mainhand:trident") && main.containsKey("use_mainhand:spear")) {
            explicitTp.put(ActionId.of("action.item_use:trident"), "use_mainhand:spear");
        }
        if (!main.containsKey("swing:trident") && main.containsKey("swing:spear")) {
            explicitTp.put(ActionId.of("action.item_swing:trident"), "swing:spear");
        }
        if (!main.containsKey("use_mainhand:block") && main.containsKey("use_mainhand:shield")) {
            explicitTp.put(ActionId.of("action.item_use:block"), "use_mainhand:shield");
        }
        if (main.containsKey("hold_mainhand:lance")) {
            explicitTp.put(ActionId.of("action.lance_hold"), "hold_mainhand:lance");
            explicitTp.put(ActionId.of("action.lance_ride_hold"), "hold_mainhand:lance");
        }
        if (main.containsKey("use_mainhand:lance")) {
            explicitTp.put(ActionId.of("action.lance_charge"), "use_mainhand:lance");
            explicitTp.put(ActionId.of("action.lance_ride_charge"), "use_mainhand:lance");
            explicitTp.put(ActionId.of("action.lance_fall_flying_charge"), "use_mainhand:lance");
        }
        if (main.containsKey("swing:lance")) {
            explicitTp.put(ActionId.of("action.lance_thrust"), "swing:lance");
            explicitTp.put(ActionId.of("action.lance_jab"), "swing:lance");
            explicitTp.put(ActionId.of("action.lance_lunge"), "swing:lance");
        }
        if (main.containsKey("extra0")) {
            explicitTp.put(ActionId.of("action.wave"), "extra0");
        }

        LinkedHashMap<ActionId, String> explicitFp = new LinkedHashMap<>();
        for (int i = 0; i < 8; i++) {
            String clip = "parallel" + i;
            if (arm.containsKey(clip)) {
                explicitFp.put(ActionId.of("action.parallel_slot:" + i), clip);
            }
        }

        ActionBindingTable bound = YsmBinder.INSTANCE.bind(
                catalog,
                ModelClipInventory.of(main.keySet(), arm.keySet()),
                explicitTp,
                explicitFp);

        LinkedHashMap<ActionId, ClipSpec> mainById = new LinkedHashMap<>();
        LinkedHashMap<ActionId, ClipSpec> armById = new LinkedHashMap<>();
        EngineActionLibrary.Builder libBuilder = EngineActionLibrary.builder();

        for (ActionDescriptor descriptor : catalog.descriptors()) {
            ActionId id = descriptor.id();
            bound.resolveClip(id, ActionPerspective.THIRD_PERSON).ifPresent(clipName -> {
                ClipSpec spec = main.get(clipName);
                if (spec != null) {
                    mainById.put(id, spec);
                    libBuilder.thirdPerson(id, clipName);
                }
            });
            bound.resolveClip(id, ActionPerspective.FIRST_PERSON).ifPresent(clipName -> {
                ClipSpec spec = arm.get(clipName);
                if (spec != null) {
                    armById.put(id, spec);
                    libBuilder.firstPerson(id, clipName);
                }
            });
        }

        cachedMainActionsById = Collections.unmodifiableMap(mainById);
        cachedArmActionsById = Collections.unmodifiableMap(armById);
        cachedEngineLibrary = libBuilder.build();
    }

    private static Map<String, AnimationClipSet> loadPlayerAnimations() {
        LinkedHashMap<String, AnimationClipSet> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : PLAYER_ANIMATION_FILES.entrySet()) {
            byte[] data = readResource(BASE_PATH + entry.getValue());
            if (data == null) {
                YesSteveModel.LOGGER.warn("[SM] Missing builtin default action preset file {}", entry.getValue());
                continue;
            }
            try {
                RawYsmModel.RawAnimationFile rawFile = com.micaftic.morpher.resource.YsmAnimationParsing.parseAnimationFile(data);
                Map<String, ClipSpec> animations = AnimationMapper.buildAnimations(rawFile, false);
                animations.values().forEach(animation -> {
                    if (animation.sourceKey() == null) {
                        animation.setSourceKey(entry.getKey());
                    }
                });
                result.put(entry.getKey(), new AnimationClipSet(animations));
            } catch (Exception e) {
                YesSteveModel.LOGGER.warn("[SM] Failed to load builtin default action preset file {}", entry.getValue(), e);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, String> createPlayerAnimationFiles() {
        LinkedHashMap<String, String> files = new LinkedHashMap<>();
        files.put("main", "main.animation.json");
        files.put("arm", "arm.animation.json");
        files.put("extra", "extra.animation.json");
        files.put("tac", "tac.animation.json");
        files.put("carryon", "carryon.animation.json");
        files.put("parcool", "parcool.animation.json");
        files.put("swem", "swem.animation.json");
        files.put("slashblade", "slashblade.animation.json");
        files.put("tlm", "tlm.animation.json");
        files.put("immersive_melodies", "im.animation.json");
        files.put("irons_spell_books", "iss.animation.json");
        files.put("fp_arm", "fp.arm.animation.json");
        return Collections.unmodifiableMap(files);
    }

    private static byte[] readResource(String path) {
        try (InputStream in = BuiltinDefaultActionPreset.class.getResourceAsStream(path)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            YesSteveModel.LOGGER.warn("[SM] Failed to read builtin default action preset resource {}", path, e);
            return null;
        }
    }
}
