package com.micaftic.morpher.client.action;

import com.micaftic.morpher.client.action.binding.ModelBindingCompiler;
import com.micaftic.morpher.client.animation.ControllerActionResolver;
import com.micaftic.morpher.client.animation.PlayerActionSnapshot;
import com.micaftic.morpher.client.animation.PlayerActionState;
import com.micaftic.morpher.client.animation.RidingAnimationPlan;
import com.micaftic.morpher.client.model.BuiltinBbmodelActionPreset;
import com.micaftic.morpher.client.model.BuiltinDefaultActionPreset;
import com.micaftic.morpher.client.model.ModelSourceFormat;
import com.micaftic.morpher.core.api.item.WeaponKind;
import dev.spm.core.api.action.ActionChannel;
import dev.spm.core.api.action.ActionFormatKind;
import dev.spm.core.api.action.ActionId;
import dev.spm.core.api.action.ActionPerspective;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 2.4.0 Gate 2: Exhaustive LEGACY vs NEW action-selection parity test & SHADOW diff convergence lock.
 *
 * <p>Evaluates the corpus in §4.3 order (first {@code LOCOMOTION}/{@code BODY_POSE} + {@code ITEM_*},
 * then {@code EMOTE} + {@code COMPAT}) across YSM, BBMODEL, and FIGURA models. Every discrepancy
 * between LEGACY and NEW is recorded via {@link ActionShadowRecorder} and checked against the
 * closed {@link #ACCEPTED_DIFFS} registry (synchronized with {@code docs/2026-12-03/SHADOW_ACTION_DIFF.md}).
 * Any unregistered discrepancy immediately fails the test.</p>
 */
class LegacyNewParityTest {

    private record DiffSignature(String modelId, String actionId, String legacyClip, String newClip) {
    }

    /**
     * Closed registry of intentionally accepted LEGACY -> NEW differences.
     * Every entry MUST have a matching {@code accepted} row in {@code docs/2026-12-03/SHADOW_ACTION_DIFF.md}.
     */
    private static final Map<DiffSignature, String> ACCEPTED_DIFFS = Map.ofEntries(
            Map.entry(
                    new DiffSignature("bbmodel_zero_anim", "action.item_swing:empty", "swing_hand", "attack_empty"),
                    "LEGACY Checked swing_hand before attack_empty making attack_empty unreachable; NEW plays dedicated attack_empty clip."),
            Map.entry(
                    new DiffSignature("bbmodel_zero_anim:fp", "action.item_swing:empty", "swing_hand", "attack_empty"),
                    "First-person empty-hand swing now selects dedicated attack_empty clip instead of generic swing_hand."),
            Map.entry(
                    new DiffSignature("figura_avatar", "action.item_swing:empty", "swing_hand", "attack_empty"),
                    "Figura uses bbmodel engine library; empty-hand swing selects dedicated attack_empty clip."),
            Map.entry(
                    new DiffSignature("figura_avatar:fp", "action.item_swing:empty", "swing_hand", "attack_empty"),
                    "First-person Figura empty-hand swing selects dedicated attack_empty clip."),
            Map.entry(
                    new DiffSignature("bbmodel_zero_anim", "action.wave", "<none>", "extra0"),
                    "Semantic emote decoupling: LEGACY had no semantic ActionId for emotes; NEW resolves action.wave -> extra0."),
            Map.entry(
                    new DiffSignature("bbmodel_zero_anim", "action.sit_emote", "<none>", "extra1"),
                    "Semantic emote decoupling: NEW resolves action.sit_emote -> extra1."),
            Map.entry(
                    new DiffSignature("bbmodel_zero_anim", "action.cheer", "<none>", "extra2"),
                    "Semantic emote decoupling: NEW resolves action.cheer -> extra2."),
            Map.entry(
                    new DiffSignature("bbmodel_zero_anim", "action.point", "<none>", "extra3"),
                    "Semantic emote decoupling: NEW resolves action.point -> extra3."),
            Map.entry(
                    new DiffSignature("figura_avatar", "action.wave", "<none>", "extra0"),
                    "Semantic emote decoupling on Figura via engine library."),
            Map.entry(
                    new DiffSignature("ysm_default", "action.wave", "<none>", "extra0"),
                    "Semantic emote action.wave resolves via YSM engine library to extra0 while action.emote_slot:N keeps 1:1 parity.")
    );

    @Test
    void fullCorpusParityHasZeroUnregisteredDifferences() {
        ActionShadowRecorder recorder = new ActionShadowRecorder();

        // Phase 1 (§4.3): LOCOMOTION + BODY_POSE + ITEM_* (replacement channels)
        verifyLocomotionAndRidingCorpus(recorder, "ysm_default", ModelSourceFormat.YSM_NATIVE);
        verifyLocomotionAndRidingCorpus(recorder, "bbmodel_zero_anim", ModelSourceFormat.BBMODEL);
        verifyLocomotionAndRidingCorpus(recorder, "figura_avatar", ModelSourceFormat.FIGURA_BBMODEL);

        verifyItemCorpus(recorder, "ysm_default", ModelSourceFormat.YSM_NATIVE);
        verifyItemCorpus(recorder, "bbmodel_zero_anim", ModelSourceFormat.BBMODEL);
        verifyItemCorpus(recorder, "figura_avatar", ModelSourceFormat.FIGURA_BBMODEL);

        // Phase 2 (§4.3): EMOTE + COMPAT (additive / overlay channels)
        verifyEmoteCorpus(recorder, "ysm_default", ModelSourceFormat.YSM_NATIVE);
        verifyEmoteCorpus(recorder, "bbmodel_zero_anim", ModelSourceFormat.BBMODEL);
        verifyEmoteCorpus(recorder, "figura_avatar", ModelSourceFormat.FIGURA_BBMODEL);

        // Verify every recorded diff is registered in ACCEPTED_DIFFS (no unregistered drift!)
        List<String> unregistered = new ArrayList<>();
        Set<DiffSignature> observed = new LinkedHashSet<>();
        for (ActionShadowRecorder.DiffEntry entry : recorder.entries()) {
            DiffSignature sig = new DiffSignature(
                    entry.modelId(),
                    entry.actionId() == null ? "-" : entry.actionId().key(),
                    entry.legacyClip(),
                    entry.newClip());
            observed.add(sig);
            if (!ACCEPTED_DIFFS.containsKey(sig)) {
                unregistered.add(sig.toString());
            }
        }
        assertTrue(unregistered.isEmpty(),
                "Unregistered LEGACY vs NEW differences detected (must be fixed or formally accepted): " + unregistered);

        // Also ensure ACCEPTED_DIFFS has no stale entries that no longer occur
        List<String> stale = new ArrayList<>();
        for (DiffSignature expected : ACCEPTED_DIFFS.keySet()) {
            if (!observed.contains(expected)) {
                stale.add(expected.toString());
            }
        }
        assertTrue(stale.isEmpty(),
                "Stale entries in ACCEPTED_DIFFS (diff no longer occurs): " + stale);
    }

    private static void verifyLocomotionAndRidingCorpus(
            ActionShadowRecorder recorder,
            String modelId,
            ModelSourceFormat format) {
        ModelBindingCompiler.CompiledModelActions compiled = compileCorpusModel(modelId, format);
        Set<String> availableMain = availableMainClips(format);

        Map<PlayerActionSnapshot, RidingAnimationPlan.Kind> snapshots = new LinkedHashMap<>();
        snapshots.put(PlayerActionSnapshot.builder().onGround(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().onGround(true).moving(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().onGround(true).sprinting(true).moving(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().moving(true).verticalSpeed(0.42f).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().flying(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().elytraFlying(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().swimming(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().inWater(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().onGround(true).crouching(true).moving(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().onGround(true).crouching(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().swimmingPose(true).moving(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().swimmingPose(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().onClimbable(true).verticalSpeed(0.5f).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().onClimbable(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().onClimbable(true).verticalSpeed(-0.5f).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().deadOrDying(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().riptide(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().sleeping(true).build(), null);
        snapshots.put(PlayerActionSnapshot.builder().attacked(true).build(), null);

        for (PlayerActionSnapshot snap : snapshots.keySet()) {
            PlayerActionState legacyState = ControllerActionResolver.resolveState(snap);
            String legacyClip = availableMain.contains(legacyState.animationName()) ? legacyState.animationName() : null;

            ActionStateMachine machine = new ActionStateMachine(
                    compiled.catalog(), compiled.bindingTable(), compiled.engineLibrary(), compiled.format());
            ActionContext ctx = ActionContext.builder()
                    .locomotionSnapshot(snap)
                    .formatKind(compiled.format())
                    .build();
            ActionFrame frame = machine.evaluate(ctx);
            ActionSelection sel = frame.thirdPerson().isEmpty() ? null : frame.thirdPerson().get(0);
            String newClip = sel == null ? null : sel.clipName();
            recorder.recordIfDifferent(
                    modelId,
                    sel != null ? sel.channel() : ActionChannel.LOCOMOTION,
                    sel != null ? sel.actionId() : legacyState.toActionId(),
                    legacyClip,
                    newClip);
        }

        // Riding kinds
        RidingAnimationPlan legacyRidingPlan = RidingAnimationPlan.analyze(
                name -> availableMain.contains(name)
                        ? (format == ModelSourceFormat.YSM_NATIVE
                                ? BuiltinDefaultActionPreset.mainAnimations().get(name)
                                : BuiltinBbmodelActionPreset.mainAnimations().get(name))
                        : null);
        PlayerActionSnapshot rideSnap = PlayerActionSnapshot.builder().riding(true).build();
        for (RidingAnimationPlan.Kind kind : RidingAnimationPlan.Kind.values()) {
            String legacyClip = legacyRidingPlan.selection(kind).animation();
            ActionStateMachine machine = new ActionStateMachine(
                    compiled.catalog(), compiled.bindingTable(), compiled.engineLibrary(), compiled.format());
            ActionContext ctx = ActionContext.builder()
                    .locomotionSnapshot(rideSnap)
                    .ridingKind(kind)
                    .formatKind(compiled.format())
                    .build();
            ActionSelection sel = machine.evaluate(ctx).firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.BODY_POSE)
                    .orElseThrow();
            recorder.recordIfDifferent(modelId, ActionChannel.BODY_POSE, sel.actionId(), legacyClip, sel.clipName());
        }
    }

    private static void verifyItemCorpus(
            ActionShadowRecorder recorder,
            String modelId,
            ModelSourceFormat format) {
        ModelBindingCompiler.CompiledModelActions compiled = compileCorpusModel(modelId, format);
        Set<String> mainClips = availableMainClips(format);
        Set<String> fpClips = availableArmClips(format);

        // Hold items
        List<ActionContext.ItemState> holdItems = List.of(
                ActionContext.ItemState.ofType("sword"),
                ActionContext.ItemState.ofType("axe"),
                ActionContext.ItemState.ofType("pickaxe"),
                ActionContext.ItemState.ofType("shovel"),
                ActionContext.ItemState.ofType("hoe"),
                ActionContext.ItemState.ofType("bow"),
                ActionContext.ItemState.ofType("crossbow"),
                ActionContext.ItemState.ofType("shield"),
                ActionContext.ItemState.ofWeapon(WeaponKind.TRIDENT, "spear", "trident", "spear"),
                ActionContext.ItemState.ofWeapon(WeaponKind.LANCE, "lance", "lance", "spear"),
                ActionContext.ItemState.ofWeapon(WeaponKind.MACE, "mace", "mace", "none")
        );
        for (ActionContext.ItemState item : holdItems) {
            String legacyClip = legacySelectHold(item, format, mainClips);
            ActionStateMachine machine = new ActionStateMachine(
                    compiled.catalog(), compiled.bindingTable(), compiled.engineLibrary(), compiled.format());
            ActionContext ctx = ActionContext.builder()
                    .mainHand(item)
                    .formatKind(compiled.format())
                    .build();
            ActionSelection sel = machine.evaluate(ctx)
                    .firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.ITEM_HOLD)
                    .orElse(null);
            recorder.recordIfDifferent(
                    modelId,
                    ActionChannel.ITEM_HOLD,
                    sel != null ? sel.actionId() : null,
                    legacyClip,
                    sel != null ? sel.clipName() : null);
        }

        // Use items
        List<ActionContext.ItemState> useItems = List.of(
                ActionContext.ItemState.ofWeapon(WeaponKind.NONE, "bow", "bow", "bow"),
                ActionContext.ItemState.ofWeapon(WeaponKind.NONE, "crossbow", "crossbow", "crossbow"),
                ActionContext.ItemState.ofWeapon(WeaponKind.NONE, "shield", "shield", "block"),
                ActionContext.ItemState.ofWeapon(WeaponKind.NONE, "", "", "eat"),
                ActionContext.ItemState.ofWeapon(WeaponKind.NONE, "", "", "drink"),
                ActionContext.ItemState.ofWeapon(WeaponKind.NONE, "", "", "spyglass"),
                ActionContext.ItemState.ofWeapon(WeaponKind.TRIDENT, "spear", "trident", "spear"),
                ActionContext.ItemState.ofWeapon(WeaponKind.LANCE, "lance", "lance", "spear")
        );
        for (ActionContext.ItemState item : useItems) {
            String legacyClip = legacySelectUse(item, format, mainClips);
            ActionStateMachine machine = new ActionStateMachine(
                    compiled.catalog(), compiled.bindingTable(), compiled.engineLibrary(), compiled.format());
            ActionContext ctx = ActionContext.builder()
                    .mainHand(item)
                    .usingItem(true)
                    .usedHand(ActionContext.Hand.MAIN)
                    .formatKind(compiled.format())
                    .build();
            ActionSelection sel = machine.evaluate(ctx)
                    .firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.ITEM_USE)
                    .orElse(null);
            recorder.recordIfDifferent(
                    modelId,
                    ActionChannel.ITEM_USE,
                    sel != null ? sel.actionId() : null,
                    legacyClip,
                    sel != null ? sel.clipName() : null);
        }

        // Swing items (including empty hand)
        List<ActionContext.ItemState> swingItems = List.of(
                ActionContext.ItemState.ofType("sword"),
                ActionContext.ItemState.ofWeapon(WeaponKind.TRIDENT, "spear", "trident", "spear"),
                ActionContext.ItemState.ofWeapon(WeaponKind.LANCE, "lance", "lance", "spear"),
                ActionContext.ItemState.ofWeapon(WeaponKind.MACE, "mace", "mace", "none"),
                ActionContext.ItemState.EMPTY
        );
        for (ActionContext.ItemState item : swingItems) {
            String legacyClip = legacySelectSwing(item, format, mainClips);
            ActionStateMachine machine = new ActionStateMachine(
                    compiled.catalog(), compiled.bindingTable(), compiled.engineLibrary(), compiled.format());
            ActionContext ctx = ActionContext.builder()
                    .mainHand(item)
                    .swinging(true)
                    .swingingHand(ActionContext.Hand.MAIN)
                    .formatKind(compiled.format())
                    .build();
            ActionSelection sel = machine.evaluate(ctx)
                    .firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.ITEM_SWING)
                    .orElse(null);
            recorder.recordIfDifferent(
                    modelId,
                    ActionChannel.ITEM_SWING,
                    sel != null ? sel.actionId() : null,
                    legacyClip,
                    sel != null ? sel.clipName() : null);

            // First-person weapon swing parity for imported models
            if (format != ModelSourceFormat.YSM_NATIVE) {
                String legacyFpClip = legacySelectSwing(item, format, fpClips);
                ActionSelection fpSel = machine.evaluate(ctx)
                        .firstForChannel(ActionPerspective.FIRST_PERSON, ActionChannel.ITEM_SWING)
                        .orElse(null);
                recorder.recordIfDifferent(
                        modelId + ":fp",
                        ActionChannel.FIRST_PERSON,
                        fpSel != null ? fpSel.actionId() : null,
                        legacyFpClip,
                        fpSel != null ? fpSel.clipName() : null);
            }
        }
    }

    private static void verifyEmoteCorpus(
            ActionShadowRecorder recorder,
            String modelId,
            ModelSourceFormat format) {
        ModelBindingCompiler.CompiledModelActions compiled = compileCorpusModel(modelId, format);
        if (format == ModelSourceFormat.YSM_NATIVE) {
            // YSM slot-numbered emotes: 1:1 parity between LEGACY extraN and NEW action.emote_slot:N
            for (int slot : new int[]{0, 1, 2, 3, 4, 5, 7, 9, 10, 11}) {
                ActionId id = ActionId.of("action.emote_slot:" + slot);
                String legacyClip = BuiltinDefaultActionPreset.mainAnimations().containsKey("extra" + slot)
                        ? "extra" + slot : null;
                ActionStateMachine machine = new ActionStateMachine(
                        compiled.catalog(), compiled.bindingTable(), compiled.engineLibrary(), compiled.format());
                ActionContext ctx = ActionContext.builder()
                        .requestedEmote(id)
                        .formatKind(ActionFormatKind.YSM)
                        .build();
                ActionSelection sel = machine.evaluate(ctx)
                        .firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.EMOTE)
                        .orElse(null);
                recorder.recordIfDifferent(modelId, ActionChannel.EMOTE, id, legacyClip, sel == null ? null : sel.clipName());
            }
            // Semantic wave emote on YSM (accepted addition)
            ActionId wave = ActionId.of("action.wave");
            ActionStateMachine machine = new ActionStateMachine(
                    compiled.catalog(), compiled.bindingTable(), compiled.engineLibrary(), compiled.format());
            ActionSelection sel = machine.evaluate(ActionContext.builder()
                            .requestedEmote(wave).formatKind(ActionFormatKind.YSM).build())
                    .firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.EMOTE)
                    .orElse(null);
            recorder.recordIfDifferent(modelId, ActionChannel.EMOTE, wave, null, sel == null ? null : sel.clipName());
        } else if (format == ModelSourceFormat.BBMODEL) {
            for (ActionId emoteId : List.of(
                    ActionId.of("action.wave"),
                    ActionId.of("action.sit_emote"),
                    ActionId.of("action.cheer"),
                    ActionId.of("action.point"))) {
                ActionStateMachine machine = new ActionStateMachine(
                        compiled.catalog(), compiled.bindingTable(), compiled.engineLibrary(), compiled.format());
                ActionSelection sel = machine.evaluate(ActionContext.builder()
                                .requestedEmote(emoteId).formatKind(ActionFormatKind.BBMODEL).build())
                        .firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.EMOTE)
                        .orElse(null);
                recorder.recordIfDifferent(modelId, ActionChannel.EMOTE, emoteId, null, sel == null ? null : sel.clipName());
            }
        } else {
            ActionId wave = ActionId.of("action.wave");
            ActionStateMachine machine = new ActionStateMachine(
                    compiled.catalog(), compiled.bindingTable(), compiled.engineLibrary(), compiled.format());
            ActionSelection sel = machine.evaluate(ActionContext.builder()
                            .requestedEmote(wave).formatKind(ActionFormatKind.FIGURA).build())
                    .firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.EMOTE)
                    .orElse(null);
            recorder.recordIfDifferent(modelId, ActionChannel.EMOTE, wave, null, sel == null ? null : sel.clipName());
        }
    }

    /** Reproduces LEGACY hold selection (MainHandHoldPredicate / ImportedWeaponAnimationPredicate). */
    private static String legacySelectHold(ActionContext.ItemState item, ModelSourceFormat format, Set<String> clips) {
        if (format == ModelSourceFormat.YSM_NATIVE) {
            if (item.weaponKind() == WeaponKind.MACE && clips.contains("hold_mainhand$minecraft:mace")) {
                return "hold_mainhand$minecraft:mace";
            }
            String candidate = "hold_mainhand:" + item.itemType();
            if (clips.contains(candidate)) {
                return candidate;
            }
            return clips.contains("hold_mainhand") ? "hold_mainhand" : null;
        }
        String candidate = "hold_mainhand:" + item.importedItemType();
        if (clips.contains(candidate)) {
            return candidate;
        }
        return clips.contains("hold_mainhand") ? "hold_mainhand" : null;
    }

    /** Reproduces LEGACY use selection (InteractionHandAnimationPredicate / ImportedWeaponAnimationPredicate). */
    private static String legacySelectUse(ActionContext.ItemState item, ModelSourceFormat format, Set<String> clips) {
        if (format == ModelSourceFormat.YSM_NATIVE) {
            if ("block".equals(item.useAnimationName()) && clips.contains("use_mainhand:shield")) {
                return "use_mainhand:shield";
            }
            if (item.weaponKind() == WeaponKind.LANCE && clips.contains("use_mainhand:lance")) {
                return "use_mainhand:lance";
            }
            if (item.weaponKind() == WeaponKind.TRIDENT && clips.contains("use_mainhand:spear")) {
                return "use_mainhand:spear";
            }
            String useCand = "use_mainhand:" + item.useAnimationName();
            if (clips.contains(useCand)) {
                return useCand;
            }
            return clips.contains("use_mainhand") ? "use_mainhand" : null;
        }
        String typeCand = "use_mainhand:" + item.importedItemType();
        if (!item.importedItemType().isEmpty() && clips.contains(typeCand)) {
            return typeCand;
        }
        String useCand = "use_mainhand:" + item.useAnimationName();
        if (clips.contains(useCand)) {
            return useCand;
        }
        return clips.contains("use_mainhand") ? "use_mainhand" : null;
    }

    /** Reproduces LEGACY swing selection (ItemHoldAnimationPredicate / ImportedWeaponAnimationPredicate). */
    private static String legacySelectSwing(ActionContext.ItemState item, ModelSourceFormat format, Set<String> clips) {
        if (!item.empty()) {
            if (format == ModelSourceFormat.YSM_NATIVE) {
                if (item.weaponKind() == WeaponKind.MACE && clips.contains("swing$minecraft:mace")) {
                    return "swing$minecraft:mace";
                }
                String cand = "swing:" + item.itemType();
                if (clips.contains(cand)) {
                    return cand;
                }
            } else {
                String cand = "swing:" + item.importedItemType();
                if (clips.contains(cand)) {
                    return cand;
                }
            }
        }
        if (clips.contains("swing_hand")) {
            return "swing_hand";
        }
        if (clips.contains("attack_empty")) {
            return "attack_empty";
        }
        return null;
    }

    private static ModelBindingCompiler.CompiledModelActions compileCorpusModel(String modelId, ModelSourceFormat format) {
        if (format == ModelSourceFormat.YSM_NATIVE) {
            return ModelBindingCompiler.compile(
                    modelId,
                    format,
                    BuiltinDefaultActionPreset.mainAnimations().keySet(),
                    BuiltinDefaultActionPreset.armAnimations().keySet());
        }
        return ModelBindingCompiler.compile(modelId, format, List.of(), List.of());
    }

    private static Set<String> availableMainClips(ModelSourceFormat format) {
        return format == ModelSourceFormat.YSM_NATIVE
                ? BuiltinDefaultActionPreset.mainAnimations().keySet()
                : BuiltinBbmodelActionPreset.mainAnimations().keySet();
    }

    private static Set<String> availableArmClips(ModelSourceFormat format) {
        return format == ModelSourceFormat.YSM_NATIVE
                ? BuiltinDefaultActionPreset.armAnimations().keySet()
                : BuiltinBbmodelActionPreset.armAnimations().keySet();
    }
}
