package com.micaftic.morpher.client.action;

import com.micaftic.morpher.client.animation.PlayerActionState;
import com.micaftic.morpher.client.animation.RidingAnimationPlan;
import com.micaftic.morpher.core.api.item.WeaponKind;
import dev.spm.core.api.action.ActionBindingTable;
import dev.spm.core.api.action.ActionCatalog;
import dev.spm.core.api.action.ActionChannel;
import dev.spm.core.api.action.ActionDescriptor;
import dev.spm.core.api.action.ActionFormatKind;
import dev.spm.core.api.action.ActionId;
import dev.spm.core.api.action.ActionPerspective;
import dev.spm.core.api.action.ActionResolutionSource;
import dev.spm.core.api.action.ActionResolver;
import dev.spm.core.api.action.EngineActionLibrary;
import dev.spm.core.api.action.InterruptPolicy;
import dev.spm.core.api.action.ResolvedClipName;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Semantic multi-channel action state machine for Sparkle-Morpher 2.4.0.
 *
 * <p>Replaces ad-hoc per-format predicate chains with a single format-agnostic state machine over
 * {@code spm-core}'s {@link ActionCatalog}, {@link ActionBindingTable}, and {@link ActionResolver}.
 * Format differences live exclusively in the binding table and catalog {@code supports} declarations;
 * this state machine produces channel-ordered {@link ActionFrame}s identically across YSM, bbmodel,
 * and Figura models.</p>
 */
public final class ActionStateMachine {

    private static final ActionId ACTION_SIT = ActionId.of("action.sit");
    private static final ActionId ACTION_RIDE = ActionId.of("action.ride");
    private static final ActionId ACTION_RIDE_PIG = ActionId.of("action.ride_pig");
    private static final ActionId ACTION_BOAT = ActionId.of("action.boat");

    private static final ActionId ACTION_HOLD_GENERIC = ActionId.of("action.item_hold:generic");
    private static final ActionId ACTION_HOLD_CHARGED_CROSSBOW = ActionId.of("action.item_hold:charged_crossbow");
    private static final ActionId ACTION_HOLD_FISHING = ActionId.of("action.item_hold:fishing");
    private static final ActionId ACTION_HOLD_LANCE = ActionId.of("action.item_hold:lance");
    private static final ActionId ACTION_HOLD_SPEAR = ActionId.of("action.item_hold:spear");
    private static final ActionId ACTION_HOLD_TRIDENT = ActionId.of("action.item_hold:trident");
    private static final ActionId ACTION_HOLD_MACE = ActionId.of("action.item_hold:mace");

    private static final ActionId ACTION_USE_GENERIC = ActionId.of("action.item_use:generic");
    private static final ActionId ACTION_USE_LANCE = ActionId.of("action.item_use:lance");
    private static final ActionId ACTION_USE_SPEAR = ActionId.of("action.item_use:spear");
    private static final ActionId ACTION_USE_TRIDENT = ActionId.of("action.item_use:trident");
    private static final ActionId ACTION_USE_MACE = ActionId.of("action.item_use:mace");
    private static final ActionId ACTION_USE_FISHING = ActionId.of("action.item_use:fishing");

    private static final ActionId ACTION_SWING_GENERIC = ActionId.of("action.item_swing:generic");
    private static final ActionId ACTION_SWING_EMPTY = ActionId.of("action.item_swing:empty");
    private static final ActionId ACTION_SWING_LANCE = ActionId.of("action.item_swing:lance");
    private static final ActionId ACTION_SWING_SPEAR = ActionId.of("action.item_swing:spear");
    private static final ActionId ACTION_SWING_TRIDENT = ActionId.of("action.item_swing:trident");
    private static final ActionId ACTION_SWING_MACE = ActionId.of("action.item_swing:mace");

    private static final ActionId ACTION_LANCE_HOLD = ActionId.of("action.lance_hold");
    private static final ActionId ACTION_LANCE_RIDE_HOLD = ActionId.of("action.lance_ride_hold");
    private static final ActionId ACTION_LANCE_CHARGE = ActionId.of("action.lance_charge");
    private static final ActionId ACTION_LANCE_RIDE_CHARGE = ActionId.of("action.lance_ride_charge");
    private static final ActionId ACTION_LANCE_FALL_FLYING_CHARGE = ActionId.of("action.lance_fall_flying_charge");
    private static final ActionId ACTION_LANCE_JAB = ActionId.of("action.lance_jab");
    private static final ActionId ACTION_LANCE_LUNGE = ActionId.of("action.lance_lunge");

