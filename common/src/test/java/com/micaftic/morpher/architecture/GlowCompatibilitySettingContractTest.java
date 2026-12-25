package com.micaftic.morpher.architecture;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 光影发光兼容（Shader glow compatibility）UI 与配置标志的映射契约。
 *
 * <p>{@code DISABLE_MODEL_GLOW_IN_SHADERPACK} 是否定语义（true = 光影包激活时关闭模型发光），
 * 而设置页标签是正向的“光影发光兼容 / Shader glow compatibility”。该行必须使用
 * {@code invertedBool(...)}，使“显示开启”对应 {@code disableModelGlowInShaderpack=false}
 * （光影下保留发光）。误用普通 {@code bool(...)} 会让开关显示与真实渲染行为相反。</p>
 */
class GlowCompatibilitySettingContractTest {

    private static final String NEGATED_KEY = "GUI.SPARKLE_MORPHER.MODEL_PANEL.SETTING.SHADER_GLOW_COMPATIBILITY";
    private static final String FLAG = "GENERALCONFIG.DISABLE_MODEL_GLOW_IN_SHADERPACK";

    @Test
    void shaderGlowCompatibilityRowInvertsTheDisableFlag() throws Exception {
        String screenSource = RepoSourceLookup.readSource("com/micaftic/morpher/client/gui/ModernPlayerModelScreen.java");
        String lower = screenSource.toLowerCase(java.util.Locale.ROOT);
        String flag = FLAG.toLowerCase(java.util.Locale.ROOT);
        String key = NEGATED_KEY.toLowerCase(java.util.Locale.ROOT);

        int keyIndex = lower.indexOf(key);
        assertTrue(keyIndex >= 0, "settings UI must expose the shader glow compatibility option");
        int lineStart = lower.lastIndexOf('\n', keyIndex) + 1;
        int lineEnd = lower.indexOf('\n', keyIndex);
        String line = lower.substring(lineStart, lineEnd < 0 ? lower.length() : lineEnd);

        assertTrue(line.contains("invertedbool("),
                "shader glow compatibility must use invertedBool(...) because the stored flag is a negated disable flag");
        assertFalse(line.contains(" bool("),
                "shader glow compatibility must not bind a positive label directly to the negated DISABLE flag");
        assertTrue(line.contains(flag.toLowerCase(java.util.Locale.ROOT)),
                "the inverted row must bind GeneralConfig.DISABLE_MODEL_GLOW_IN_SHADERPACK");
    }

    @Test
    void invertedBoolStillStoresTheToggleReflexively() throws Exception {
        String screenSource = RepoSourceLookup.readSource("com/micaftic/morpher/client/gui/ModernPlayerModelScreen.java");
        assertTrue(screenSource.contains("private SettingRow invertedBool(ModelPanelState.SettingGroup group, String labelKey, ConfigValue<Boolean> value)"),
                "invertedBool helper must exist");
        int start = screenSource.indexOf("private SettingRow invertedBool(");
        int end = screenSource.indexOf("private SettingRow actionRow(", start);
        assertTrue(start >= 0 && end > start, "invertedBool helper body must be locatable");
        String body = screenSource.substring(start, end);
        assertTrue(body.contains("boolean current = !safeBool(value);"),
                "invertedBool must show the negated value");
        assertTrue(body.contains("value.set(!safeBool(value));"),
                "invertedBool must toggle the stored flag rather than writing the displayed value");
    }

    @Test
    void disableFlagKeepsItsOriginalNegatedDefault() throws Exception {
        String config = RepoSourceLookup.readSource("com/micaftic/morpher/config/GeneralConfig.java");
        assertTrue(java.util.regex.Pattern.compile("DISABLE_MODEL_GLOW_IN_SHADERPACK\\s*=\\s*builder\\.define\\(\\s*\"DisableModelGlowInShaderpack\"\\s*,\\s*true\\s*\\)").matcher(config).find(),
                "the TOML key must keep its historical name and default true (null-safe readers fall back to true)");
    }
}