package com.micaftic.morpher.core.api.config;

import net.neoforged.fml.config.ModConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SuppressWarnings("removal")
class ConfigRegistrationTest {
    @Test
    void mapsEveryStableScopeToTheLoaderType() {
        assertEquals(ModConfig.Type.CLIENT, ConfigRegistration.toLoaderType(ConfigScope.CLIENT));
        assertEquals(ModConfig.Type.COMMON, ConfigRegistration.toLoaderType(ConfigScope.LOCAL));
        assertEquals(ModConfig.Type.SERVER, ConfigRegistration.toLoaderType(ConfigScope.SYNCED));
        assertEquals(3, ConfigScope.values().length);
    }
}
