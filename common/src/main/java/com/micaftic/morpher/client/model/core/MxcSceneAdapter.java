package com.micaftic.morpher.client.model.core;

import com.google.gson.*;
import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.resource.ImageHeaderDimensions;
import com.micaftic.morpher.resource.YSMFolderDeserializer;
import com.micaftic.morpher.resource.YsmAnimationParsing;
import com.micaftic.morpher.resource.bundle.TextureDecoder;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.DecodePolicy;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.ResourceBudget;
import dev.spm.core.format.mxc.AssetContainer;
import dev.spm.core.format.mxc.AssetContainerReader;
import dev.spm.core.format.mxc.MxcSchema;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** MXC exports Bedrock-shaped objects and asset containers (sounds, languages, avatars, GUI textures). */
final class MxcSceneAdapter {
    private MxcSceneAdapter() {}

    static CoreControllerAdapter.Adapted apply(CoreModelSource source, RawYsmModel raw) {
        CoreControllerAdapter.Adapted adapted = apply(source.document().metadata(), raw);
        byte[] bytes = source.sourceBytes();
        if (bytes != null && bytes.length > 0) {
            bindContainerAssets(bytes, source.modelKey(), raw);
        }
        return adapted;
    }

    static CoreControllerAdapter.Adapted apply(ModelDocument.JsonObject metadata, RawYsmModel raw) {
        JsonObject root = json(metadata).getAsJsonObject();
        var clips = YsmAnimationParsing.parseAnimationFile(root);
        if (!clips.animations.isEmpty()) raw.mainEntity.animationFiles.put("main", clips);
        var file = new RawYsmModel.RawAnimationControllerFile();
        YSMFolderDeserializer.parseAnimationControllers(root, file.controllers);
        if (!file.controllers.isEmpty()) raw.mainEntity.animationControllerFiles.add(file);
        if (root.has("settings")) settings(root.getAsJsonObject("settings"), raw);
        if (root.has("user_functions")) {
            for (var entry : root.getAsJsonObject("user_functions").entrySet()) {
                byte[] body = entry.getValue().getAsString().getBytes(StandardCharsets.UTF_8);
                raw.functionFiles.put(entry.getKey(), new RawYsmModel.RawDataFile(sha256Hex(body), body));
            }
        }
        return new CoreControllerAdapter.Adapted(file, Set.of(), Set.of(), List.copyOf(file.controllers.keySet()));
    }

    private static void bindContainerAssets(byte[] bytes, String selectedTargetId, RawYsmModel raw) {
        DecodePolicy policy = DecodePolicy.localModel();
        ResourceBudget budget = new ResourceBudget(policy.maxExpandedBytes());
        CancellationToken token = new CancellationToken();
        try (AssetContainer container = AssetContainerReader.read(bytes, policy, budget, token)) {
            if (!container.hasChunk("manifest")) {
                return;
            }
            byte[] manifestBytes = container.readLogical("manifest", policy, budget, token).bytes();
            MxcSchema.Manifest manifest = MxcSchema.decodeManifest(manifestBytes, policy, token);
            bindSounds(container, manifest.commonAssets(), raw, policy, budget, token);
            bindInfoAssets(container, manifest.info(), raw, policy, budget, token);
            bindLosslessSameTickSounds(container, manifest.renderTargets(), selectedTargetId, raw, policy, budget, token);
        } catch (IOException | RuntimeException e) {
            YesSteveModel.LOGGER.warn("[SM-MXC] Failed to bind MXC container assets: {}", e.toString());
        }
    }

    private static void bindSounds(
            AssetContainer container,
            @Nullable MxcSchema.Common common,
            RawYsmModel raw,
            DecodePolicy policy,
            ResourceBudget budget,
            CancellationToken token) throws IOException {
        if (common == null || common.sounds().isEmpty()) {
            return;
        }
        for (MxcSchema.Sound sound : common.sounds()) {
            if (sound.name() == null || sound.name().isBlank()) {
                continue;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] firstPage = sound.firstPage();
            if (firstPage.length > 0) {
                out.writeBytes(firstPage);
            }
            boolean missingChunk = false;
            for (long chunkId : sound.chunkIds()) {
                String chunkType = "blob-" + chunkId;
                if (!container.hasChunk(chunkType)) {
                    missingChunk = true;
                    break;
                }
                out.writeBytes(container.readLogical(chunkType, policy, budget, token).bytes());
            }
            if (missingChunk || out.size() == 0) {
                continue;
            }
            byte[] oggBytes = out.toByteArray();
            raw.soundFiles.put(sound.name(), new RawYsmModel.RawDataFile(sha256Hex(oggBytes), oggBytes));
        }
    }

