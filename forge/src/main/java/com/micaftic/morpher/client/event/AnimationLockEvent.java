package com.micaftic.morpher.client.event;

import com.micaftic.morpher.client.motion.ClientMotionSources;
import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.capability.PlayerCapability;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = YesSteveModel.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class AnimationLockEvent {
    private static boolean locked = false;
    private AnimationLockEvent() {}
    public static void register() {}
    @SubscribeEvent public static void onTick(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.START) return;
        LocalPlayer p; if (YesSteveModel.isAvailable() && !locked && (p = Minecraft.getInstance().player) != null && isMoving(p)) PlayerCapability.get(p).ifPresent(c -> { if (c.isModelSwitching()) { ClientMotionSources.stop(c); } });
    }
    public static boolean isMoving(LocalPlayer p) { Input i = p.input; return i != null && (Math.abs(i.leftImpulse) > 1e-5f || Math.abs(i.forwardImpulse) > 1e-5f || i.jumping || i.shiftKeyDown); }
    public static void toggleLock() { locked = !locked; } public static boolean isLocked() { return locked; }
}
