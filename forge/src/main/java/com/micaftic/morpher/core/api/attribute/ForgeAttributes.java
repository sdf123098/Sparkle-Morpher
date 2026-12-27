package com.micaftic.morpher.core.api.attribute;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraftforge.common.ForgeMod;
import org.jetbrains.annotations.Nullable;

public final class ForgeAttributes {
    private ForgeAttributes() {
    }

    @Nullable
    public static Attribute blockReach() {
        return ForgeMod.BLOCK_REACH.get();
    }

    @Nullable
    public static Attribute entityReach() {
        return ForgeMod.ENTITY_REACH.get();
    }

    @Nullable
    public static Attribute swimSpeed() {
        return ForgeMod.SWIM_SPEED.get();
    }

    @Nullable
    public static Attribute entityGravity() {
        return ForgeMod.ENTITY_GRAVITY.get();
    }

    @Nullable
    public static Attribute stepHeightAddition() {
        return ForgeMod.STEP_HEIGHT_ADDITION.get();
    }

    @Nullable
    public static Attribute nametagDistance() {
        return ForgeMod.NAMETAG_DISTANCE.get();
    }

    public static double getValue(LivingEntity entity, @Nullable Attribute attribute, double defaultValue) {
        if (attribute == null || !entity.getAttributes().hasAttribute(attribute)) {
            return defaultValue;
        }
        return entity.getAttributeValue(attribute);
    }
}