    private static void bindInfoAssets(
            AssetContainer container,
            @Nullable MxcSchema.Info info,
            RawYsmModel raw,
            DecodePolicy policy,
            ResourceBudget budget,
            CancellationToken token) throws IOException {
        if (info == null) {
            return;
        }
        for (MxcSchema.LanguageFile lang : info.languageFiles()) {
            if (lang.locale() != null && !lang.locale().isBlank()) {
                raw.languageFiles.put(lang.locale(), new RawYsmModel.RawLanguageFile("", new LinkedHashMap<>(lang.entries())));
            }
        }
        MxcSchema.Metadata meta = info.metadata();
        if (meta != null) {
            if (meta.name() != null && !meta.name().isBlank()) {
                raw.metadata.name = meta.name();
            }
            if (meta.tips() != null && !meta.tips().isBlank()) {
                raw.metadata.tips = meta.tips();
            }
            if (meta.license() != null) {
                if (meta.license().type() != null) raw.metadata.licenseType = meta.license().type();
                if (meta.license().desc() != null) raw.metadata.licenseDescription = meta.license().desc();
            }
            for (MxcSchema.StringPair link : meta.links()) {
                if (link.key() != null) raw.metadata.links.put(link.key(), link.value() != null ? link.value() : "");
            }
            if (!meta.authors().isEmpty()) {
                raw.metadata.authors.clear();
                for (MxcSchema.Author author : meta.authors()) {
                    RawYsmModel.RawMetadata.Author rawAuthor = new RawYsmModel.RawMetadata.Author();
                    rawAuthor.name = author.name() != null ? author.name() : "";
                    rawAuthor.role = author.role() != null ? author.role() : "";
                    rawAuthor.comment = author.comment() != null ? author.comment() : "";
                    for (MxcSchema.StringPair contact : author.contacts()) {
                        if (contact.key() != null) {
                            rawAuthor.contacts.put(contact.key(), contact.value() != null ? contact.value() : "");
                        }
                    }
                    RawYsmModel.RawImage avatar = decodeMxcImage(
                            container, author.avatar(), rawAuthor.name, policy, budget, token);
                    if (avatar != null) {
                        rawAuthor.avatar = rawAuthor.name;
                        rawAuthor.avatarImage = avatar;
                    }
                    raw.metadata.authors.add(rawAuthor);
                }
            }
        }
        MxcSchema.Settings settings = info.settings();
        if (settings != null) {
            for (MxcSchema.StringPair extra : settings.extraAnimation()) {
                if (extra.key() != null) {
                    raw.properties.extraAnimations.put(extra.key(), extra.value() != null ? extra.value() : "");
                }
            }
            for (MxcSchema.ExtraAnimationClassify cls : settings.extraAnimationClassifies()) {
                RawYsmModel.ExtraAnimationClassify rawCls = new RawYsmModel.ExtraAnimationClassify();
                rawCls.id = cls.id();
                for (MxcSchema.StringPair entry : cls.extraAnimation()) {
                    if (entry.key() != null) {
                        rawCls.extras.put(entry.key(), entry.value() != null ? entry.value() : "");
                    }
                }
                raw.properties.extraAnimationClassifies.add(rawCls);
            }
            RawYsmModel.RawImage bg = decodeMxcImage(
                    container, settings.guiBackground(), "gui_background", policy, budget, token);
            if (bg != null) {
                raw.properties.guiBackground = "gui_background";
                raw.properties.backgroundImages.add(bg);
            }
            RawYsmModel.RawImage fg = decodeMxcImage(
                    container, settings.guiForeground(), "gui_foreground", policy, budget, token);
            if (fg != null) {
                raw.properties.guiForeground = "gui_foreground";
                raw.properties.backgroundImages.add(fg);
            }
        }
    }

