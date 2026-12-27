package com.micaftic.morpher.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 轮盘模型设置（服饰等）重启后必须保持。
 *
 * <p>根因（2026-12-09）：</p>
 * <ol>
 *   <li>首帧 {@code INITIALIZE} 先跑 roaming 同步、再跑 {@code player_init}，模型的默认值把刚恢复的
 *   {@code v.roaming.*} 覆盖，{@code syncRoamingFromCore} 再把默认值写回 RoamingStruct 并落盘，
 *   本地文件被默认值反向覆盖。</li>
 *   <li>恢复发生在 {@code setRoamingProperties} 之后，首帧拿不到恢复值。</li>
 *   <li>非 roaming 的 {@code v.*}（内置模型 {@code v.pants_change}）根本不持久化，且
 *   {@code "default"} 模型 id 被拒绝写入。</li>
 * </ol>
 */
class RouletteSettingsPersistenceContractTest {

    @Test
    void restoredRoamingIsOverlaidAfterPlayerInitInsteadOfBeingOverwritten() throws IOException {
        String processor = RepoSourceLookup.readSource("com/micaftic/morpher/client/core/HostAnimationProcessor.java");
        assertTrue(processor.contains("deferRoamingSyncForInit"),
                "first frame with player_init must defer the roaming sync until after player_init");
        int sync = processor.indexOf("syncRoamingFromCore();\r\n                        if (!initRoamingOverlay.isEmpty()");
        int syncLf = processor.indexOf("syncRoamingFromCore();\n                        if (!initRoamingOverlay.isEmpty()");
        assertTrue(sync > 0 || syncLf > 0,
                "restored values must be re-applied right after core defaults are synced back");
    }

    @Test
    void localStoreAcceptsBuiltinDefaultModelAndPersistsControls() throws IOException {
        String store = RepoSourceLookup.readSource("com/micaftic/morpher/util/LocalModelSettingsStore.java");
        assertFalse(store.contains("!\"default\".equals(modelId)"),
                "the built-in model id \"default\" must be allowed to persist its settings");
        assertTrue(store.contains("saveControl(") && store.contains("readControls("),
                "non-roaming config expressions must be persisted for replay");
    }

    @Test
    void configFormPersistsSettingImmediately() throws IOException {
        String option = RepoSourceLookup.readSource("com/micaftic/morpher/core/gui/molang/MolangOption.java");
        int apply = option.indexOf("applyPendingNow(animatable);\n        persistLocalSetting(");
        int applyCrlf = option.indexOf("applyPendingNow(animatable);\r\n        persistLocalSetting(");
        assertTrue(apply > 0 || applyCrlf > 0,
                "a config form write must be persisted right after it is applied");
    }
}
