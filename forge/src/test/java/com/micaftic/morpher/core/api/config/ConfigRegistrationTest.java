package com.micaftic.morpher.core.api.config;

import com.micaftic.morpher.config.GeneralConfig;
import net.minecraftforge.fml.config.ModConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConfigRegistrationTest {
    @Test
    void mapsEveryStableScopeToTheLoaderType() {
        assertEquals(ModConfig.Type.CLIENT, ConfigRegistration.toLoaderType(ConfigScope.CLIENT));
        assertEquals(ModConfig.Type.COMMON, ConfigRegistration.toLoaderType(ConfigScope.LOCAL));
        assertEquals(ModConfig.Type.SERVER, ConfigRegistration.toLoaderType(ConfigScope.SYNCED));
        assertEquals(3, ConfigScope.values().length);
    }

    @Test
    void registrationBoundaryUnwrapsNeutralSpec() {
        ConfigSpec neutral = GeneralConfig.buildSpec();
        var nativeSpec = ConfigAccess.unwrap(neutral);
        assertSame(nativeSpec, ConfigAccess.unwrap(neutral));
        assertThrows(IllegalArgumentException.class, () -> ConfigAccess.unwrap(new ConfigSpec() { }));
    }
}
