package com.micaftic.morpher.core.api.config;

import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;

public final class ConfigRegistration {
    private ConfigRegistration() {
    }

    public static void register(String modId, ConfigScope scope, ConfigSpec spec) {
        ModLoadingContext.get().registerConfig(toLoaderType(scope), ConfigAccess.unwrap(spec));
    }

    static ModConfig.Type toLoaderType(ConfigScope scope) {
        return switch (scope) {
            case CLIENT -> ModConfig.Type.CLIENT;
            case LOCAL -> ModConfig.Type.COMMON;
            case SYNCED -> ModConfig.Type.SERVER;
        };
    }
}