    private static void bindLosslessSameTickSounds(
            AssetContainer container,
            List<MxcSchema.RenderTarget> targets,
            String selectedTargetId,
            RawYsmModel raw,
            DecodePolicy policy,
            ResourceBudget budget,
            CancellationToken token) throws IOException {
        RawYsmModel.RawAnimationFile mainClips = raw.mainEntity.animationFiles.get("main");
        if (mainClips == null || mainClips.animations.isEmpty() || targets == null || targets.isEmpty()) {
            return;
        }
        for (MxcSchema.RenderTarget target : targets) {
            if (target.blobId() <= 0) {
                continue;
            }
            boolean matches = (selectedTargetId != null && selectedTargetId.equals(target.targetId()))
                    || target.kind() == MxcSchema.RenderTarget.KIND_PLAYER;
            if (!matches) {
                continue;
            }
            String chunkType = "blob-" + target.blobId();
            if (!container.hasChunk(chunkType)) {
                continue;
            }
            MxcSchema.ModelData modelData = MxcSchema.decodeModelData(
                    container.readLogical(chunkType, policy, budget, token).bytes(), policy, token);
            for (MxcSchema.AnimationFile animFile : modelData.animationFiles().values()) {
                for (MxcSchema.Animation anim : animFile.animations()) {
                    if (anim.soundKeyframes().size() <= 1) {
                        continue;
                    }
                    RawYsmModel.RawAnimation ra = mainClips.animations.get(anim.name());
                    if (ra == null) {
                        continue;
                    }
                    ra.soundEffects.clear();
                    for (MxcSchema.EventKeyFrame sk : anim.soundKeyframes()) {
                        if (sk.data() == null || sk.data().isBlank() || !Float.isFinite(sk.startTick())) {
                            continue;
                        }
                        RawYsmModel.RawSoundEffect effect = new RawYsmModel.RawSoundEffect();
                        effect.effectName = sk.data();
                        effect.timestamp = sk.startTick() / 20.0f;
                        ra.soundEffects.add(effect);
                    }
                }
            }
            break;
        }
    }

    private static @Nullable RawYsmModel.RawImage decodeMxcImage(
            AssetContainer container,
            @Nullable MxcSchema.Image image,
            String name,
            DecodePolicy policy,
            ResourceBudget budget,
            CancellationToken token) throws IOException {
        if (image == null || image.blobId() <= 0) {
            return null;
        }
        String chunkType = "blob-" + image.blobId();
        if (!container.hasChunk(chunkType)) {
            return null;
        }
        byte[] imgBytes = container.readLogical(chunkType, policy, budget, token).bytes();
        if (imgBytes.length == 0) {
            return null;
        }
        int format = TextureDecoder.resolveImageFormat(imgBytes, 0);
        int width = (int) image.width();
        int height = (int) image.height();
        if (width <= 0 || height <= 0) {
            var dims = ImageHeaderDimensions.read(imgBytes, format);
            if (dims != null) {
                width = dims.width();
                height = dims.height();
            }
        }
        RawYsmModel.RawImage rawImage = new RawYsmModel.RawImage();
        rawImage.name = name;
        rawImage.data = imgBytes;
        rawImage.width = width;
        rawImage.height = height;
        rawImage.format = format;
        rawImage.unknownFlag = 1;
        return rawImage;
    }

    private static void settings(JsonObject s, RawYsmModel raw) {
        RawYsmModel.RawProperties props = raw.properties;
        if (s.has("preview_animation")) props.previewAnimation = s.get("preview_animation").getAsString();
        if (s.has("default_texture")) props.defaultTexture = s.get("default_texture").getAsString();
        if (s.has("disable_preview_rotation")) props.disablePreviewRotation = s.get("disable_preview_rotation").getAsBoolean();
        if (!s.has("extra_animation_buttons")) return;
        JsonObject cachedWrites = new JsonObject();
        for (var value : s.getAsJsonArray("extra_animation_buttons")) {
            var b = value.getAsJsonObject();
            var button = new RawYsmModel.ExtraAnimationButton();
            button.id = b.get("id").getAsString();
            button.name = b.get("name").getAsString();
            button.description = "";
            int formIndex = 0;
            for (var item : b.getAsJsonArray("config_forms")) {
                var f = item.getAsJsonObject();
                var form = new RawYsmModel.ConfigForm();
                form.type = f.get("type").getAsString();
                form.title = f.get("title").getAsString();
                form.description = f.get("description").getAsString();
                form.defaultValue = f.get("read_program").getAsString();
                form.writeProgram = f.has("write_program") ? f.get("write_program").getAsString() : "";
                if (!form.writeProgram.isBlank()) {
                    cachedWrites.addProperty((button.id == null ? "" : button.id) + ":" + formIndex, form.writeProgram);
                }
                form.min = f.get("min").getAsFloat();
                form.max = f.get("max").getAsFloat();
                form.step = f.get("step").getAsFloat();
                for (var valueLabel : f.getAsJsonArray("labels")) {
                    var label = valueLabel.getAsJsonObject();
                    form.labels.put(label.get("name").getAsString(), label.get("action_program").getAsString());
                }
                button.forms.add(form);
                formIndex++;
            }
            props.extraAnimationButtons.add(button);
        }
        if (!cachedWrites.isEmpty()) {
            byte[] jsonBytes = cachedWrites.toString().getBytes(StandardCharsets.UTF_8);
            raw.functionFiles.put(CoreClipRuntime.CACHE_MXC_WRITES_KEY, new RawYsmModel.RawDataFile(sha256Hex(jsonBytes), jsonBytes));
        }
    }

    private static String sha256Hex(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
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
