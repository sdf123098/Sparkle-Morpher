package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.ModelDocument.*;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class MxcSceneAdapterTest {
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "SPM_MXC_CORPUS", matches = ".+")
    void localExportsReachHostSceneAndTextureBindings() throws Exception {
        try (var files = java.nio.file.Files.list(java.nio.file.Path.of(System.getenv("SPM_MXC_CORPUS")))) {
            var exports = files.filter(p -> p.toString().endsWith(".mxc")).sorted().toList();
            assertEquals(5, exports.size());
            for (var path : exports) {
                try (var source = CoreModelSource.open(java.nio.file.Files.readAllBytes(path), path.getFileName().toString())) {
                    assertEquals("main", source.modelKey());
                    var assembly = CoreModelImporter.assemble(source, null);
                    var raw = assembly.raw();
                    int clips = raw.mainEntity.animationFiles.get("main").animations.size();
                    int controllers = assembly.controllers().file().controllers.size();
                    var skin = source.document().materials().get(1);
                    byte[] bytes = source.resource(skin.resources().get(0));
                    assertNotNull(bytes);
                    System.out.println(path.getFileName() + " clips=" + clips + " controllers=" + controllers
                            + " sounds=" + raw.soundFiles.size() + " guiTex=" + assembly.bundle().getGuiTextures().keySet()
                            + " texture=" + bytes.length + " notes=" + source.diagnostics());
                    assertTrue(clips > 0);
                    assertTrue(controllers > 0);
                    if (path.getFileName().toString().contains("普拉娜")) {
                        assertEquals(14, raw.soundFiles.size());
                        assertTrue(assembly.bundle().getGuiTextures().containsKey("gui_background"));
                        assertTrue(assembly.bundle().getGuiTextures().containsKey("gui_foreground"));
                        assertFalse(assembly.bundle().getAvatarTextures().isEmpty());
                    }
                    boolean expectDecoder = Boolean.getBoolean("spm.expect.decoder")
                            || (System.getProperty("spm.core.decoder") != null
                            && !System.getProperty("spm.core.decoder").isBlank());
                    if (expectDecoder) {
                        assertFalse(source.diagnostics().toString().contains("decoder unavailable"));
                    }
                    var image = com.micaftic.morpher.resource.bundle.TextureDecoder.decodeToImage(bytes,
                            com.micaftic.morpher.resource.bundle.TextureDecoder.resolveImageFormat(bytes, 0),
                            skin.textureWidth(), skin.textureHeight());
                    assertNotNull(image);
                    assertEquals(skin.textureWidth(), image.getWidth());
                    assertEquals(skin.textureHeight(), image.getHeight());
                    image.flush();
                }
            }
        }
    }

    @Test void preservesBedrockSceneAndFunctions() {
        var idle = new JsonObject(Map.of("animation_length", new JsonNumber(1)));
        var controller = new JsonObject(Map.of("states",
                new JsonObject(Map.of("default", new JsonObject(Map.of())))));
        var metadata = new JsonObject(Map.of(
                "animations", new JsonObject(Map.of("idle", idle)),
                "animation_controllers", new JsonObject(Map.of("player", controller)),
                "settings", new JsonObject(Map.of("preview_animation", new JsonString("idle"))),
                "user_functions", new JsonObject(Map.of("sample", new JsonString("v.a=1;")))));
        var raw = new RawYsmModel();
        raw.properties = new RawYsmModel.RawProperties();
        raw.mainEntity = new RawYsmModel.RawMainEntity();
        var result = MxcSceneAdapter.apply(metadata, raw);
        assertTrue(raw.mainEntity.animationFiles.get("main").animations.containsKey("idle"));
        assertEquals("default", result.file().controllers.get("player").states.get(0).name);
        assertEquals("idle", raw.properties.previewAnimation);
        assertEquals("v.a=1;", new String(raw.functionFiles.get("sample").data, StandardCharsets.UTF_8));
    }

    @Test void preservesWriteProgramAcrossGuiConfigAndBinaryCache() throws Exception {
        var form = new JsonObject(Map.of(
                "type", new JsonString("range"),
                "title", new JsonString("Face"),
                "description", new JsonString(""),
                "read_program", new JsonString("v.__ysm_roaming_face"),
                "write_program", new JsonString("(v.__ysm_roaming_face=t.value)"),
                "step", new JsonNumber(1),
                "min", new JsonNumber(0),
                "max", new JsonNumber(5),
                "labels", new JsonArray(java.util.List.of())));
        var button = new JsonObject(Map.of(
                "id", new JsonString("extra_config"),
                "name", new JsonString("Config"),
                "config_forms", new JsonArray(java.util.List.of(form))));
        var settings = new JsonObject(Map.of(
                "extra_animation_buttons", new JsonArray(java.util.List.of(button))));
        var metadata = new JsonObject(Map.of("settings", settings));

        var raw = new RawYsmModel();
        raw.modelId = "mxc_write_test";
        raw.metadata = new RawYsmModel.RawMetadata();
        raw.properties = new RawYsmModel.RawProperties();
        raw.properties.sha256 = "0123456789abcdef";
        raw.mainEntity = new RawYsmModel.RawMainEntity();
        MxcSceneAdapter.apply(metadata, raw);

        var guiMeta = com.micaftic.morpher.resource.bundle.GuiConfigMapper.buildModelInfo(raw);
        var mappedForm = guiMeta.getModelProperties().getExtraAnimationButtons().get("extra_config").getConfigForms()[0];
        assertEquals("v.__ysm_roaming_face", mappedForm.getValue());
        assertEquals("(v.__ysm_roaming_face=t.value)", mappedForm.getWriteProgram());
        assertEquals("t.value=2.0;(v.__ysm_roaming_face=t.value)",
                com.micaftic.morpher.core.gui.molang.MolangOption.buildWriteExpression(
                        mappedForm.getValue(), mappedForm.getWriteProgram(), "2.0"));

        byte[] serialized;
        try (var buf = com.micaftic.morpher.resource.YSMBinarySerializer.serialize(raw, 32, true)) {
            serialized = buf.toArray();
        }
        try (var deserializer = new com.micaftic.morpher.resource.YSMBinaryDeserializer(serialized, 32)) {
            RawYsmModel restored = deserializer.deserialize();
            var restoredMeta = com.micaftic.morpher.resource.bundle.GuiConfigMapper.buildModelInfo(restored);
            var restoredForm = restoredMeta.getModelProperties().getExtraAnimationButtons().get("extra_config").getConfigForms()[0];
            assertEquals("(v.__ysm_roaming_face=t.value)", restoredForm.getWriteProgram());
        }
    }

    @Test void preservesSameTickSecondarySoundsInClipSpec() {
        var anim = new RawYsmModel.RawAnimation();
        anim.name = "multi_sfx";
        anim.length = 1.0f;
        var s1 = new RawYsmModel.RawSoundEffect();
        s1.timestamp = 0.5f;
        s1.effectName = "sfx_one";
        var s2 = new RawYsmModel.RawSoundEffect();
        s2.timestamp = 0.5f;
        s2.effectName = "sfx_two";
        anim.soundEffects.add(s1);
        anim.soundEffects.add(s2);
        var spec = new com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec(
                "multi_sfx", anim, java.util.List.of(), "main", true, false);
        assertEquals(1, spec.extraSameTickSounds().size());
        assertEquals("sfx_two", spec.extraSameTickSounds().getFirst().effectName);
    }
}
