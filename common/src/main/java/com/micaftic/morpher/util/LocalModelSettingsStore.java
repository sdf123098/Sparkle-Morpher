package com.micaftic.morpher.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;
import com.micaftic.morpher.client.render.BoneIds;
import com.micaftic.morpher.core.architectury.platform.Platform;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Persists local-player roaming model settings independently from a server's player data.
 * This lets the same settings follow the player when a proxy moves them between subservers.
 *
 * <p>本文件的读写都<b>不</b>按名字数截断：原版 YSM 的 {@code MAX_ROAMING_VARIABLES=64} 只用于
 * 网络报文校验（{@code ProtocolLimits}），本地 {@code MolangMemory} 没有名字上限，这个 JSON 也只在本机
 * 读写、从不上报文。早先 {@code readValues} 恢复到 64 个就 break，导致临战爱丽丝这类 100+ 个
 * {@code v.roaming.*} 的模型只有前 64 个能恢复，GUI 写在后面的开关重启就丢（「切了又变回去」）。
 * 发布侧的 64 窗口在 {@code RoamingPublishWindow}，那里截断会留 WARN。</p>
 */
public final class LocalModelSettingsStore {

    private static final String MODELS = "models";
    private static final String TEXTURES = "textures";
    private static final String CONTROLS = "controls";
    private static final int MAX_CONTROL_TEXT_LENGTH = 2048;
    private static final Object LOCK = new Object();

    private LocalModelSettingsStore() {
    }

    private static Path file() {
        return Platform.getConfigFolder().resolve(YesSteveModel.MOD_ID).resolve("local_model_settings.json");
    }

    /** Queue after PLAYER_INIT; absent settings need no action or animation-cache invalidation. */
    @Nullable
    public static Runnable restoreTask(String modelId, RoamingStruct target) {
        return restoreTask(file(), modelId, target);
    }

    @Nullable
    static Runnable restoreTask(Path file, String modelId, RoamingStruct target) {
        if (target == null) return null;
        Map<String, Float> saved = readValues(file, modelId);
        if (saved.isEmpty()) return null;
        return () -> applyValues(saved, target);
    }

    public static void restore(String modelId, RoamingStruct target) {
        restore(file(), modelId, target);
    }

    static void restore(Path file, String modelId, RoamingStruct target) {
        if (target != null) applyValues(readValues(file, modelId), target);
    }

    private static void applyValues(Map<String, Float> saved, RoamingStruct target) {
        saved.forEach((name, value) -> target.putProperty(BoneIds.id(name), value));
    }

