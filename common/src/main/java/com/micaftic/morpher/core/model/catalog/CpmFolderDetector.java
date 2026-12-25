package com.micaftic.morpher.core.model.catalog;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Pure-Java detector and lightweight metadata sniffer for Gamepiaynmo CPM
 * Legacy &amp; Remake folder-based models ({@code model.json} + optional {@code info.json}).
 *
 * <p>Safety guarantees:</p>
 * <ul>
 *   <li>Skips symbolic links and rejects files whose real path escapes the folder root.</li>
 *   <li>Caps reads at {@link #MAX_MODEL_JSON_BYTES} / {@link #MAX_INFO_JSON_BYTES}.</li>
 *   <li>Strips {@code //} line comments outside quoted strings (matching {@code spm-core}'s
 *       {@code BoundedJson.readCpm}) so URLs like {@code http://...} remain intact.</li>
 *   <li>Defers to YSM folder markers ({@code ysm.json}, or {@code main.json} + {@code arm.json}).</li>
 * </ul>
 */
public final class CpmFolderDetector {

    /** Hard cap on {@code model.json} inspection size (2 MiB). */
    public static final long MAX_MODEL_JSON_BYTES = 2L * 1024L * 1024L;
    /** Hard cap on {@code info.json} inspection size (256 KiB). */
    public static final long MAX_INFO_JSON_BYTES = 256L * 1024L;

    private CpmFolderDetector() {
    }

    /**
     * Returns {@code true} if {@code dir} is a Gamepiaynmo CPM Legacy or Remake model folder.
     * YSM packs ({@code ysm.json} or {@code main.json} + {@code arm.json}) take precedence.
     */
    public static boolean isCpmModelFolder(@Nullable Path dir) {
        if (dir == null || !Files.isDirectory(dir) || Files.isSymbolicLink(dir)) {
            return false;
        }
        // YSM folder packs take precedence over any incidental model.json.
        if (Files.isRegularFile(dir.resolve("ysm.json"))) {
            return false;
        }
        if (Files.isRegularFile(dir.resolve("main.json")) && Files.isRegularFile(dir.resolve("arm.json"))) {
            return false;
        }
        JsonObject root = readJsonObjectBounded(dir, "model.json", MAX_MODEL_JSON_BYTES, true);
        if (root == null) {
            return false;
        }
        return isLegacyDefinition(root) || isRemakeDefinition(root);
    }

    /**
     * Lightweight display name sniffer for a CPM model folder.
     * Prefers {@code info.json} ({@code "name"}), then {@code model.json} ({@code "modelName"} or {@code "name"}).
     */
    @Nullable
    public static String sniffName(@Nullable Path dir) {
        if (dir == null || !Files.isDirectory(dir) || Files.isSymbolicLink(dir)) {
            return null;
        }
        JsonObject info = readJsonObjectBounded(dir, "info.json", MAX_INFO_JSON_BYTES, false);
        String fromInfo = readNonBlankString(info, "name");
        if (fromInfo != null) {
            return fromInfo;
        }
        JsonObject model = readJsonObjectBounded(dir, "model.json", MAX_MODEL_JSON_BYTES, true);
        String fromModelName = readNonBlankString(model, "modelName");
        if (fromModelName != null) {
            return fromModelName;
        }
        return readNonBlankString(model, "name");
    }

    /**
     * Legacy CPM marker: has {@code "modelId"} (string), or has non-empty {@code "bones"} array,
     * and does not contain Remake {@code "parts"} or Bedrock {@code "minecraft:geometry"}.
     */
    static boolean isLegacyDefinition(JsonObject root) {
        if (root.has("parts") || root.has("minecraft:geometry")) {
            return false;
        }
        if (root.has("modelId") && root.get("modelId").isJsonPrimitive()
                && root.getAsJsonPrimitive("modelId").isString()) {
            return true;
        }
        return root.has("bones") && root.get("bones").isJsonArray()
                && !root.getAsJsonArray("bones").isEmpty();
    }

    /**
     * Remake CPM marker: has non-empty {@code "parts"} array, no Legacy {@code "bones"} or
     * Bedrock {@code "minecraft:geometry"}, and at least one of {@code "skeleton"},
     * {@code "accessory"}, or {@code "texture"} (at root or on the first part entry).
     */
    static boolean isRemakeDefinition(JsonObject root) {
        if (root.has("bones") || root.has("minecraft:geometry")) {
            return false;
        }
        if (!root.has("parts") || !root.get("parts").isJsonArray()) {
            return false;
        }
        JsonArray parts = root.getAsJsonArray("parts");
        if (parts.isEmpty()) {
            return false;
        }
        if (root.has("skeleton") && root.get("skeleton").isJsonObject()) {
            return true;
        }
        if (root.has("accessory") || root.has("texture")) {
            return true;
        }
        if (parts.get(0).isJsonObject()) {
            JsonObject first = parts.get(0).getAsJsonObject();
            return first.has("texture") && first.get("texture").isJsonPrimitive();
        }
        return false;
    }

    /**
     * Replaces {@code //} single-line comments, {@code /* ... *}{@code /} block comments, UTF-8 BOM,
     * and trailing commas with ASCII spaces in-place while leaving quoted string literals
     * (including {@code http://} and escaped quotes) untouched.
     * Safe for UTF-8 byte arrays because {@code "}, {@code \}, {@code /}, {@code *}, {@code ,},
     * {@code \n}, {@code \r} are all ASCII bytes (&lt; 0x80).
     */
    static void stripLineComments(byte[] data) {
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            data[0] = ' ';
            data[1] = ' ';
            data[2] = ' ';
        }
        boolean quoted = false;
        for (int i = 0; i < data.length; i++) {
            byte b = data[i];
            if (quoted && b == '\\') {
                i++;
                continue;
            }
            if (b == '"') {
                quoted = !quoted;
                continue;
            }
            if (!quoted && b == '/' && i + 1 < data.length) {
                if (data[i + 1] == '/') {
                    while (i < data.length && data[i] != '\n' && data[i] != '\r') {
                        data[i++] = ' ';
                    }
                    continue;
                }
                if (data[i + 1] == '*') {
                    data[i++] = ' ';
                    data[i++] = ' ';
                    while (i < data.length) {
                        if (data[i] == '*' && i + 1 < data.length && data[i + 1] == '/') {
                            data[i++] = ' ';
                            data[i] = ' ';
                            break;
                        }
                        if (data[i] != '\n' && data[i] != '\r') {
                            data[i] = ' ';
                        }
                        i++;
                    }
                    continue;
                }
            }
        }
        // Second pass: clear trailing commas before '}' or ']' outside quoted strings.
        quoted = false;
        for (int i = 0; i < data.length; i++) {
            byte b = data[i];
            if (quoted && b == '\\') {
                i++;
                continue;
            }
            if (b == '"') {
                quoted = !quoted;
                continue;
            }
            if (!quoted && b == ',') {
                int j = i + 1;
                while (j < data.length && (data[j] == ' ' || data[j] == '\t' || data[j] == '\n' || data[j] == '\r')) {
                    j++;
                }
                if (j < data.length && (data[j] == '}' || data[j] == ']')) {
                    data[i] = ' ';
                }
            }
        }
    }

    @Nullable
    private static JsonObject readJsonObjectBounded(Path dir, String fileName, long maxBytes, boolean stripComments) {
        Path file = dir.resolve(fileName);
        if (!Files.isRegularFile(file) || Files.isSymbolicLink(file)) {
            return null;
        }
        try {
            Path realDir = dir.toRealPath();
            Path realFile = file.toRealPath();
            if (!realFile.startsWith(realDir)) {
                return null;
            }
            long size = Files.size(realFile);
            if (size <= 0L || size > maxBytes) {
                return null;
            }
            byte[] bytes;
            try (InputStream in = Files.newInputStream(realFile)) {
                bytes = in.readNBytes((int) Math.min(size + 1L, maxBytes + 1L));
            }
            if (bytes.length == 0 || bytes.length > maxBytes) {
                return null;
            }
            if (stripComments) {
                stripLineComments(bytes);
            }
            String text = new String(bytes, StandardCharsets.UTF_8);
            var element = JsonParser.parseString(text);
            return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    @Nullable
    private static String readNonBlankString(@Nullable JsonObject object, String key) {
        if (object == null || !object.has(key) || !object.get(key).isJsonPrimitive()) {
            return null;
        }
        var primitive = object.getAsJsonPrimitive(key);
        if (!primitive.isString()) {
            return null;
        }
        String value = primitive.getAsString();
        return value == null || value.isBlank() ? null : value.trim();
    }
}
