package com.micaftic.morpher.core.api.config.fabric;

import fuzs.forgeconfigapiport.fabric.api.forge.v4.ForgeConfigRegistry;
import com.micaftic.morpher.core.api.config.ConfigScope;
import net.minecraftforge.fml.config.IConfigSpec;
import net.minecraftforge.fml.config.ModConfig;

public final class ConfigRegistrationImpl {

    private ConfigRegistrationImpl() {
    }

    @SuppressWarnings("removal") // The 1.21.1 port still supplies Forge-format config specs.
    public static void register(String modId, ConfigScope scope, Object spec) {
        ForgeConfigRegistry.INSTANCE.register(modId, toLoaderType(scope), (IConfigSpec<?>) spec);
    }

    @SuppressWarnings("removal")
    static ModConfig.Type toLoaderType(ConfigScope scope) {
        return switch (scope) {
            case CLIENT -> ModConfig.Type.CLIENT;
            case LOCAL -> ModConfig.Type.COMMON;
            case SYNCED -> ModConfig.Type.SERVER;
        };
    }
}
