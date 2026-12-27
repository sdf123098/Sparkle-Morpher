package com.micaftic.morpher.core.api.config.fabric;

import com.micaftic.morpher.config.GeneralConfig;
import com.micaftic.morpher.core.api.config.ConfigSpec;
import com.micaftic.morpher.core.api.config.ConfigScope;
import net.minecraftforge.fml.config.ModConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SuppressWarnings("removal")
class ConfigRegistrationImplTest {
    @Test
    void mapsEveryStableScopeToTheCompatibilityType() {
        assertEquals(ModConfig.Type.CLIENT, ConfigRegistrationImpl.toLoaderType(ConfigScope.CLIENT));
        assertEquals(ModConfig.Type.COMMON, ConfigRegistrationImpl.toLoaderType(ConfigScope.LOCAL));
        assertEquals(ModConfig.Type.SERVER, ConfigRegistrationImpl.toLoaderType(ConfigScope.SYNCED));
        assertEquals(3, ConfigScope.values().length);
    }

    @Test
    void registrationBoundaryUnwrapsOnlyThisLoadersNeutralSpec() {
        ConfigSpec neutral = GeneralConfig.buildSpec();
        var nativeSpec = ConfigAccessImpl.unwrap(neutral);
        assertSame(nativeSpec, ConfigAccessImpl.unwrap(neutral));
        assertThrows(IllegalArgumentException.class, () -> ConfigAccessImpl.unwrap(new ConfigSpec() { }));
    }
}
