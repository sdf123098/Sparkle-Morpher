package com.micaftic.morpher.core.api.config.fabric;

import fuzs.forgeconfigapiport.fabric.api.v5.ConfigRegistry;
import com.micaftic.morpher.core.api.config.ConfigScope;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.fml.config.ModConfig.Type;

public final class ConfigRegistrationImpl {

    private ConfigRegistrationImpl() {
    }

    public static void register(String modId, ConfigScope scope, Object spec) {
        ConfigRegistry.INSTANCE.register(modId, toLoaderType(scope), (IConfigSpec) spec);
    }

    static Type toLoaderType(ConfigScope scope) {
        return switch (scope) {
            case CLIENT -> Type.CLIENT;
            case LOCAL -> Type.COMMON;
            case SYNCED -> Type.SERVER;
        };
    }
}
