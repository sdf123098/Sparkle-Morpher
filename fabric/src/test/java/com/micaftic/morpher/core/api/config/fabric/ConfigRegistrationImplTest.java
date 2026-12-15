package com.micaftic.morpher.core.api.config.fabric;

import com.micaftic.morpher.core.api.config.ConfigScope;
import net.minecraftforge.fml.config.ModConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SuppressWarnings("removal")
class ConfigRegistrationImplTest {
    @Test
    void mapsEveryStableScopeToTheCompatibilityType() {
        assertEquals(ModConfig.Type.CLIENT, ConfigRegistrationImpl.toLoaderType(ConfigScope.CLIENT));
        assertEquals(ModConfig.Type.COMMON, ConfigRegistrationImpl.toLoaderType(ConfigScope.LOCAL));
        assertEquals(ModConfig.Type.SERVER, ConfigRegistrationImpl.toLoaderType(ConfigScope.SYNCED));
        assertEquals(3, ConfigScope.values().length);
    }
}
