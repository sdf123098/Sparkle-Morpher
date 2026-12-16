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
                    var raw = new RawYsmModel();
                    raw.properties = new RawYsmModel.RawProperties();
                    raw.mainEntity = new RawYsmModel.RawMainEntity();
                    var scene = MxcSceneAdapter.apply(source.document().metadata(), raw);
                    int clips = raw.mainEntity.animationFiles.get("main").animations.size();
                    int controllers = scene.file().controllers.size();
                    var skin = source.document().materials().get(1);
                    byte[] bytes = source.resource(skin.resources().get(0));
                    assertNotNull(bytes);
                    System.out.println(path.getFileName() + " clips=" + clips + " controllers=" + controllers
                            + " texture=" + bytes.length + " notes=" + source.diagnostics());
                    assertTrue(clips > 0);
                    assertTrue(controllers > 0);
                    assertFalse(source.diagnostics().toString().contains("decoder unavailable"));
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
}
