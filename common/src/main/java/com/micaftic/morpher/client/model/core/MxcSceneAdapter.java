package com.micaftic.morpher.client.model.core;

import com.google.gson.*;
import com.micaftic.morpher.resource.YSMFolderDeserializer;
import com.micaftic.morpher.resource.YsmAnimationParsing;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.ModelDocument;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/** MXC exports Bedrock-shaped objects, not the array-based Blockbench project schema. */
final class MxcSceneAdapter {
    private MxcSceneAdapter() {}

    static CoreControllerAdapter.Adapted apply(ModelDocument.JsonObject metadata, RawYsmModel raw) {
        JsonObject root = json(metadata).getAsJsonObject();
        byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
        var clips = YsmAnimationParsing.parseAnimationFile(bytes);
        if (!clips.animations.isEmpty()) raw.mainEntity.animationFiles.put("main", clips);
        var file = new RawYsmModel.RawAnimationControllerFile();
        YSMFolderDeserializer.parseAnimationControllers(bytes, file.controllers);
        if (!file.controllers.isEmpty()) raw.mainEntity.animationControllerFiles.add(file);
        if (root.has("settings")) settings(root.getAsJsonObject("settings"), raw.properties);
        if (root.has("user_functions")) {
            for (var entry : root.getAsJsonObject("user_functions").entrySet()) {
                byte[] body = entry.getValue().getAsString().getBytes(StandardCharsets.UTF_8);
                try {
                    String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
                    raw.functionFiles.put(entry.getKey(), new RawYsmModel.RawDataFile(hash, body));
                } catch (NoSuchAlgorithmException impossible) {
                    throw new AssertionError(impossible);
                }
            }
        }
        return new CoreControllerAdapter.Adapted(file, Set.of(), Set.of(), List.copyOf(file.controllers.keySet()));
    }

    private static void settings(JsonObject s, RawYsmModel.RawProperties props) {
        if (s.has("preview_animation")) props.previewAnimation = s.get("preview_animation").getAsString();
        if (s.has("default_texture")) props.defaultTexture = s.get("default_texture").getAsString();
        if (s.has("disable_preview_rotation")) props.disablePreviewRotation = s.get("disable_preview_rotation").getAsBoolean();
        if (!s.has("extra_animation_buttons")) return;
        for (var value : s.getAsJsonArray("extra_animation_buttons")) {
            var b = value.getAsJsonObject();
            var button = new RawYsmModel.ExtraAnimationButton();
            button.id = b.get("id").getAsString();
            button.name = b.get("name").getAsString();
            button.description = "";
            for (var item : b.getAsJsonArray("config_forms")) {
                var f = item.getAsJsonObject();
                var form = new RawYsmModel.ConfigForm();
                form.type = f.get("type").getAsString();
                form.title = f.get("title").getAsString();
                form.description = f.get("description").getAsString();
                form.defaultValue = f.get("read_program").getAsString();
                form.min = f.get("min").getAsFloat();
                form.max = f.get("max").getAsFloat();
                form.step = f.get("step").getAsFloat();
                for (var valueLabel : f.getAsJsonArray("labels")) {
                    var label = valueLabel.getAsJsonObject();
                    form.labels.put(label.get("name").getAsString(), label.get("action_program").getAsString());
                }
                button.forms.add(form);
            }
            props.extraAnimationButtons.add(button);
        }
    }

    private static JsonElement json(ModelDocument.JsonValue value) {
        if (value instanceof ModelDocument.JsonObject object) {
            var result = new JsonObject();
            object.values().forEach((k,v) -> result.add(k, json(v)));
            return result;
        }
        if (value instanceof ModelDocument.JsonArray array) {
            var result = new JsonArray();
            for (var item : array.values()) result.add(json(item));
            return result;
        }
        if (value instanceof ModelDocument.JsonString text) return new JsonPrimitive(text.value());
        if (value instanceof ModelDocument.JsonNumber number) return new JsonPrimitive(number.value());
        if (value instanceof ModelDocument.JsonBoolean flag) return new JsonPrimitive(flag.value());
        throw new IllegalArgumentException("Unsupported MXC metadata value: " + value.getClass());
    }
}
