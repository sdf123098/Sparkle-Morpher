package com.micaftic.morpher.core.api.config;

import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.config.ModConfig;

public final class ConfigRegistration {
    private ConfigRegistration() {}

    public static void register(String modId, ConfigScope scope, ConfigSpec spec) {
        ModContainer container = ModList.get().getModContainerById(modId).orElseThrow();
        register(container, scope, spec);
    }

    public static void register(ModContainer container, ConfigScope scope, ConfigSpec spec) {
        container.registerConfig(toLoaderType(scope), ConfigAccess.unwrap(spec));
    }

    static ModConfig.Type toLoaderType(ConfigScope scope) {
        return switch (scope) {
            case CLIENT -> ModConfig.Type.CLIENT;
            case LOCAL -> ModConfig.Type.COMMON;
            case SYNCED -> ModConfig.Type.SERVER;
        };
    }
}
