package com.micaftic.morpher.core.api.config;

import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class ConfigRegistration {
    private ConfigRegistration() {}

    public static void register(String modId, ConfigScope scope, Object spec) {
        ModContainer container = ModList.get().getModContainerById(modId).orElseThrow();
        register(container, scope, spec);
    }

    public static void register(ModContainer container, ConfigScope scope, Object spec) {
        container.registerConfig(toLoaderType(scope), (ModConfigSpec) spec);
    }

    static ModConfig.Type toLoaderType(ConfigScope scope) {
        return switch (scope) {
            case CLIENT -> ModConfig.Type.CLIENT;
            case LOCAL -> ModConfig.Type.COMMON;
            case SYNCED -> ModConfig.Type.SERVER;
        };
    }
}
