package com.micaftic.morpher.core.api.config.fabric;

import com.micaftic.morpher.core.api.config.ConfigScope;
import fuzs.forgeconfigapiport.fabric.fml.config.ModConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConfigRegistrationImplTest {
    @Test
    void mapsEveryStableScopeToTheCompatibilityType() {
        assertEquals(ModConfig.Type.CLIENT, ConfigRegistrationImpl.toLoaderType(ConfigScope.CLIENT));
        assertEquals(ModConfig.Type.LOCAL, ConfigRegistrationImpl.toLoaderType(ConfigScope.LOCAL));
        assertEquals(ModConfig.Type.SYNCED, ConfigRegistrationImpl.toLoaderType(ConfigScope.SYNCED));
        assertEquals(3, ConfigScope.values().length);
    }
}
