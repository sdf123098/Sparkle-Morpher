package com.micaftic.morpher.client.action;

import com.micaftic.morpher.client.animation.ControllerActionResolver;
import com.micaftic.morpher.client.animation.PlayerActionSnapshot;
import com.micaftic.morpher.client.animation.PlayerActionState;
import com.micaftic.morpher.client.animation.RidingAnimationPlan;
import com.micaftic.morpher.core.api.item.WeaponKind;
import dev.spm.core.api.action.ActionFormatKind;
import dev.spm.core.api.action.ActionId;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Pure, immutable per-frame evaluation context for {@link ActionStateMachine}.
 *
 * <p>Decoupled from live Minecraft entities so matrix/parity tests can evaluate the exact same
 * state-machine rules headlessly while runtime callers build an instance from {@code HostActionEvent}.</p>
 */
public final class ActionContext {

    public enum Hand {
        MAIN,
        OFF
    }

    public enum ArmorSlot {
        HEAD,
        CHEST,
        LEGS,
        FEET
    }

    public record ItemState(
            boolean empty,
            String itemType,
            String importedItemType,
            WeaponKind weaponKind,
            String useAnimationName,
            boolean chargedCrossbow,
            boolean fishing) {

        public static final ItemState EMPTY = new ItemState(
                true, "", "", WeaponKind.NONE, "none", false, false);

        public ItemState {
            itemType = itemType == null ? "" : itemType;
            importedItemType = importedItemType == null ? "" : importedItemType;
            weaponKind = weaponKind == null ? WeaponKind.NONE : weaponKind;
            useAnimationName = useAnimationName == null ? "none" : useAnimationName;
        }

        public static ItemState ofWeapon(WeaponKind kind, String itemType, String importedItemType, String useAnimationName) {
            return new ItemState(false, itemType, importedItemType, kind, useAnimationName, false, false);
        }

        public static ItemState ofType(String itemType) {
            if (itemType == null || itemType.isEmpty()) {
                return EMPTY;
            }
            return new ItemState(false, itemType, itemType, WeaponKind.NONE, "none", false, false);
        }

        public static ItemState ofChargedCrossbow() {
            return new ItemState(false, "crossbow", "crossbow", WeaponKind.NONE, "crossbow", true, false);
        }

        public static ItemState fishingRod(boolean cast) {
            return new ItemState(false, "fishing_rod", "fishing_rod", WeaponKind.NONE, "none", false, cast);
        }
    }

    private final PlayerActionSnapshot locomotionSnapshot;
    private final PlayerActionState locomotionState;
    private final boolean preview;
    private final boolean parcooling;
    private final boolean onCreateContraption;
    private final @Nullable RidingAnimationPlan.Kind ridingKind;
    private final boolean carryingEntity;
    private final boolean sleeping;
    private final ItemState mainHand;
    private final ItemState offHand;
    private final boolean usingItem;
    private final Hand usedHand;
    private final int ticksUsingItem;
    private final boolean swinging;
    private final Hand swingingHand;
    private final boolean swingStarted;
    private final boolean lanceHolding;
    private final boolean lanceUsing;
    private final boolean lanceCharging;
    private final boolean lanceJabbing;
    private final boolean lanceLunging;
    private final boolean lanceRiding;
    private final boolean lanceRidingCharge;
    private final boolean lanceFallFlyingCharge;
    private final @Nullable ActionId requestedEmote;
    private final @Nullable String rawCustomAnimation;
    private final Set<ArmorSlot> equippedArmor;
    private final Set<ActionId> activeCompatActions;
    private final boolean taczOwnsFirstPerson;
    private final ActionFormatKind formatKind;
    private final @Nullable Predicate<String> molangEvaluator;
    private final @Nullable Predicate<String> scriptEvaluator;

