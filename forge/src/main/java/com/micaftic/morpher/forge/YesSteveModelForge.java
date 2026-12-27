package com.micaftic.morpher.forge;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.config.GeneralConfig;
import com.micaftic.morpher.core.api.config.ConfigRegistration;
import com.micaftic.morpher.core.api.config.ConfigScope;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod(YesSteveModel.MOD_ID)
public final class YesSteveModelForge {

    public YesSteveModelForge() {
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();
        // Register configs in constructor so they're available before any events fire
        ConfigRegistration.register(YesSteveModel.MOD_ID, ConfigScope.CLIENT, GeneralConfig.buildSpec());

        YesSteveModel.registerModBusEvents(modEventBus);
        PeerLanNetworking.register();

        modEventBus.addListener(YesSteveModelForge::onCommonSetup);
        DistExecutor.safeRunWhenOn(Dist.CLIENT, () -> () -> YesSteveModelForgeClient.bootstrap(modEventBus));
    }

    private static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(YesSteveModel::init);
    }
}
