package com.micaftic.morpher.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.micaftic.morpher.client.action.ActionEngineMode;
import com.micaftic.morpher.core.api.config.ConfigAccess;
import com.micaftic.morpher.core.api.config.ConfigSpec;
import com.micaftic.morpher.core.api.config.ConfigValue;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.config.IConfigSpec;
import net.minecraftforge.common.ForgeConfigSpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigAccessValueTest {
    @AfterAll
    static void resetStaticConfigHandles() throws Exception {
        for (Field field : GeneralConfig.class.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isFinal(field.getModifiers())
                    && ConfigValue.class.isAssignableFrom(field.getType())) {
                field.set(null, null);
            }
        }
    }

    @Test
    void builtSchemaMatchesNativeBaselineGolden() throws Exception {
        ForgeConfigSpec nativeSpec = ConfigAccess.unwrap(GeneralConfig.buildSpec());
        String expected;
        try (InputStream input = ConfigAccessValueTest.class.getResourceAsStream("config_spec_golden_1_21_1.txt")) {
            assertNotNull(input, "pre-migration native schema baseline must be present");
            expected = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(expected, canonical(nativeSpec), "keys, order, defaults, comments, types and ranges must match native baseline");
    }

    @Test
    void wrappersPassThroughNotLoadedFallbacks() {
        GeneralConfig.buildSpec();
        assertThrows(IllegalStateException.class, () -> GeneralConfig.USE_GPU_RENDERER.get());
        assertFalse(GeneralConfig.safeGet(GeneralConfig.USE_GPU_RENDERER, false));
        assertEquals(GeneralConfig.NativeSimdPolicy.OFF,
                GeneralConfig.safeGet(GeneralConfig.NATIVE_SIMD_POLICY, GeneralConfig.NativeSimdPolicy.OFF));
        assertFalse(GeneralConfig.safeGet((ConfigValue<Boolean>) null, false));
        assertTrue(GeneralConfig.safeGet((ConfigValue<Boolean>) null, true));
    }

    @Test
    void wrappersDelegateGetSetToNativeConfig() throws Exception {
        ConfigSpec neutral = GeneralConfig.buildSpec();
        ForgeConfigSpec nativeSpec = ConfigAccess.unwrap(neutral);
        CommentedConfig storage = CommentedConfig.inMemory();
        nativeSpec.correct(storage);
        nativeSpec.setConfig(storage);
        assertTrue(nativeSpec.isLoaded());

        assertTrue(GeneralConfig.USE_GPU_RENDERER.get());
        assertEquals(100.0d, GeneralConfig.SOUND_VOLUME.get());
        assertEquals("0.0.0.0:26437", GeneralConfig.PEER_LISTENERS.get());
        assertEquals(GeneralConfig.CardAnimationMode.HOVER_ONLY, GeneralConfig.CARD_ANIMATION_MODE.get());
        assertEquals(10, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getX());

        GeneralConfig.USE_GPU_RENDERER.set(false);
        assertFalse(GeneralConfig.USE_GPU_RENDERER.get());
        GeneralConfig.SOUND_VOLUME.set(42.5d);
        assertEquals(42.5d, GeneralConfig.SOUND_VOLUME.get());
        GeneralConfig.MAX_CACHED_GPU_MODELS.set(9);
        assertEquals(9, GeneralConfig.MAX_CACHED_GPU_MODELS.get());
        GeneralConfig.CARD_ANIMATION_MODE.set(GeneralConfig.CardAnimationMode.ALL);
        assertEquals(GeneralConfig.CardAnimationMode.ALL, GeneralConfig.CARD_ANIMATION_MODE.get());
        GeneralConfig.ACTION_ENGINE_MODE.set(ActionEngineMode.LEGACY);
        assertEquals(ActionEngineMode.LEGACY, GeneralConfig.ACTION_ENGINE_MODE.get());
        GeneralConfig.PEER_LISTENERS.set("127.0.0.1:45678");
        assertEquals("127.0.0.1:45678", GeneralConfig.PEER_LISTENERS.get());

        ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.set(12, 14, 55.5f, 21.25f);
        assertEquals(12, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getX());
        assertEquals(14, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getY());
        assertEquals(55.5f, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getScale());
        assertEquals(21.25f, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getYaw());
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