    private static Map<String, Float> readValues(Path file, String modelId) {
        if (!isValidModelId(modelId)) return Map.of();
        synchronized (LOCK) {
            JsonObject models = getOrCreateObject(readRoot(file), MODELS);
            JsonElement modelElement = models.get(modelId);
            if (modelElement == null || !modelElement.isJsonObject()) {
                return Map.of();
            }
            Map<String, Float> saved = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : modelElement.getAsJsonObject().entrySet()) {
                String variableName = entry.getKey();
                if (!isValidVariableName(variableName)) {
                    continue;
                }
                try {
                    float value = entry.getValue().getAsFloat();
                    if (Float.isFinite(value)) {
                        saved.put(variableName, value);
                    }
                } catch (RuntimeException ignored) {
                    // Ignore a single malformed value without discarding other saved settings.
                }
            }
            return Map.copyOf(saved);
        }
    }

    public static void save(String modelId, Int2FloatMap changedVariables) {
        save(file(), modelId, changedVariables);
    }

    public static void savePending(String modelId, RoamingStruct source) {
        savePending(file(), modelId, source);
    }

    static void savePending(Path file, String modelId, RoamingStruct source) {
        if (isValidModelId(modelId) && source != null && source.hasPendingChanges()) {
            save(file, modelId, source.consumePendingBoneData().changedVariables());
        }
    }

    static void save(Path file, String modelId, Int2FloatMap changedVariables) {
        if (!isValidModelId(modelId) || changedVariables == null || changedVariables.isEmpty()) {
            return;
        }
        synchronized (LOCK) {
            JsonObject root = readRoot(file);
            JsonObject models = getOrCreateObject(root, MODELS);
            JsonObject model = getOrCreateObject(models, modelId);
            boolean changed = false;
            for (Int2FloatMap.Entry entry : changedVariables.int2FloatEntrySet()) {
                String variableName = BoneIds.name(entry.getIntKey());
                float value = entry.getFloatValue();
                if (isValidVariableName(variableName) && Float.isFinite(value)) {
                    JsonElement existing = model.get(variableName);
                    boolean same = false;
                    if (existing != null && existing.isJsonPrimitive() && existing.getAsJsonPrimitive().isNumber()) {
                        try {
                            same = Float.compare(existing.getAsFloat(), value) == 0;
                        } catch (RuntimeException ignored) {
                            same = false;
                        }
                    }
                    if (!same) {
                        model.addProperty(variableName, value);
                        changed = true;
                    }
                }
            }
            if (changed) {
                writeRoot(file, root);
            }
        }
    }

    public static Map<String, String> readControls(String modelId) {
        return readControls(file(), modelId);
    }

    static Map<String, String> readControls(Path file, String modelId) {
        if (!isValidModelId(modelId)) return Map.of();
        synchronized (LOCK) {
            JsonObject controls = getOrCreateObject(readRoot(file), CONTROLS);
            JsonElement modelElement = controls.get(modelId);
            if (modelElement == null || !modelElement.isJsonObject()) {
                return Map.of();
            }
            Map<String, String> saved = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : modelElement.getAsJsonObject().entrySet()) {
                String control = entry.getKey();
                if (!isValidControlText(control)) {
                    continue;
                }
                JsonElement val = entry.getValue();
                if (val == null || !val.isJsonPrimitive() || !val.getAsJsonPrimitive().isString()) {
                    continue;
                }
                String expression = val.getAsString();
                if (isValidControlText(expression)) {
                    saved.put(control, expression);
                }
            }
            return saved.isEmpty() ? Map.of() : Collections.unmodifiableMap(saved);
        }
    }

    public static void saveControl(String modelId, String control, String expression) {
        saveControl(file(), modelId, control, expression);
    }

    static void saveControl(Path file, String modelId, String control, String expression) {
        if (!isValidModelId(modelId) || !isValidControlText(control) || !isValidControlText(expression)) {
            return;
        }
        synchronized (LOCK) {
            JsonObject root = readRoot(file);
            JsonObject controls = getOrCreateObject(root, CONTROLS);
            JsonObject model = getOrCreateObject(controls, modelId);
            String lastKey = null;
            JsonElement lastValue = null;
            for (Map.Entry<String, JsonElement> entry : model.entrySet()) {
                lastKey = entry.getKey();
                lastValue = entry.getValue();
            }
            if (control.equals(lastKey) && lastValue != null && lastValue.isJsonPrimitive()
                    && lastValue.getAsJsonPrimitive().isString()
                    && expression.equals(lastValue.getAsString())) {
                return;
            }
            // Re-insert at the tail so replay preserves the exact user click order when multiple
            // controls write overlapping non-roaming variables.
            model.remove(control);
            model.addProperty(control, expression);
            writeRoot(file, root);
        }
    }

    public static String texture(String modelId) {
        return texture(file(), modelId);
    }

    static String texture(Path file, String modelId) {
        if (!isValidModelId(modelId)) return "";
        synchronized (LOCK) {
            JsonElement value = getOrCreateObject(readRoot(file), TEXTURES).get(modelId);
            return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                    ? value.getAsString() : "";
        }
    }

    public static void saveTexture(String modelId, String textureId) {
        saveTexture(file(), modelId, textureId);
    }

    static void saveTexture(Path file, String modelId, String textureId) {
        if (!isValidModelId(modelId) || textureId == null || textureId.isBlank() || textureId.length() > 512) return;
        synchronized (LOCK) {
            JsonObject root = readRoot(file);
            JsonObject textures = getOrCreateObject(root, TEXTURES);
            JsonElement previous = textures.get(modelId);
            if (previous != null && previous.isJsonPrimitive() && previous.getAsJsonPrimitive().isString()
                    && textureId.equals(previous.getAsString())) return;
            textures.addProperty(modelId, textureId);
            writeRoot(file, root);
        }
    }

    private static JsonObject readRoot(Path file) {
        if (!Files.exists(file)) {
            return new JsonObject();
        }
        try {
            return com.micaftic.morpher.core.storage.LocalJsonDocumentStore.readObject(file);
        } catch (Exception e) {
            YesSteveModel.LOGGER.warn("[SM] Failed to load local model settings: {}", e.getMessage());
            return new JsonObject();
        }
    }

    private static JsonObject getOrCreateObject(JsonObject parent, String key) {
        JsonElement value = parent.get(key);
        if (value != null && value.isJsonObject()) {
            return value.getAsJsonObject();
        }
        JsonObject object = new JsonObject();
        parent.add(key, object);
        return object;
    }

    private static void writeRoot(Path file, JsonObject root) {
        try {
            com.micaftic.morpher.core.storage.LocalJsonDocumentStore.saveObject(file, root);
        } catch (IOException e) {
            YesSteveModel.LOGGER.warn("[SM] Failed to save local model settings: {}", e.getMessage());
        }
    }

    private static boolean isValidModelId(String modelId) {
        return modelId != null && !modelId.isBlank() && modelId.length() <= 512;
    }

    private static boolean isValidVariableName(String name) {
        return name != null && !name.isBlank() && name.length() <= RoamingStruct.MAX_VAR_NAME_LENGTH;
    }

    private static boolean isValidControlText(String text) {
        if (text == null || text.isBlank() || text.length() > MAX_CONTROL_TEXT_LENGTH) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r') {
                return false;
            }
        }
        return true;
    }
}
