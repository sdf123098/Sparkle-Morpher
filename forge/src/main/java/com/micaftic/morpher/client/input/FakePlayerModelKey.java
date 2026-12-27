package com.micaftic.morpher.client.input;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.gui.FakePlayerManagerScreen;
import com.micaftic.morpher.util.InputUtil;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.client.event.InputEvent;

/** NeoForge 1.21.1 input adapter for the standalone fake-player manager. */
@Mod.EventBusSubscriber(modid = YesSteveModel.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class FakePlayerModelKey {

    private FakePlayerModelKey() {
    }

    public static void register() {
        // NeoForge discovers the handler through @EventBusSubscriber.
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (event.getAction() != 1 || event.getKey() != 89 || (event.getModifiers() & 1) == 0
                || !InputUtil.isPlayerReady()) {
            return;
        }
        if (!YesSteveModel.isAvailable()) {
            YesSteveModel.sendUnavailableMessage();
            return;
        }
        FakePlayerManagerScreen.open();
    }
}
