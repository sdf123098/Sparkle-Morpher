package com.micaftic.morpher.event;

import com.micaftic.morpher.YesSteveModel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.ShieldBlockEvent;

public final class LivingEventBridge {
    private LivingEventBridge() {
    }

    public static void register() {
        MinecraftForge.EVENT_BUS.addListener(LivingEventBridge::onLivingShieldBlock);
        MinecraftForge.EVENT_BUS.addListener(LivingEventBridge::onLivingTick);
    }

    private static void onLivingShieldBlock(ShieldBlockEvent event) {
        if (!YesSteveModel.isAvailable()) {
            return;
        }
        if (event.getBlockedDamage() > 0.0f) {
            ServerLivingEventHooks.onShieldBlock(event.getEntity());
        }
    }

    private static void onLivingTick(LivingEvent.LivingTickEvent event) {
        if (!YesSteveModel.isAvailable()) {
            return;
        }
        LivingEntity livingEntity = event.getEntity();
        if (livingEntity != null) {
            ServerLivingEventHooks.onLivingTick(livingEntity);
        }
    }
}
