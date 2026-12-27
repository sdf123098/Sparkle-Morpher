package com.micaftic.morpher.core.compat.cosmeticarmorreworked;

import com.micaftic.morpher.core.compat.elytraslot.ElytraSlotCompat;
import com.micaftic.morpher.core.architectury.platform.Platform;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Pure-reflection compatibility for Cosmetic Armor Reworked (lain.mods.cos.api.CosArmorAPI).
 */
public final class CosmeticArmorHelper {
    private static final String MOD_ID = "cosmeticarmorreworked";
    private static final String API_CLASS = "lain.mods.cos.api.CosArmorAPI";
    private static final String STACKS_CLASS = "lain.mods.cos.api.inventory.CAStacksBase";

    private static final boolean LOADED = detectLoaded();
    private static final Method GET_CA_STACKS_CLIENT;
    private static final Method GET_CA_STACKS;
    private static final Method GET_STACK_IN_SLOT;
    private static final Method IS_SKIN_ARMOR;

    static {
        Method client = null, server = null, getSlot = null, isSkin = null;
        if (LOADED) {
            try {
                ClassLoader cl = CosmeticArmorHelper.class.getClassLoader();
                Class<?> api = Class.forName(API_CLASS, false, cl);
                try {
                    client = api.getMethod("getCAStacksClient", UUID.class);
                } catch (NoSuchMethodException ignored) {
                }
                try {
                    server = api.getMethod("getCAStacks", UUID.class);
                } catch (NoSuchMethodException ignored) {
                }
                Class<?> stacks = Class.forName(STACKS_CLASS, false, cl);
                getSlot = stacks.getMethod("getStackInSlot", int.class);
                try {
                    isSkin = stacks.getMethod("isSkinArmor", int.class);
                } catch (NoSuchMethodException ignored) {
                }
            } catch (Throwable ignored) {
                client = null;
                server = null;
                getSlot = null;
                isSkin = null;
            }
        }
        GET_CA_STACKS_CLIENT = client;
        GET_CA_STACKS = server;
        GET_STACK_IN_SLOT = getSlot;
        IS_SKIN_ARMOR = isSkin;
    }

    private CosmeticArmorHelper() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static ItemStack getArmorItem(LivingEntity entity, EquipmentSlot slot) {
        if (entity == null || slot == null) {
            return ItemStack.EMPTY;
        }
        if (LOADED && GET_STACK_IN_SLOT != null && entity instanceof Player player && slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR) {
            try {
                Object caStacks = GET_CA_STACKS_CLIENT != null ? GET_CA_STACKS_CLIENT.invoke(null, player.getUUID()) : null;
                if (caStacks == null && GET_CA_STACKS != null) {
                    caStacks = GET_CA_STACKS.invoke(null, player.getUUID());
                }
                if (caStacks != null) {
                    int idx = slot.getIndex();
                    if (IS_SKIN_ARMOR == null || Boolean.TRUE.equals(IS_SKIN_ARMOR.invoke(caStacks, idx))) {
                        if (GET_STACK_IN_SLOT.invoke(caStacks, idx) instanceof ItemStack cosStack && !cosStack.isEmpty()) {
                            return cosStack;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return entity.getItemBySlot(slot);
    }

    public static ItemStack getElytraItem(LivingEntity livingEntity) {
        if (livingEntity == null) {
            return ItemStack.EMPTY;
        }
        if (ElytraSlotCompat.isLoaded()) {
            ItemStack stack = ElytraSlotCompat.getElytraItem(livingEntity);
            if (!stack.isEmpty()) {
                return stack;
            }
        }
        ItemStack stack = getArmorItem(livingEntity, EquipmentSlot.CHEST);
        return (stack.is(Items.ELYTRA) || stack.has(DataComponents.GLIDER)) ? stack : ItemStack.EMPTY;
    }
}
