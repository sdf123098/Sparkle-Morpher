package com.micaftic.morpher.util;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;
import com.micaftic.morpher.client.render.BoneIds;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 本地设置文件（{@code local_model_settings.json}）不按名字数截断。
 *
 * <p>这份文件只在本机读写、从不上报文，原版 YSM 的本地 {@code MolangMemory} 同样没有名字上限；
 * 早先 {@code readValues} 恢复到 64 个就 break，于是 100+ 个 {@code v.roaming.*} 的模型只有前 64 个
 * 能恢复，GUI 写在后面的开关重启即丢。</p>
 */
class LocalModelSettingsStoreCapacityTest {

    private static final int NAMES = 100;

    @TempDir
    Path directory;

    @Test
    void persistsAndRestoresEveryNameBeyondTheWireWindow() throws Exception {
        Path file = directory.resolve("settings.json");
        Int2FloatOpenHashMap changes = new Int2FloatOpenHashMap();
        for (int i = 0; i < NAMES; i++) {
            changes.put(BoneIds.id(name(i)), i);
        }

        LocalModelSettingsStore.save(file, "model/a", changes);

        JsonObject saved = JsonParser.parseString(Files.readString(file)).getAsJsonObject()
                .getAsJsonObject("models").getAsJsonObject("model/a");
        assertEquals(NAMES, saved.entrySet().size(), "the local file must keep every written name");

        RoamingStruct restored = new RoamingStruct(42, null);
        LocalModelSettingsStore.restore(file, "model/a", restored);
        for (int i = 0; i < NAMES; i++) {
            assertEquals(i, restored.getProperty(BoneIds.id(name(i))), 0.001f,
                    "v.roaming." + name(i) + " must come back after a restart");
        }
    }

    @Test
    void queuedRestorationAlsoCarriesEveryName() {
        Path file = directory.resolve("settings.json");
        Int2FloatOpenHashMap changes = new Int2FloatOpenHashMap();
        for (int i = 0; i < NAMES; i++) {
            changes.put(BoneIds.id(name(i)), i);
        }
        LocalModelSettingsStore.save(file, "model/a", changes);

        RoamingStruct target = new RoamingStruct(42, null);
        Runnable restore = LocalModelSettingsStore.restoreTask(file, "model/a", target);
        restore.run();

        for (int i = 0; i < NAMES; i++) {
            assertEquals(i, target.getProperty(BoneIds.id(name(i))), 0.001f);
        }
    }

    private static String name(int index) {
        return "var" + index;
    }
}
