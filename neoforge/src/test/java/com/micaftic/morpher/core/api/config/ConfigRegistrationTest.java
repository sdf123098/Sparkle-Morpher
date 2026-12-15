package com.micaftic.morpher.core.api.config;

import com.micaftic.morpher.config.GeneralConfig;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforgespi.language.IModInfo;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SuppressWarnings("removal")
class ConfigRegistrationTest {
    @Test
    void mapsEveryStableScopeToTheLoaderType() {
        assertEquals(ModConfig.Type.CLIENT, ConfigRegistration.toLoaderType(ConfigScope.CLIENT));
        assertEquals(ModConfig.Type.COMMON, ConfigRegistration.toLoaderType(ConfigScope.LOCAL));
        assertEquals(ModConfig.Type.SERVER, ConfigRegistration.toLoaderType(ConfigScope.SYNCED));
        assertEquals(3, ConfigScope.values().length);
    }

    @Test
    void registrationBoundaryUnwrapsNeutralSpecForEarlyContainerRegistration() {
        ConfigSpec neutral = GeneralConfig.buildSpec();
        var nativeSpec = ConfigAccess.unwrap(neutral);
        assertSame(nativeSpec, ConfigAccess.unwrap(neutral));
        assertThrows(IllegalArgumentException.class, () -> ConfigAccess.unwrap(new ConfigSpec() { }));

        IConfigSpec[] capturedSpec = new IConfigSpec[1];
        ModConfig.Type[] capturedType = new ModConfig.Type[1];
        IModInfo modInfo = (IModInfo) Proxy.newProxyInstance(
                IModInfo.class.getClassLoader(),
                new Class<?>[]{IModInfo.class},
                (proxy, method, args) -> method.getName().equals("getModId") ? "sparkle_morpher" : null);
        ModContainer container = new ModContainer(modInfo) {
            @Override
            public IEventBus getEventBus() {
                return null;
            }

            @Override
            public void registerConfig(ModConfig.Type type, IConfigSpec spec) {
                capturedType[0] = type;
                capturedSpec[0] = spec;
            }
        };
        ConfigRegistration.register(container, ConfigScope.CLIENT, neutral);
        assertEquals(ModConfig.Type.CLIENT, capturedType[0]);
        assertSame(nativeSpec, capturedSpec[0]);
    }
}