    private static final ActionId ACTION_ARMOR_HEAD = ActionId.of("action.armor:head");
    private static final ActionId ACTION_ARMOR_CHEST = ActionId.of("action.armor:chest");
    private static final ActionId ACTION_ARMOR_LEGS = ActionId.of("action.armor:legs");
    private static final ActionId ACTION_ARMOR_FEET = ActionId.of("action.armor:feet");

    private static final ActionId ACTION_COMPAT_PARCOOL = ActionId.of("action.compat.parcool");
    private static final ActionId ACTION_COMPAT_CARRYON = ActionId.of("action.compat.carryon");

    private static final Set<String> KNOWN_HOLD_VARIANTS = Set.of(
            "sword", "axe", "pickaxe", "shovel", "hoe", "bow", "crossbow",
            "charged_crossbow", "shield", "trident", "spear", "lance", "mace",
            "fishing", "throwable_potion", "generic", "empty");

    private static final Set<String> KNOWN_USE_VARIANTS = Set.of(
            "eat", "drink", "bow", "crossbow", "spyglass", "block", "brush",
            "toot", "spear", "lance", "trident", "mace", "fishing", "generic");

    private static final Set<String> KNOWN_SWING_VARIANTS = Set.of(
            "sword", "axe", "pickaxe", "shovel", "hoe", "mace", "lance",
            "spear", "trident", "generic", "empty");

    public record TriggerRule(ActionTrigger trigger, ActionId actionId) {
        public TriggerRule {
            Objects.requireNonNull(trigger, "trigger");
            Objects.requireNonNull(actionId, "actionId");
        }
    }

    private static final class ChannelRuntimeState {
        ActionSelection activeSelection;
        boolean finished = true;
    }

    private final ActionCatalog catalog;
    private final ActionResolver resolver;
    private final ActionBindingTable bindingTable;
    private final ActionFormatKind formatKind;
    private final EngineActionLibrary engineLibrary;
    private final List<TriggerRule> customTriggers = new ArrayList<>();
    private final EnumMap<ActionChannel, ChannelRuntimeState> thirdPersonChannels = new EnumMap<>(ActionChannel.class);
    private final EnumMap<ActionChannel, ChannelRuntimeState> firstPersonChannels = new EnumMap<>(ActionChannel.class);

