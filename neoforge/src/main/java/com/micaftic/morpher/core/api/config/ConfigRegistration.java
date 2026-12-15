package com.micaftic.morpher.core.api.config;

import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.fml.config.ModConfig;

public final class ConfigRegistration {
    private static ModContainer container;

    private ConfigRegistration() {
    }

    public static void setContainer(ModContainer modContainer) {
        container = modContainer;
    }

    public static void register(String modId, ConfigScope scope, Object spec) {
        if (container != null && spec instanceof IConfigSpec configSpec) {
            container.registerConfig(toLoaderType(scope), configSpec);
        }
    }

    static ModConfig.Type toLoaderType(ConfigScope scope) {
        return switch (scope) {
            case CLIENT -> ModConfig.Type.CLIENT;
            case LOCAL -> ModConfig.Type.COMMON;
            case SYNCED -> ModConfig.Type.SERVER;
        };
    }
}
