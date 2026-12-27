package com.micaftic.morpher.core.compat.elytraslot;

import com.micaftic.morpher.core.compat.curios.CuriosCompat;
import com.micaftic.morpher.core.architectury.platform.Platform;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Pure-reflection compatibility for Elytra Slot (via Curios 'back' slot when both mods are present).
 */
public final class ElytraSlotCompat {
    private static final String MOD_ID = "elytraslot";
    private static final boolean LOADED = detectLoaded();

    private ElytraSlotCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && CuriosCompat.isLoaded();
    }

    public static ItemStack getElytraItem(LivingEntity livingEntity) {
        if (!isLoaded() || livingEntity == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = CuriosCompat.getFirstItemInSlot(livingEntity, "back");
        if (!stack.isEmpty() && (stack.is(Items.ELYTRA) || stack.has(DataComponents.GLIDER))) {
            return stack;
        }
        return ItemStack.EMPTY;
    }
}
