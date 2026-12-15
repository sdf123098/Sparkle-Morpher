package com.micaftic.morpher.core.compat.cosmeticarmorreworked.fabric;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class CosmeticArmorHelperImpl {

    private CosmeticArmorHelperImpl() {
    }

    public static ItemStack getArmorItem(LivingEntity entity, EquipmentSlot slot) {
        return entity.getItemBySlot(slot);
    }

    /**
     * Chest item that grants gliding.
     *
     * <p>Both the vanilla elytra item and the {@code GLIDER} data component must be accepted, and
     * the two loaders must agree: models branch on {@code ysm.has_elytra} to unfold their wings, so
     * a miss here silently keeps the wings hidden forever. The NeoForge side already checks both;
     * checking only {@code GLIDER} here dropped elytras whose glide flag is carried by the item
     * identity (and mod-provided gliders that do not set the component).</p>
     */
    public static ItemStack getElytraItem(LivingEntity livingEntity) {
        ItemStack chest = livingEntity.getItemBySlot(EquipmentSlot.CHEST);
        if (chest.isEmpty()) {
            return ItemStack.EMPTY;
        }
        return chest.is(Items.ELYTRA) || chest.has(DataComponents.GLIDER) ? chest : ItemStack.EMPTY;
    }
}