    private ActionContext(Builder b) {
        this.locomotionSnapshot = b.locomotionSnapshot;
        this.preview = b.preview;
        this.parcooling = b.parcooling;
        this.onCreateContraption = b.onCreateContraption;
        this.ridingKind = b.ridingKind;
        this.carryingEntity = b.carryingEntity;
        this.sleeping = b.sleeping || b.locomotionSnapshot.sleeping();
        this.locomotionState = (this.preview || this.parcooling)
                ? PlayerActionState.NONE
                : ControllerActionResolver.resolveState(this.locomotionSnapshot);
        this.mainHand = b.mainHand == null ? ItemState.EMPTY : b.mainHand;
        this.offHand = b.offHand == null ? ItemState.EMPTY : b.offHand;
        this.usingItem = b.usingItem;
        this.usedHand = b.usedHand == null ? Hand.MAIN : b.usedHand;
        this.ticksUsingItem = Math.max(0, b.ticksUsingItem);
        this.swinging = b.swinging;
        this.swingingHand = b.swingingHand == null ? Hand.MAIN : b.swingingHand;
        this.swingStarted = b.swingStarted;
        this.lanceHolding = b.lanceHolding;
        this.lanceUsing = b.lanceUsing;
        this.lanceCharging = b.lanceCharging;
        this.lanceJabbing = b.lanceJabbing;
        this.lanceLunging = b.lanceLunging;
        this.lanceRiding = b.lanceRiding;
        this.lanceRidingCharge = b.lanceRidingCharge;
        this.lanceFallFlyingCharge = b.lanceFallFlyingCharge;
        this.requestedEmote = b.requestedEmote;
        this.rawCustomAnimation = b.rawCustomAnimation;
        this.equippedArmor = b.equippedArmor.isEmpty()
                ? Set.of()
                : Collections.unmodifiableSet(EnumSet.copyOf(b.equippedArmor));
        this.activeCompatActions = b.activeCompatActions.isEmpty()
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(b.activeCompatActions));
        this.taczOwnsFirstPerson = b.taczOwnsFirstPerson;
        this.formatKind = b.formatKind == null ? ActionFormatKind.YSM : b.formatKind;
        this.molangEvaluator = b.molangEvaluator;
        this.scriptEvaluator = b.scriptEvaluator;
    }

    public static Builder builder() {
        return new Builder();
    }

    public PlayerActionSnapshot locomotionSnapshot() {
        return this.locomotionSnapshot;
    }

    public PlayerActionState locomotionState() {
        return this.locomotionState;
    }

    public boolean preview() {
        return this.preview;
    }

    public boolean parcooling() {
        return this.parcooling;
    }

    public boolean onCreateContraption() {
        return this.onCreateContraption;
    }

    public @Nullable RidingAnimationPlan.Kind ridingKind() {
        return this.ridingKind;
    }

    public boolean carryingEntity() {
        return this.carryingEntity;
    }

    public boolean sleeping() {
        return this.sleeping;
    }

    public ItemState mainHand() {
        return this.mainHand;
    }

    public ItemState offHand() {
        return this.offHand;
    }

    public ItemState itemInHand(Hand hand) {
        return hand == Hand.OFF ? this.offHand : this.mainHand;
    }

    public boolean usingItem() {
        return this.usingItem;
    }

    public Hand usedHand() {
        return this.usedHand;
    }

    public int ticksUsingItem() {
        return this.ticksUsingItem;
    }

    public boolean swinging() {
        return this.swinging;
    }

    public Hand swingingHand() {
        return this.swingingHand;
    }

    public boolean swingStarted() {
        return this.swingStarted;
    }

    public boolean lanceHolding() {
        return this.lanceHolding;
    }

    public boolean lanceUsing() {
        return this.lanceUsing;
    }

    public boolean lanceCharging() {
        return this.lanceCharging;
    }

    public boolean lanceJabbing() {
        return this.lanceJabbing;
    }

    public boolean lanceLunging() {
        return this.lanceLunging;
    }

    public boolean lanceRiding() {
        return this.lanceRiding;
    }

    public boolean lanceRidingCharge() {
        return this.lanceRidingCharge;
    }

    public boolean lanceFallFlyingCharge() {
        return this.lanceFallFlyingCharge;
    }

    public @Nullable ActionId requestedEmote() {
        return this.requestedEmote;
    }

    public @Nullable String rawCustomAnimation() {
        return this.rawCustomAnimation;
    }

    public Set<ArmorSlot> equippedArmor() {
        return this.equippedArmor;
    }

    public Set<ActionId> activeCompatActions() {
        return this.activeCompatActions;
    }

    public boolean taczOwnsFirstPerson() {
        return this.taczOwnsFirstPerson;
    }

    public ActionFormatKind formatKind() {
        return this.formatKind;
    }

    public boolean evaluateMolang(String expression) {
        if (expression == null || expression.isEmpty() || this.molangEvaluator == null) {
            return false;
        }
        return this.molangEvaluator.test(expression);
    }

    public boolean evaluateScriptSignal(String signalName) {
        if (signalName == null || signalName.isEmpty() || this.scriptEvaluator == null) {
            return false;
        }
        return this.scriptEvaluator.test(signalName);
    }

    public static final class Builder {
        private PlayerActionSnapshot locomotionSnapshot = PlayerActionSnapshot.builder().onGround(true).build();
        private boolean preview;
        private boolean parcooling;
        private boolean onCreateContraption;
        private @Nullable RidingAnimationPlan.Kind ridingKind;
        private boolean carryingEntity;
        private boolean sleeping;
        private ItemState mainHand = ItemState.EMPTY;
        private ItemState offHand = ItemState.EMPTY;
        private boolean usingItem;
        private Hand usedHand = Hand.MAIN;
        private int ticksUsingItem;
        private boolean swinging;
        private Hand swingingHand = Hand.MAIN;
        private boolean swingStarted;
        private boolean lanceHolding;
        private boolean lanceUsing;
        private boolean lanceCharging;
        private boolean lanceJabbing;
        private boolean lanceLunging;
        private boolean lanceRiding;
        private boolean lanceRidingCharge;
        private boolean lanceFallFlyingCharge;
        private @Nullable ActionId requestedEmote;
        private @Nullable String rawCustomAnimation;
        private final EnumSet<ArmorSlot> equippedArmor = EnumSet.noneOf(ArmorSlot.class);
        private final Set<ActionId> activeCompatActions = new LinkedHashSet<>();
        private boolean taczOwnsFirstPerson;
        private ActionFormatKind formatKind = ActionFormatKind.YSM;
        private @Nullable Predicate<String> molangEvaluator;
        private @Nullable Predicate<String> scriptEvaluator;

        public Builder locomotionSnapshot(PlayerActionSnapshot snapshot) {
            this.locomotionSnapshot = Objects.requireNonNull(snapshot, "locomotionSnapshot");
            return this;
        }

        public Builder preview(boolean preview) {
            this.preview = preview;
            return this;
        }

        public Builder parcooling(boolean parcooling) {
            this.parcooling = parcooling;
            return this;
        }

        public Builder onCreateContraption(boolean onCreateContraption) {
            this.onCreateContraption = onCreateContraption;
            return this;
        }

        public Builder ridingKind(@Nullable RidingAnimationPlan.Kind ridingKind) {
            this.ridingKind = ridingKind;
            return this;
        }

        public Builder carryingEntity(boolean carryingEntity) {
            this.carryingEntity = carryingEntity;
            return this;
        }

        public Builder sleeping(boolean sleeping) {
            this.sleeping = sleeping;
            return this;
        }

        public Builder mainHand(@Nullable ItemState mainHand) {
            this.mainHand = mainHand == null ? ItemState.EMPTY : mainHand;
            return this;
        }

        public Builder offHand(@Nullable ItemState offHand) {
            this.offHand = offHand == null ? ItemState.EMPTY : offHand;
            return this;
        }

        public Builder usingItem(boolean usingItem) {
            this.usingItem = usingItem;
            return this;
        }

        public Builder usedHand(Hand usedHand) {
            this.usedHand = usedHand == null ? Hand.MAIN : usedHand;
            return this;
        }

        public Builder ticksUsingItem(int ticksUsingItem) {
            this.ticksUsingItem = ticksUsingItem;
            return this;
        }

        public Builder swinging(boolean swinging) {
            this.swinging = swinging;
            return this;
        }

        public Builder swingingHand(Hand swingingHand) {
            this.swingingHand = swingingHand == null ? Hand.MAIN : swingingHand;
            return this;
        }

        public Builder swingStarted(boolean swingStarted) {
            this.swingStarted = swingStarted;
            return this;
        }

        public Builder lanceHolding(boolean lanceHolding) {
            this.lanceHolding = lanceHolding;
            return this;
        }

        public Builder lanceUsing(boolean lanceUsing) {
            this.lanceUsing = lanceUsing;
            return this;
        }

        public Builder lanceCharging(boolean lanceCharging) {
            this.lanceCharging = lanceCharging;
            return this;
        }

        public Builder lanceJabbing(boolean lanceJabbing) {
            this.lanceJabbing = lanceJabbing;
            return this;
        }

        public Builder lanceLunging(boolean lanceLunging) {
            this.lanceLunging = lanceLunging;
            return this;
        }

        public Builder lanceRiding(boolean lanceRiding) {
            this.lanceRiding = lanceRiding;
            return this;
        }

        public Builder lanceRidingCharge(boolean lanceRidingCharge) {
            this.lanceRidingCharge = lanceRidingCharge;
            return this;
        }

        public Builder lanceFallFlyingCharge(boolean lanceFallFlyingCharge) {
            this.lanceFallFlyingCharge = lanceFallFlyingCharge;
            return this;
        }

        public Builder requestedEmote(@Nullable ActionId requestedEmote) {
            this.requestedEmote = requestedEmote;
            return this;
        }

        public Builder rawCustomAnimation(@Nullable String rawCustomAnimation) {
            this.rawCustomAnimation = rawCustomAnimation;
            return this;
        }

        public Builder equippedArmor(ArmorSlot slot) {
            if (slot != null) {
                this.equippedArmor.add(slot);
            }
            return this;
        }

        public Builder equippedArmor(Set<ArmorSlot> slots) {
            this.equippedArmor.clear();
            if (slots != null) {
                this.equippedArmor.addAll(slots);
            }
            return this;
        }

        public Builder activeCompatAction(ActionId compatActionId) {
            if (compatActionId != null) {
                this.activeCompatActions.add(compatActionId);
            }
            return this;
        }

        public Builder taczOwnsFirstPerson(boolean taczOwnsFirstPerson) {
            this.taczOwnsFirstPerson = taczOwnsFirstPerson;
            return this;
        }

        public Builder formatKind(ActionFormatKind formatKind) {
            this.formatKind = formatKind == null ? ActionFormatKind.YSM : formatKind;
            return this;
        }

        public Builder molangEvaluator(@Nullable Predicate<String> molangEvaluator) {
            this.molangEvaluator = molangEvaluator;
            return this;
        }

        public Builder scriptEvaluator(@Nullable Predicate<String> scriptEvaluator) {
            this.scriptEvaluator = scriptEvaluator;
            return this;
        }

        public ActionContext build() {
            return new ActionContext(this);
        }
    }
}
