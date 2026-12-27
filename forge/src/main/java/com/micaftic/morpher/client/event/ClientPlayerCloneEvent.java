package com.micaftic.morpher.client.event;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.capability.PlayerCapability;
import com.micaftic.morpher.client.ClientModelManager;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import com.micaftic.morpher.core.api.capability.CapabilityLifecycle;

@Mod.EventBusSubscriber(modid = YesSteveModel.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientPlayerCloneEvent {
    private ClientPlayerCloneEvent() {}
    @SubscribeEvent public static void onClone(net.minecraftforge.client.event.ClientPlayerNetworkEvent.Clone event) {
        if (!YesSteveModel.isAvailable()) return;
        CapabilityLifecycle.revive(event.getOldPlayer());
        PlayerCapability.get(event.getOldPlayer()).ifPresent(c -> PlayerCapability.get(event.getNewPlayer()).ifPresent(n -> n.copyFrom(c)));
        CapabilityLifecycle.invalidate(event.getOldPlayer());
        ClientModelManager.restorePersistedModelSelection();
    }
}
