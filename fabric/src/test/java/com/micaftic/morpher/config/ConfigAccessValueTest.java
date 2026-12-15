package com.micaftic.morpher.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.micaftic.morpher.client.action.ActionEngineMode;
import com.micaftic.morpher.core.api.config.ConfigSpec;
import com.micaftic.morpher.core.api.config.ConfigValue;
import com.micaftic.morpher.core.api.config.fabric.ConfigAccessImpl;
import com.micaftic.morpher.core.gui.Option;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigAccessValueTest {
    @Test
    void builtSchemaMatchesNativeBaselineGolden() throws Exception {
        ConfigSpec neutral = GeneralConfig.buildSpec();
        ModConfigSpec nativeSpec = ConfigAccessImpl.unwrap(neutral);
        String expected;
        try (InputStream input = ConfigAccessValueTest.class.getResourceAsStream("config_spec_golden_26_1_2.txt")) {
            expected = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(expected, canonical(nativeSpec), "keys, order, defaults, comments, types and ranges must match native baseline");
    }

    @Test
    void unwrapRejectsForeignSpec() {
        assertThrows(IllegalArgumentException.class, () -> ConfigAccessImpl.unwrap(new ConfigSpec() { }));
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
    void wrappersDelegateGetSetSaveToNativeConfig() {
        ConfigSpec neutral = GeneralConfig.buildSpec();
        ModConfigSpec nativeSpec = ConfigAccessImpl.unwrap(neutral);
        CommentedConfig storage = CommentedConfig.inMemory();
        FakeLoadedConfig loaded = new FakeLoadedConfig(storage);
        nativeSpec.acceptConfig(loaded);
        assertTrue(nativeSpec.isLoaded());
        loaded.saves = 0;

        assertTrue(GeneralConfig.USE_GPU_RENDERER.get());
        assertEquals(100.0d, GeneralConfig.SOUND_VOLUME.get());
        assertEquals("0.0.0.0:26437", GeneralConfig.PEER_LISTENERS.get());
        assertEquals(GeneralConfig.CardAnimationMode.HOVER_ONLY, GeneralConfig.CARD_ANIMATION_MODE.get());
        assertEquals(10, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getX());

        GeneralConfig.USE_GPU_RENDERER.set(false);
        assertEquals(0, loaded.saves, "set() must not auto-save");
        assertFalse(GeneralConfig.USE_GPU_RENDERER.get());
        GeneralConfig.USE_GPU_RENDERER.save();
        assertEquals(1, loaded.saves);

        GeneralConfig.SOUND_VOLUME.set(42.5d);
        GeneralConfig.SOUND_VOLUME.save();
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
        ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.save();
        assertEquals(12, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getX());
        assertEquals(14, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getY());
        assertEquals(55.5f, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getScale());
        assertEquals(21.25f, ExtraPlayerRenderConfig.CLASSIC_HUD_LAYOUT.getYaw());

        Option<Boolean> option = Option.ofBoolean("probe", GeneralConfig.USE_GPU_RENDERER);
        loaded.saves = 0;
        option.setPending(true);
        assertEquals(0, loaded.saves);
        option.applyNow();
        assertEquals(1, loaded.saves);
        assertTrue(GeneralConfig.USE_GPU_RENDERER.get());
    }

    private static final class FakeLoadedConfig implements IConfigSpec.ILoadedConfig {
        private final CommentedConfig config;
        private int saves;

        private FakeLoadedConfig(CommentedConfig config) {
            this.config = config;
        }

        @Override
        public CommentedConfig config() {
            return config;
        }

        @Override
        public void save() {
            saves++;
        }
    }

    private static String canonical(ModConfigSpec spec) {
        StringBuilder out = new StringBuilder();
        canonical(out, "", spec.getValues());
        return out.toString();
    }

    private static void canonical(StringBuilder out, String prefix, com.electronwill.nightconfig.core.UnmodifiableConfig config) {
        for (com.electronwill.nightconfig.core.UnmodifiableConfig.Entry entry : config.entrySet()) {
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            Object entryValue = entry.getValue();
            if (entryValue instanceof com.electronwill.nightconfig.core.UnmodifiableConfig nested) {
                canonical(out, path, nested);
            } else if (entryValue instanceof ModConfigSpec.ConfigValue<?> value) {
                ModConfigSpec.ValueSpec valueSpec = value.getSpec();
                String comment = valueSpec.getComment();
                String escaped = comment == null ? "<null>" : comment.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r");
                String range = "<none>";
                if (valueSpec.getRange() != null) range = valueSpec.getRange().getMin() + ".." + valueSpec.getRange().getMax();
                out.append(path).append(" | ").append(value.getClass().getSimpleName())
                        .append(" | default=").append(value.getDefault())
                        .append(" | comment=").append(escaped)
                        .append(" | range=").append(range)
                        .append(" | class=").append(valueSpec.getClazz().getName()).append('\n');
            } else {
                out.append(path).append(" | UNKNOWN ").append(entryValue).append('\n');
            }
        }
    }
}
