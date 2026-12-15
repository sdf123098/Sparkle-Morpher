package com.micaftic.morpher.core.api.config.fabric;

import fuzs.forgeconfigapiport.fabric.api.v6.ConfigRegistry;
import fuzs.forgeconfigapiport.fabric.fml.config.ModConfig.Type;
import com.micaftic.morpher.core.api.config.ConfigScope;
import com.micaftic.morpher.core.api.config.ConfigSpec;

public final class ConfigRegistrationImpl {

    private ConfigRegistrationImpl() {
    }

    public static void register(String modId, ConfigScope scope, ConfigSpec spec) {
        ConfigRegistry.INSTANCE.register(modId, toLoaderType(scope), ConfigAccessImpl.unwrap(spec));
    }

    static Type toLoaderType(ConfigScope scope) {
        return switch (scope) {
            case CLIENT -> Type.CLIENT;
            case LOCAL -> Type.LOCAL;
            case SYNCED -> Type.SYNCED;
        };
    }
}
