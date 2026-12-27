package com.micaftic.morpher.core.compat.simplehats;

import com.micaftic.morpher.core.compat.curios.CuriosCompat;
import com.micaftic.morpher.core.architectury.platform.Platform;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Pure-reflection compatibility for Simple Hats (fonnymunkey.simplehats.common.item.HatItem).
 */
public final class SimpleHatsHelper {
    private static final String MOD_ID = "simplehats";
    private static final String HAT_ITEM_CLASS = "fonnymunkey.simplehats.common.item.HatItem";

    private static final boolean LOADED = detectLoaded();
    private static final Class<?> HAT_ITEM_TYPE;

    static {
        Class<?> type = null;
        if (LOADED) {
            try {
                type = Class.forName(HAT_ITEM_CLASS, false, SimpleHatsHelper.class.getClassLoader());
            } catch (Throwable ignored) {
                type = null;
            }
        }
        HAT_ITEM_TYPE = type;
    }

    private SimpleHatsHelper() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && HAT_ITEM_TYPE != null;
    }

    public static ItemStack getHatItem(LivingEntity livingEntity) {
        if (!isLoaded() || livingEntity == null) {
            return ItemStack.EMPTY;
        }
        if (CuriosCompat.isLoaded()) {
            ItemStack curio = CuriosCompat.getFirstItemInSlot(livingEntity, "head");
            if (!curio.isEmpty() && HAT_ITEM_TYPE.isInstance(curio.getItem())) {
                return curio;
            }
        }
        return ItemStack.EMPTY;
    }
}
