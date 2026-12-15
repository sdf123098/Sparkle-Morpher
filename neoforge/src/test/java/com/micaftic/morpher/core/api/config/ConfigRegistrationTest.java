package com.micaftic.morpher.core.api.config;

import net.neoforged.fml.config.ModConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConfigRegistrationTest {
    @Test
    void mapsEveryStableScopeToTheLoaderType() {
        assertEquals(ModConfig.Type.CLIENT, ConfigRegistration.toLoaderType(ConfigScope.CLIENT));
        assertEquals(ModConfig.Type.LOCAL, ConfigRegistration.toLoaderType(ConfigScope.LOCAL));
        assertEquals(ModConfig.Type.SYNCED, ConfigRegistration.toLoaderType(ConfigScope.SYNCED));
        assertEquals(3, ConfigScope.values().length);
    }
}
