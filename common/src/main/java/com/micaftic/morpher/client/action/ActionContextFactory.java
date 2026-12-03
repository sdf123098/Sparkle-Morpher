package com.micaftic.morpher.client.action;

import com.micaftic.morpher.client.action.binding.ModelBindingCompiler;
import com.micaftic.morpher.client.animation.ControllerActionResolver;
import com.micaftic.morpher.client.animation.PlayerActionSnapshot;
import com.micaftic.morpher.client.animation.RidingAnimationPlan;
import com.micaftic.morpher.client.animation.condition.InnerClassify;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.entity.IPreviewAnimatable;
import com.micaftic.morpher.client.input.InputStateKey;
import com.micaftic.morpher.client.model.ModelSourceFormat;
import com.micaftic.morpher.core.api.item.LanceActionState;
import com.micaftic.morpher.core.api.item.ToolActionBridge;
import com.micaftic.morpher.core.api.item.WeaponActionBridge;
import com.micaftic.morpher.core.api.item.WeaponActionState;
import com.micaftic.morpher.core.api.item.WeaponKind;
import com.micaftic.morpher.core.compat.carryon.CarryOnCompat;
import com.micaftic.morpher.core.compat.create.CreateCompat;
import com.micaftic.morpher.core.compat.gun.tacz.TacCompat;
import com.micaftic.morpher.core.compat.parcool.ParcoolCompat;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Runtime bridge constructing a pure {@link ActionContext} from a live Minecraft entity and
 * {@link HostActionEvent}.
 */
public final class ActionContextFactory {

    private ActionContextFactory() {
    }

    public static ActionContext fromEvent(
            HostActionEvent<?> event,
            @Nullable ModelSourceFormat sourceFormat) {
        HostAnimatable<?> animatable = event.getAnimatable();
        Entity rawEntity = animatable == null ? null : animatable.getEntity();
        boolean preview = animatable instanceof IPreviewAnimatable;
        if (!(rawEntity instanceof LivingEntity living)) {
            return ActionContext.builder()
                    .preview(true)
                    .formatKind(ModelBindingCompiler.toActionFormatKind(sourceFormat))
                    .build();
        }
        Player player = living instanceof Player p ? p : null;
        PlayerActionSnapshot snapshot = ControllerActionResolver.snapshot(animatable, living, event);

        boolean parcooling = player != null && ParcoolCompat.isPlayerParcooling(player);
        boolean onContraption = player != null && CreateCompat.isPlayerOnCreateContraption(player);
        boolean carrying = player != null && CarryOnCompat.isPlayerCarrying(player);
        boolean taczFp = player != null && TacCompat.ownsFirstPersonViewmodel(player);

        ItemStack mainStack = living.getItemInHand(InteractionHand.MAIN_HAND);
        ItemStack offStack = living.getItemInHand(InteractionHand.OFF_HAND);
        boolean fishingMain = player != null
                && player.fishing != null
                && !player.fishing.isRemoved()
                && ToolActionBridge.canFishingRodCast(mainStack);

        InteractionHand usedHand = InputStateKey.getUsedItemHand(living);
        boolean using = InputStateKey.isUsingItem(living, usedHand);
        int ticksUsing = using ? InputStateKey.getTicksUsingItem(living) : 0;

        boolean swinging = InputStateKey.isAnyHandSwinging(living);
        InteractionHand swingingHand = swinging ? InputStateKey.getSwingingHand(living) : InteractionHand.MAIN_HAND;
        boolean swingStarted = swinging && InputStateKey.getSwingTicks(living, event.getPartialTick()) < 1.0f;

        ActionContext.Builder builder = ActionContext.builder()
                .locomotionSnapshot(snapshot)
                .preview(preview)
                .parcooling(parcooling)
                .onCreateContraption(onContraption)
                .ridingKind(detectRidingKind(living))
                .carryingEntity(carrying)
                .sleeping(living.isSleeping())
                .mainHand(toItemState(mainStack, fishingMain))
                .offHand(toItemState(offStack, false))
                .usingItem(using)
                .usedHand(usedHand == InteractionHand.OFF_HAND ? ActionContext.Hand.OFF : ActionContext.Hand.MAIN)
                .ticksUsingItem(ticksUsing)
                .swinging(swinging)
                .swingingHand(swingingHand == InteractionHand.OFF_HAND ? ActionContext.Hand.OFF : ActionContext.Hand.MAIN)
                .swingStarted(swingStarted)
                .taczOwnsFirstPerson(taczFp)
                .formatKind(ModelBindingCompiler.toActionFormatKind(sourceFormat));

        WeaponActionState weaponState = WeaponActionBridge.get(living, event.getPartialTick());
        if (weaponState != null && (weaponState.kind() == WeaponKind.LANCE || weaponState.kind() == WeaponKind.SPEAR)) {
            LanceActionState lance = weaponState.lance();
            if (lance != null) {
                builder.lanceHolding(lance.holding())
                        .lanceUsing(lance.using())
                        .lanceCharging(lance.charging())
                        .lanceJabbing(lance.jabbing())
                        .lanceLunging(lance.lunging())
                        .lanceRiding(lance.riding())
                        .lanceRidingCharge(lance.ridingCharge())
                        .lanceFallFlyingCharge(lance.fallFlying() && (lance.charging() || lance.using()));
            }
        }

        if (!living.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) {
            builder.equippedArmor(ActionContext.ArmorSlot.HEAD);
        }
        if (!living.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) {
            builder.equippedArmor(ActionContext.ArmorSlot.CHEST);
        }
        if (!living.getItemBySlot(EquipmentSlot.LEGS).isEmpty()) {
            builder.equippedArmor(ActionContext.ArmorSlot.LEGS);
        }
        if (!living.getItemBySlot(EquipmentSlot.FEET).isEmpty()) {
            builder.equippedArmor(ActionContext.ArmorSlot.FEET);
        }
        return builder.build();
    }

    public static ActionContext.ItemState toItemState(@Nullable ItemStack stack, boolean fishingCast) {
        if (stack == null || stack.isEmpty()) {
            return ActionContext.ItemState.EMPTY;
        }
        WeaponKind weaponKind = InnerClassify.getWeaponKind(stack);
        String itemType = InnerClassify.getItemType(stack);
        String importedType = InnerClassify.getImportedItemType(stack);
        String useAnim = stack.getUseAnimation().name().toLowerCase(Locale.ROOT);
        boolean chargedCrossbow = stack.is(Items.CROSSBOW) && CrossbowItem.isCharged(stack);
        return new ActionContext.ItemState(
                false,
                itemType,
                importedType,
                weaponKind,
                useAnim,
                chargedCrossbow,
                fishingCast);
    }

    private static @Nullable RidingAnimationPlan.Kind detectRidingKind(LivingEntity entity) {
        Entity vehicle = entity.getVehicle();
        if (vehicle == null || !vehicle.isAlive()) {
            return null;
        }
        if (vehicle instanceof Pig) {
            return RidingAnimationPlan.Kind.PIG;
        }
        if (vehicle instanceof AbstractBoat) {
            return RidingAnimationPlan.Kind.BOAT;
        }
        if (vehicle instanceof AbstractMinecart) {
            return RidingAnimationPlan.Kind.SEATED;
        }
        if (vehicle instanceof LivingEntity) {
            return RidingAnimationPlan.Kind.STRADDLE;
        }
        return RidingAnimationPlan.Kind.SEATED;
    }
}