    public ActionStateMachine(
            ActionCatalog catalog,
            ActionBindingTable bindingTable,
            EngineActionLibrary engineLibrary,
            ActionFormatKind formatKind) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.bindingTable = bindingTable == null ? ActionBindingTable.empty() : bindingTable;
        this.engineLibrary = engineLibrary == null ? EngineActionLibrary.empty() : engineLibrary;
        this.formatKind = formatKind == null ? ActionFormatKind.YSM : formatKind;
        this.resolver = new ActionResolver(this.catalog, this.engineLibrary);
        for (ActionChannel ch : ActionChannel.values()) {
            this.thirdPersonChannels.put(ch, new ChannelRuntimeState());
            this.firstPersonChannels.put(ch, new ChannelRuntimeState());
        }
    }

    public ActionCatalog catalog() {
        return this.catalog;
    }

    public ActionBindingTable bindingTable() {
        return this.bindingTable;
    }

    public ActionFormatKind formatKind() {
        return this.formatKind;
    }

    public ActionResolver resolver() {
        return this.resolver;
    }

    /**
     * Registers an additional trigger rule (e.g., from Molang or a Figura {@link ActionTrigger.ScriptPredicate}).
     * Rejects any {@link ActionId} not present in {@link ActionCatalog}.
     */
    public void registerTrigger(ActionTrigger trigger, ActionId actionId) {
        Objects.requireNonNull(trigger, "trigger");
        Objects.requireNonNull(actionId, "actionId");
        if (!this.catalog.contains(actionId)) {
            throw new IllegalArgumentException(
                    "Trigger rule may only target registered catalog ActionId, rejected: " + actionId);
        }
        this.customTriggers.add(new TriggerRule(trigger, actionId));
    }

    /** Marks the currently active action on the given channel as finished, releasing {@code NEVER} locks. */
    public void markChannelFinished(ActionPerspective perspective, ActionChannel channel) {
        Objects.requireNonNull(perspective, "perspective");
        Objects.requireNonNull(channel, "channel");
        ChannelRuntimeState state = channelMap(perspective).get(channel);
        if (state != null) {
            state.finished = true;
            state.activeSelection = null;
        }
    }

    public void markChannelFinished(ActionChannel channel) {
        markChannelFinished(ActionPerspective.THIRD_PERSON, channel);
    }

    public boolean isChannelLocked(ActionPerspective perspective, ActionChannel channel) {
        ChannelRuntimeState state = channelMap(perspective).get(channel);
        return state != null
                && state.activeSelection != null
                && !state.finished
                && state.activeSelection.lockedUntilFinished();
    }

    public void reset() {
        for (ChannelRuntimeState state : this.thirdPersonChannels.values()) {
            state.activeSelection = null;
            state.finished = true;
        }
        for (ChannelRuntimeState state : this.firstPersonChannels.values()) {
            state.activeSelection = null;
            state.finished = true;
        }
    }

    /** Evaluates both third-person and first-person channels and returns a channel-ordered {@link ActionFrame}. */
    public ActionFrame evaluate(ActionContext context) {
        Objects.requireNonNull(context, "context");
        List<ActionSelection> tp = evaluatePerspective(context, ActionPerspective.THIRD_PERSON);
        List<ActionSelection> fp = evaluatePerspective(context, ActionPerspective.FIRST_PERSON);
        return new ActionFrame(tp, fp);
    }

    /** Evaluates one perspective and returns selections in ascending {@link ActionChannel#ordinal()} order. */
    public List<ActionSelection> evaluatePerspective(ActionContext context, ActionPerspective perspective) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(perspective, "perspective");
        if (context.preview()) {
            return List.of();
        }

        List<ActionSelection> out = new ArrayList<>();
        if (perspective == ActionPerspective.THIRD_PERSON) {
            evaluateThirdPerson(context, out);
        } else {
            evaluateFirstPerson(context, out);
        }
        evaluateCustomTriggers(context, perspective, out);
        out.sort((a, b) -> {
            int cmp = Integer.compare(a.channel().ordinal(), b.channel().ordinal());
            return cmp != 0 ? cmp : Integer.compare(a.priority(), b.priority());
        });
        return List.copyOf(out);
    }

    private void evaluateThirdPerson(ActionContext ctx, List<ActionSelection> out) {
        // 1. LOCOMOTION / BODY_POSE (channels 0 & 1)
        if (!ctx.parcooling()) {
            ActionId baseId = resolveLocomotionOrBodyPoseId(ctx);
            if (baseId != null) {
                ActionSelection sel = applyChannelDecision(ActionPerspective.THIRD_PERSON, baseId, null);
                if (sel != null) {
                    out.add(sel);
                }
            }
        }

        // 2. ITEM_HOLD / ITEM_USE / ITEM_SWING (channels 2, 3, 4)
        if (!ctx.sleeping()) {
            boolean swingActive = ctx.swinging();
            boolean useActive = ctx.usingItem();

            // ITEM_SWING (channel 4)
            if (swingActive) {
                ActionContext.Hand swingHand = ctx.swingingHand();
                ActionId swingId = resolveItemSwingActionId(ctx.itemInHand(swingHand), ctx, swingHand);
                if (swingId != null) {
                    ActionSelection sel = applyChannelDecision(ActionPerspective.THIRD_PERSON, swingId, swingHand);
                    if (sel != null) {
                        out.add(sel);
                    }
                }
            }

            // ITEM_USE (channel 3)
            if (useActive) {
                ActionContext.Hand useHand = ctx.usedHand();
                ActionId useId = resolveItemUseActionId(ctx.itemInHand(useHand), ctx, useHand);
                if (useId != null) {
                    ActionSelection sel = applyChannelDecision(ActionPerspective.THIRD_PERSON, useId, useHand);
                    if (sel != null) {
                        out.add(sel);
                    }
                }
            }

            // ITEM_HOLD (channel 2) — mainhand, then offhand if not suppressed by use/swing on that hand
            boolean suppressMainHold = (swingActive && ctx.swingingHand() == ActionContext.Hand.MAIN)
                    || (useActive && ctx.usedHand() == ActionContext.Hand.MAIN);
            boolean suppressOffHold = (swingActive && ctx.swingingHand() == ActionContext.Hand.OFF)
                    || (useActive && ctx.usedHand() == ActionContext.Hand.OFF);

            ActionSelection holdSelection = null;
            if (!suppressMainHold && !ctx.mainHand().empty()) {
                ActionId mainHoldId = resolveItemHoldActionId(ctx.mainHand(), ctx, ActionContext.Hand.MAIN);
                if (mainHoldId != null) {
                    holdSelection = applyChannelDecision(ActionPerspective.THIRD_PERSON, mainHoldId, ActionContext.Hand.MAIN);
                    if (holdSelection != null) {
                        out.add(holdSelection);
                    }
                }
            }
            if (!suppressOffHold && !ctx.offHand().empty()) {
                ActionId offHoldId = resolveItemHoldActionId(ctx.offHand(), ctx, ActionContext.Hand.OFF);
                if (offHoldId != null && (holdSelection == null || this.formatKind == ActionFormatKind.YSM)) {
                    ActionSelection offSel = buildSelection(offHoldId, ActionPerspective.THIRD_PERSON, ActionContext.Hand.OFF);
                    if (offSel != null && offSel.isAvailable()) {
                        out.add(offSel);
                    }
                }
            }
        }

        // 3. EMOTE (channel 5)
        if (ctx.requestedEmote() != null && this.catalog.contains(ctx.requestedEmote())) {
            ActionSelection emoteSel = applyChannelDecision(ActionPerspective.THIRD_PERSON, ctx.requestedEmote(), null);
            if (emoteSel != null) {
                out.add(emoteSel);
            }
        }

        // 4. ARMOR (channel 6, YSM only)
        if (this.formatKind == ActionFormatKind.YSM && !ctx.equippedArmor().isEmpty()) {
            for (ActionContext.ArmorSlot slot : ctx.equippedArmor()) {
                ActionId armorId = armorActionId(slot);
                ActionSelection armorSel = buildSelection(armorId, ActionPerspective.THIRD_PERSON, null);
                if (armorSel != null && armorSel.hasClip()) {
                    out.add(armorSel);
                }
            }
        }

        // 5. COMPAT (channel 9)
        if (ctx.onCreateContraption()) {
            ActionSelection sel = buildSelection(ACTION_COMPAT_PARCOOL, ActionPerspective.THIRD_PERSON, null);
            if (sel != null) {
                out.add(sel);
            }
        }
        if (ctx.carryingEntity()) {
            ActionSelection sel = buildSelection(ACTION_COMPAT_CARRYON, ActionPerspective.THIRD_PERSON, null);
            if (sel != null) {
                out.add(sel);
            }
        }
        for (ActionId compatId : ctx.activeCompatActions()) {
            if (this.catalog.contains(compatId)) {
                ActionSelection sel = buildSelection(compatId, ActionPerspective.THIRD_PERSON, null);
                if (sel != null) {
                    out.add(sel);
                }
            }
        }
    }

    private void evaluateFirstPerson(ActionContext ctx, List<ActionSelection> out) {
        if (ctx.taczOwnsFirstPerson() || ctx.sleeping()) {
            return;
        }
        // First-person lance / weapon priority matches legacy FirstPersonWeapon & FirstPersonLance predicates:
        // swing > use > hold
        if (ctx.lanceUsing() || ctx.lanceCharging() || ctx.lanceRidingCharge()) {
            ActionId lanceUse = resolveItemUseActionId(ctx.mainHand(), ctx, ActionContext.Hand.MAIN);
            if (lanceUse != null) {
                ActionSelection sel = applyChannelDecision(ActionPerspective.FIRST_PERSON, lanceUse, ActionContext.Hand.MAIN);
                if (sel != null) {
                    out.add(sel);
                    return;
                }
            }
        }
        if (ctx.lanceJabbing() || ctx.lanceLunging()) {
            ActionId lanceSwing = ctx.lanceLunging() ? ACTION_LANCE_LUNGE : ACTION_LANCE_JAB;
            ActionSelection sel = applyChannelDecision(ActionPerspective.FIRST_PERSON, lanceSwing, ActionContext.Hand.MAIN);
            if (sel != null) {
                out.add(sel);
                return;
            }
        }
        if (ctx.swinging()) {
            ActionContext.Hand swingHand = ctx.swingingHand();
            ActionId swingId = resolveItemSwingActionId(ctx.itemInHand(swingHand), ctx, swingHand);
            if (swingId != null) {
                ActionSelection sel = applyChannelDecision(ActionPerspective.FIRST_PERSON, swingId, swingHand);
                if (sel != null) {
                    out.add(sel);
                    return;
                }
            }
        }
        if (ctx.usingItem()) {
            ActionContext.Hand useHand = ctx.usedHand();
            ActionId useId = resolveItemUseActionId(ctx.itemInHand(useHand), ctx, useHand);
            if (useId != null) {
                ActionSelection sel = applyChannelDecision(ActionPerspective.FIRST_PERSON, useId, useHand);
                if (sel != null) {
                    out.add(sel);
                    return;
                }
            }
        }
        if (!ctx.mainHand().empty()) {
            ActionId holdId = resolveItemHoldActionId(ctx.mainHand(), ctx, ActionContext.Hand.MAIN);
            if (holdId != null) {
                ActionSelection sel = applyChannelDecision(ActionPerspective.FIRST_PERSON, holdId, ActionContext.Hand.MAIN);
                if (sel != null) {
                    out.add(sel);
                    return;
                }
            }
        }
        if (!ctx.offHand().empty()) {
            ActionId offHoldId = resolveItemHoldActionId(ctx.offHand(), ctx, ActionContext.Hand.OFF);
            if (offHoldId != null) {
                ActionSelection sel = applyChannelDecision(ActionPerspective.FIRST_PERSON, offHoldId, ActionContext.Hand.OFF);
                if (sel != null) {
                    out.add(sel);
                }
            }
        }
    }

    private void evaluateCustomTriggers(ActionContext ctx, ActionPerspective perspective, List<ActionSelection> out) {
        if (this.customTriggers.isEmpty()) {
            return;
        }
        for (TriggerRule rule : this.customTriggers) {
            if (!rule.trigger().matches(ctx)) {
                continue;
            }
            ActionDescriptor descriptor = this.catalog.find(rule.actionId()).orElse(null);
            if (descriptor == null) {
                continue;
            }
            if (perspective == ActionPerspective.THIRD_PERSON && descriptor.firstPersonOnly()) {
                continue;
            }
            ActionSelection sel = applyChannelDecision(perspective, rule.actionId(), null);
            if (sel != null) {
                out.add(sel);
            }
        }
    }

    private @Nullable ActionSelection applyChannelDecision(
            ActionPerspective perspective,
            ActionId incomingId,
            @Nullable ActionContext.Hand hand) {
        ActionDescriptor incoming = this.catalog.find(incomingId).orElse(null);
        if (incoming == null) {
            return null;
        }
        ChannelRuntimeState state = channelMap(perspective).get(incoming.channel());
        ActionSelection current = state.activeSelection;

        if (current != null && !state.finished) {
            if (current.actionId().equals(incomingId) && Objects.equals(current.hand(), hand)) {
                return current;
            }
            // Active action with NEVER interrupt policy cannot be interrupted until finished.
            if (current.lockedUntilFinished()) {
                return current;
            }
            // Incoming ONLY_IF_IDLE yields when channel already has an active unfinished action.
            if (incoming.interrupt() == InterruptPolicy.ONLY_IF_IDLE) {
                return current;
            }
            // Incoming CHANNEL_PRIORITY yields to a strictly higher-priority active action.
            if (incoming.interrupt() == InterruptPolicy.CHANNEL_PRIORITY
                    && incoming.priority() < current.priority()) {
                return current;
            }
        }

        ActionSelection next = buildSelection(incomingId, perspective, hand);
        if (next == null) {
            return null;
        }
        state.activeSelection = next;
        state.finished = false;
        return next;
    }

    private @Nullable ActionSelection buildSelection(
            ActionId actionId,
            ActionPerspective perspective,
            @Nullable ActionContext.Hand hand) {
        ActionDescriptor descriptor = this.catalog.find(actionId).orElse(null);
        if (descriptor == null) {
            return null;
        }
        ResolvedClipName resolved = resolveWithHandAdaptation(actionId, perspective, hand);
        boolean lockedUntilFinished = descriptor.interrupt() == InterruptPolicy.NEVER;
        return ActionSelection.fromDescriptor(descriptor, resolved, 1.0f, lockedUntilFinished, hand);
    }

    private ResolvedClipName resolveWithHandAdaptation(
            ActionId actionId,
            ActionPerspective perspective,
            @Nullable ActionContext.Hand hand) {
        ResolvedClipName resolved = this.resolver.resolve(actionId, this.formatKind, this.bindingTable, perspective);
        // Empty hand swing fallback: actions.json leaves item_swing.empty fallback chain empty;
        // if attack_empty is unavailable, fall back to item_swing:generic (swing_hand/swing_offhand).
        if (!resolved.hasClip() && ACTION_SWING_EMPTY.equals(actionId)) {
            ResolvedClipName genericSwing = this.resolver.resolve(
                    ACTION_SWING_GENERIC, this.formatKind, this.bindingTable, perspective);
            if (genericSwing.hasClip()) {
                resolved = genericSwing;
            }
        }
        if (hand == ActionContext.Hand.OFF && resolved.hasClip() && resolved.clipName() != null) {
            String offhandClip = toOffhandClipName(resolved.clipName());
            if (offhandClip != null && hasClipInPerspective(offhandClip, perspective)) {
                return new ResolvedClipName(offhandClip, resolved.source(), resolved.fallbackPath());
            }
        }
        return resolved;
    }

    private boolean hasClipInPerspective(String clipName, ActionPerspective perspective) {
        Set<String> inventory = perspective == ActionPerspective.FIRST_PERSON
                ? this.bindingTable.firstPersonClips()
                : this.bindingTable.thirdPersonClips();
        if (inventory.contains(clipName)) {
            return true;
        }
        return this.engineLibrary.clips(perspective).containsValue(clipName);
    }

    private static @Nullable String toOffhandClipName(String mainhandClip) {
        if (mainhandClip.startsWith("hold_mainhand")) {
            return "hold_offhand" + mainhandClip.substring("hold_mainhand".length());
        }
        if (mainhandClip.startsWith("use_mainhand")) {
            return "use_offhand" + mainhandClip.substring("use_mainhand".length());
        }
        if ("swing_hand".equals(mainhandClip)) {
            return "swing_offhand";
        }
        return null;
    }

    public static @Nullable ActionId resolveLocomotionOrBodyPoseId(ActionContext ctx) {
        PlayerActionState state = ctx.locomotionState();
        if (state == null || state == PlayerActionState.NONE) {
            return null;
        }
        if (state == PlayerActionState.RIDE) {
            return resolveRidingActionId(ctx.ridingKind());
        }
        return state.toActionId();
    }

    public static ActionId resolveRidingActionId(@Nullable RidingAnimationPlan.Kind kind) {
        if (kind == null) {
            return ACTION_RIDE;
        }
        return switch (kind) {
            case SEATED -> ACTION_SIT;
            case STRADDLE -> ACTION_RIDE;
            case PIG -> ACTION_RIDE_PIG;
            case BOAT -> ACTION_BOAT;
        };
    }

    public static @Nullable ActionId resolveItemHoldActionId(
            ActionContext.ItemState item,
            ActionContext ctx,
            ActionContext.Hand hand) {
        if (item == null || item.empty()) {
            return null;
        }
        if (item.chargedCrossbow()) {
            return ACTION_HOLD_CHARGED_CROSSBOW;
        }
        if (item.fishing()) {
            return ACTION_HOLD_FISHING;
        }
        WeaponKind weaponKind = item.weaponKind();
        if (weaponKind == WeaponKind.LANCE || weaponKind == WeaponKind.SPEAR) {
            if (hand == ActionContext.Hand.MAIN) {
                if (ctx.lanceRiding() || ctx.locomotionState() == PlayerActionState.RIDE) {
                    return ACTION_LANCE_RIDE_HOLD;
                }
                if (ctx.lanceHolding()) {
                    return ACTION_LANCE_HOLD;
                }
            }
            return weaponKind == WeaponKind.SPEAR ? ACTION_HOLD_SPEAR : ACTION_HOLD_LANCE;
        }
        if (weaponKind == WeaponKind.TRIDENT) {
            return ACTION_HOLD_TRIDENT;
        }
        if (weaponKind == WeaponKind.MACE) {
            return ACTION_HOLD_MACE;
        }
        String rawType = normalizeItemVariant(
                !item.importedItemType().isEmpty() ? item.importedItemType() : item.itemType());
        if ("fishing_rod".equals(rawType)) {
            return ACTION_HOLD_FISHING;
        }
        if (KNOWN_HOLD_VARIANTS.contains(rawType)) {
            return ActionId.of("action.item_hold:" + rawType);
        }
        return ACTION_HOLD_GENERIC;
    }

    public static @Nullable ActionId resolveItemUseActionId(
            ActionContext.ItemState item,
            ActionContext ctx,
            ActionContext.Hand hand) {
        if (item == null || item.empty()) {
            return null;
        }
        WeaponKind weaponKind = item.weaponKind();
        if (weaponKind == WeaponKind.LANCE || weaponKind == WeaponKind.SPEAR) {
            if (ctx.lanceFallFlyingCharge()) {
                return ACTION_LANCE_FALL_FLYING_CHARGE;
            }
            if (ctx.lanceRidingCharge()) {
                return ACTION_LANCE_RIDE_CHARGE;
            }
            if (ctx.lanceCharging() || ctx.lanceUsing()) {
                return ACTION_LANCE_CHARGE;
            }
            return weaponKind == WeaponKind.SPEAR ? ACTION_USE_SPEAR : ACTION_USE_LANCE;
        }
        if (weaponKind == WeaponKind.TRIDENT) {
            return ACTION_USE_TRIDENT;
        }
        if (weaponKind == WeaponKind.MACE) {
            return ACTION_USE_MACE;
        }
        String useAnim = normalizeItemVariant(item.useAnimationName());
        if (!useAnim.isEmpty() && !"none".equals(useAnim) && KNOWN_USE_VARIANTS.contains(useAnim)) {
            return ActionId.of("action.item_use:" + useAnim);
        }
        String rawType = normalizeItemVariant(
                !item.importedItemType().isEmpty() ? item.importedItemType() : item.itemType());
        if ("fishing_rod".equals(rawType) || "fishing".equals(rawType)) {
            return ACTION_USE_FISHING;
        }
        if (KNOWN_USE_VARIANTS.contains(rawType)) {
            return ActionId.of("action.item_use:" + rawType);
        }
        return ACTION_USE_GENERIC;
    }

    public static @Nullable ActionId resolveItemSwingActionId(
            ActionContext.ItemState item,
            ActionContext ctx,
            ActionContext.Hand hand) {
        if (hand == ActionContext.Hand.MAIN && ctx.lanceLunging()) {
            return ACTION_LANCE_LUNGE;
        }
        if (hand == ActionContext.Hand.MAIN && ctx.lanceJabbing()) {
            return ACTION_LANCE_JAB;
        }
        if (item == null || item.empty()) {
            return ACTION_SWING_EMPTY;
        }
        WeaponKind weaponKind = item.weaponKind();
        if (weaponKind == WeaponKind.LANCE) {
            return ACTION_SWING_LANCE;
        }
        if (weaponKind == WeaponKind.SPEAR) {
            return ACTION_SWING_SPEAR;
        }
        if (weaponKind == WeaponKind.TRIDENT) {
            return ACTION_SWING_TRIDENT;
        }
        if (weaponKind == WeaponKind.MACE) {
            return ACTION_SWING_MACE;
        }
        String rawType = normalizeItemVariant(
                !item.importedItemType().isEmpty() ? item.importedItemType() : item.itemType());
        if (KNOWN_SWING_VARIANTS.contains(rawType)) {
            return ActionId.of("action.item_swing:" + rawType);
        }
        return ACTION_SWING_GENERIC;
    }

    private static ActionId armorActionId(ActionContext.ArmorSlot slot) {
        return switch (slot) {
            case HEAD -> ACTION_ARMOR_HEAD;
            case CHEST -> ACTION_ARMOR_CHEST;
            case LEGS -> ACTION_ARMOR_LEGS;
            case FEET -> ACTION_ARMOR_FEET;
        };
    }

    private static String normalizeItemVariant(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private EnumMap<ActionChannel, ChannelRuntimeState> channelMap(ActionPerspective perspective) {
        return perspective == ActionPerspective.FIRST_PERSON ? this.firstPersonChannels : this.thirdPersonChannels;
    }
}
