package com.micaftic.morpher.config;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.toml.TomlFormat;
import com.micaftic.morpher.client.action.ActionEngineMode;
import com.micaftic.morpher.core.api.config.ConfigSpec;
import com.micaftic.morpher.core.api.config.ConfigValue;
import com.micaftic.morpher.core.api.config.fabric.ConfigAccessImpl;
import com.micaftic.morpher.core.gui.Option;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import net.minecraftforge.common.ForgeConfigSpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigAccessValueTest {
    private static final boolean[] DEVELOPMENT = {false};
    private static final FabricLauncher TEST_LAUNCHER = createLauncher();
    private static FabricLauncher previousLauncher;

    @AfterAll
    static void restoreLauncher() throws Exception {
        for (Field field : GeneralConfig.class.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isFinal(field.getModifiers())
                    && ConfigValue.class.isAssignableFrom(field.getType())) {
                field.set(null, null);
            }
        }
        if (previousLauncher != TEST_LAUNCHER && FabricLauncherBase.getLauncher() == TEST_LAUNCHER) {
            Field field = FabricLauncherBase.class.getDeclaredField("launcher");
            field.setAccessible(true);
            field.set(null, previousLauncher);
        }
    }

    @Test
    void builtSchemaMatchesNativeBaselineGolden() throws Exception {
        ForgeConfigSpec nativeSpec = ConfigAccessImpl.unwrap(GeneralConfig.buildSpec());
        String expected;
        try (InputStream input = ConfigAccessValueTest.class.getResourceAsStream("config_spec_golden_1_21_1.txt")) {
            assertNotNull(input, "pre-migration native schema baseline must be present");
            expected = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(expected, canonical(nativeSpec), "keys, order, defaults, comments, types and ranges must match native baseline");
    }

    @Test
    void wrappersPassThroughNotLoadedFallbacks() {
        installLauncher(true);
        GeneralConfig.buildSpec();
        assertThrows(IllegalStateException.class, () -> GeneralConfig.USE_GPU_RENDERER.get());
        assertFalse(GeneralConfig.safeGet(GeneralConfig.USE_GPU_RENDERER, false));
        assertEquals(GeneralConfig.NativeSimdPolicy.OFF,
                GeneralConfig.safeGet(GeneralConfig.NATIVE_SIMD_POLICY, GeneralConfig.NativeSimdPolicy.OFF));
        assertFalse(GeneralConfig.safeGet((ConfigValue<Boolean>) null, false));
        assertTrue(GeneralConfig.safeGet((ConfigValue<Boolean>) null, true));

        installLauncher(false);
        assertTrue(GeneralConfig.USE_GPU_RENDERER.get(),
                "the Fabric v4 port returns declared defaults in non-development runtime when unloaded");
        assertEquals(100.0d, GeneralConfig.SOUND_VOLUME.get());
    }

    @Test
    void wrappersDelegateGetSetSaveToNativeConfig() throws Exception {
        Path configFile = Files.createTempFile("spm-fabric-config-values-", ".toml");
        installLauncher(true);
        try (CommentedFileConfig storage = CommentedFileConfig.builder(configFile, TomlFormat.instance()).sync().build()) {
            ConfigSpec neutral = GeneralConfig.buildSpec();
            ForgeConfigSpec nativeSpec = ConfigAccessImpl.unwrap(neutral);
            nativeSpec.correct(storage);
            nativeSpec.acceptConfig(storage);
            assertTrue(nativeSpec.isLoaded());

            assertTrue(GeneralConfig.USE_GPU_RENDERER.get());
            assertEquals(100.0d, GeneralConfig.SOUND_VOLUME.get());
            assertEquals("0.0.0.0:26437", GeneralConfig.PEER_LISTENERS.get());
            assertEquals(GeneralConfig.CardAnimationMode.HOVER_ONLY, GeneralConfig.CARD_ANIMATION_MODE.get());
            assertEquals(10, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getX());

            GeneralConfig.USE_GPU_RENDERER.set(false);
            assertFalse(GeneralConfig.USE_GPU_RENDERER.get());
            assertEquals("", Files.readString(configFile), "set() must not save");
            GeneralConfig.USE_GPU_RENDERER.save();
            String firstSave = Files.readString(configFile);
            assertTrue(firstSave.contains("UseGpuRenderer = false"), firstSave);

            GeneralConfig.SOUND_VOLUME.set(42.5d);
            GeneralConfig.SOUND_VOLUME.save();
            assertEquals(42.5d, GeneralConfig.SOUND_VOLUME.get());
            GeneralConfig.MAX_CACHED_GPU_MODELS.set(9);
            GeneralConfig.MAX_CACHED_GPU_MODELS.save();
            assertEquals(9, GeneralConfig.MAX_CACHED_GPU_MODELS.get());
            GeneralConfig.CARD_ANIMATION_MODE.set(GeneralConfig.CardAnimationMode.ALL);
            GeneralConfig.CARD_ANIMATION_MODE.save();
            assertEquals(GeneralConfig.CardAnimationMode.ALL, GeneralConfig.CARD_ANIMATION_MODE.get());
            GeneralConfig.ACTION_ENGINE_MODE.set(ActionEngineMode.LEGACY);
            GeneralConfig.ACTION_ENGINE_MODE.save();
            assertEquals(ActionEngineMode.LEGACY, GeneralConfig.ACTION_ENGINE_MODE.get());
            GeneralConfig.PEER_LISTENERS.set("127.0.0.1:45678");
            GeneralConfig.PEER_LISTENERS.save();
            assertEquals("127.0.0.1:45678", GeneralConfig.PEER_LISTENERS.get());

            ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.set(12, 14, 55.5f, 21.25f);
            ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.save();
            assertEquals(12, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getX());
            assertEquals(14, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getY());
            assertEquals(55.5f, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getScale());
            assertEquals(21.25f, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getYaw());

            Option<Boolean> option = Option.ofBoolean("probe", GeneralConfig.USE_GPU_RENDERER);
            option.setPending(true);
            assertFalse(GeneralConfig.USE_GPU_RENDERER.get(), "pending UI state must not write config");
            option.applyNow();
            assertTrue(GeneralConfig.USE_GPU_RENDERER.get());
            String saved = Files.readString(configFile);
            assertTrue(saved.contains("UseGpuRenderer = true"), "applyNow must persist through the saver");
            assertTrue(saved.contains("SoundVolume = 42.5"));
            assertTrue(saved.contains("MaxCachedGpuModels = 9"));
            assertTrue(saved.contains("PeerModelListeners = \"127.0.0.1:45678\""));
            assertTrue(saved.contains("PlayerPosX = 12"));
            assertTrue(saved.contains("PlayerYawOffset = 21.25"));
        } finally {
            Files.deleteIfExists(configFile);
        }
    }

    /** Minimal Fabric loader surface needed by the v4 port's ConfigValue.get() environment check. */
    private static void installLauncher(boolean development) {
        DEVELOPMENT[0] = development;
        if (FabricLauncherBase.getLauncher() != TEST_LAUNCHER) {
            previousLauncher = FabricLauncherBase.getLauncher();
            FabricLauncherBase.setLauncher(TEST_LAUNCHER);
        }
    }

    private static FabricLauncher createLauncher() {
        return (FabricLauncher) Proxy.newProxyInstance(
                FabricLauncher.class.getClassLoader(),
                new Class<?>[]{FabricLauncher.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isDevelopment" -> DEVELOPMENT[0];
                    case "toString" -> "spm-test-fabric-launcher";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return '\0';
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == double.class) {
            return 0d;
        }
        return null;
    }

    private static String canonical(ForgeConfigSpec spec) {
        StringBuilder out = new StringBuilder("sparkle_morpher native config schema v1\n");
        appendValues(out, spec, spec.getValues(), spec.getSpec(), new ArrayList<>());
        return out.toString();
    }

    private static void appendValues(StringBuilder out, ForgeConfigSpec spec,
                                     UnmodifiableConfig values, UnmodifiableConfig valueSpecs,
                                     List<String> path) {
        for (UnmodifiableConfig.Entry entry : values.entrySet()) {
            String name = entry.getKey();
            Object value = entry.getValue();
            path.add(name);
            if (value instanceof UnmodifiableConfig nested) {
                UnmodifiableConfig nestedSpecs = (UnmodifiableConfig) valueSpecs.get(name);
                String levelComment = spec.getLevelComment(List.copyOf(path));
                out.append("GROUP ").append(String.join(".", path))
                        .append(" | levelComment=").append(escaped(levelComment)).append('\n');
                appendValues(out, spec, nested, nestedSpecs, path);
            } else if (value instanceof ForgeConfigSpec.ConfigValue<?> configValue) {
                ForgeConfigSpec.ValueSpec valueSpec = (ForgeConfigSpec.ValueSpec) valueSpecs.get(name);
                Object defaultValue = configValue.getDefault();
                String range = "<none>";
                if (valueSpec.getRange() != null) {
                    Object r = valueSpec.getRange();
                    try {
                        var minM = r.getClass().getMethod("getMin");
                        var maxM = r.getClass().getMethod("getMax");
                        var clsM = r.getClass().getMethod("getClazz");
                        minM.setAccessible(true);
                        maxM.setAccessible(true);
                        clsM.setAccessible(true);
                        range = minM.invoke(r) + ".." + maxM.invoke(r)
                                + " (" + ((Class<?>) clsM.invoke(r)).getName() + ")";
                    } catch (ReflectiveOperationException e) {
                        range = r.toString();
                    }
                }
                out.append("VALUE ").append(String.join(".", path))
                        .append(" | nativeValueClass=").append(configValue.getClass().getName())
                        .append(" | default=").append(escaped(String.valueOf(defaultValue)))
                        .append(" | defaultClass=").append(defaultValue == null ? "<null>" : defaultValue.getClass().getName())
                        .append(" | comment=").append(escaped(valueSpec.getComment()))
                        .append(" | range=").append(range)
                        .append(" | declaredClass=").append(valueSpec.getClazz().getName())
                        .append('\n');
            } else {
                throw new IllegalStateException("Unknown native config value at " + String.join(".", path) + ": " + value);
            }
            path.remove(path.size() - 1);
        }
    }

    private static String escaped(String value) {
        if (value == null) {
            return "<null>";
        }
        return value.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r");
    }
}
