package com.micaftic.morpher.core.api.config.fabric;

import com.micaftic.morpher.core.api.config.ConfigScope;
import com.micaftic.morpher.core.api.config.ConfigSpec;
import fuzs.forgeconfigapiport.api.config.v2.ForgeConfigRegistry;
import net.minecraftforge.fml.config.ModConfig;

public final class ConfigRegistrationImpl {

    private ConfigRegistrationImpl() {
    }

    public static void register(String modId, ConfigScope scope, ConfigSpec spec) {
        ForgeConfigRegistry.INSTANCE.register(modId, toLoaderType(scope), ConfigAccessImpl.unwrap(spec));
    }

    static ModConfig.Type toLoaderType(ConfigScope scope) {
        return switch (scope) {
            case CLIENT -> ModConfig.Type.CLIENT;
            case LOCAL -> ModConfig.Type.COMMON;
            case SYNCED -> ModConfig.Type.SERVER;
        };
    }
}
