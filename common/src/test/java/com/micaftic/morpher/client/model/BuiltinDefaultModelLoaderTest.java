package com.micaftic.morpher.client.model;

import com.micaftic.morpher.client.ClientModelInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that the builtin default model slot is fully decoupled from both format assumptions
 * ({@code ysm.json}-only) and the test suite (no test fixture may depend on {@code builtin/default/}).
 */
class BuiltinDefaultModelLoaderTest {

    @Test
    void loadsMinimalYsmFolderDefaultModelWithoutBundledAnimations(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("ysm.json"), """
                {
                  "spec": 2,
                  "metadata": { "name": "Minimal Default" },
                  "files": {
                    "player": {
                      "model": { "main": "main.json" },
                      "texture": ["default.png"]
                    }
                  }
                }
                """);
        Files.writeString(tempDir.resolve("main.json"), """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": { "identifier": "geometry.minimal", "texture_width": 16, "texture_height": 16 },
                    "bones": [
                      { "name": "Body", "pivot": [0, 12, 0] },
                      { "name": "Head", "parent": "Body", "pivot": [0, 24, 0] },
                      { "name": "RightArm", "parent": "Body", "pivot": [-5, 22, 0] },
                      { "name": "LeftArm", "parent": "Body", "pivot": [5, 22, 0] }
                    ]
                  }]
                }
                """);
        Files.write(tempDir.resolve("default.png"), tinyPng());

        ClientModelInfo info = BuiltinDefaultModelLoader.loadFromDirectory(tempDir, "default");
        assertNotNull(info, "YSM folder default model must load cleanly");
        assertEquals("default", info.getMainModelData().getModelId());
        assertFalse(info.getMainModelData().getModels().isEmpty());
        assertTrue(info.getGuiTextures().isEmpty(),
                "Default model without card artwork must not inherit any forced default card background");
    }

    @Test
    void replacementDefaultModelPreservesItsOwnCardArtwork(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("ysm.json"), """
                {
                  "spec": 2,
                  "metadata": { "name": "Card Artwork Default" },
                  "properties": {
                    "gui_background": "card_bg.png",
                    "gui_foreground": "card_fg.png"
                  },
                  "files": {
                    "player": {
                      "model": { "main": "main.json" },
                      "texture": ["default.png"]
                    }
                  }
                }
                """);
        Files.writeString(tempDir.resolve("main.json"), """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": { "identifier": "geometry.card_art", "texture_width": 16, "texture_height": 16 },
                    "bones": [
                      { "name": "Body", "pivot": [0, 12, 0] },
                      { "name": "Head", "parent": "Body", "pivot": [0, 24, 0] }
                    ]
                  }]
                }
                """);
        Files.write(tempDir.resolve("default.png"), tinyPng());
        Files.write(tempDir.resolve("card_bg.png"), tinyPng());
        Files.write(tempDir.resolve("card_fg.png"), tinyPng());

        ClientModelInfo info = BuiltinDefaultModelLoader.loadFromDirectory(tempDir, "default");
        assertNotNull(info);
        assertTrue(info.getGuiTextures().containsKey("gui_background"),
                "Replacement default model must keep its own gui_background");
        assertTrue(info.getGuiTextures().containsKey("gui_foreground"),
                "Replacement default model must keep its own gui_foreground");
    }

    @Test
    void bundledDefaultHasNoLegacyCardArtwork() {
        ClientModelInfo info = BuiltinDefaultModelLoader.loadDefaultModel();
        assertNotNull(info, "Bundled default model must load");
        assertTrue(info.getGuiTextures().isEmpty(),
                "Bundled default model must not carry legacy blue-sky/barcode card artwork: " + info.getGuiTextures().keySet());
    }

    @Test
    void loadsStandaloneBbmodelDefaultModelWithoutYsmJson(@TempDir Path tempDir) throws Exception {
        String pngDataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(tinyPng());
        String bbmodel = """
                {
                  "meta": { "format_version": "4.10", "model_format": "bedrock" },
                  "name": "bb_default",
                  "resolution": { "width": 16, "height": 16 },
                  "elements": [
                    {
                      "name": "torso",
                      "uuid": "11111111-1111-1111-1111-111111111111",
                      "from": [-4, 12, -2],
                      "to": [4, 24, 2],
                      "origin": [0, 12, 0],
                      "faces": {
                        "north": { "uv": [0, 0, 8, 12], "texture": 0 },
                        "south": { "uv": [0, 0, 8, 12], "texture": 0 },
                        "east":  { "uv": [0, 0, 4, 12], "texture": 0 },
                        "west":  { "uv": [0, 0, 4, 12], "texture": 0 },
                        "up":    { "uv": [0, 0, 8, 4], "texture": 0 },
                        "down":  { "uv": [0, 0, 8, 4], "texture": 0 }
                      }
                    }
                  ],
                  "outliner": [
                    {
                      "name": "Body",
                      "origin": [0, 12, 0],
                      "uuid": "22222222-2222-2222-2222-222222222222",
                      "children": ["11111111-1111-1111-1111-111111111111"]
                    }
                  ],
                  "textures": [
                    { "name": "skin.png", "source": "%s" }
                  ]
                }
                """.formatted(pngDataUri);
        Files.writeString(tempDir.resolve("custom_default.bbmodel"), bbmodel, StandardCharsets.UTF_8);

        ClientModelInfo info = BuiltinDefaultModelLoader.loadFromDirectory(tempDir, "default");
        assertNotNull(info, "Standalone .bbmodel default model must load without ysm.json");
        assertEquals("default", info.getMainModelData().getModelId());
        assertEquals("sparkle_morpher:bbmodel_import", info.getInfo().getExtra(),
                "Imported .bbmodel default model must preserve bbmodel_import tag for BBMODEL action profile");
        assertFalse(info.getMainModelData().getModels().isEmpty());
    }

    @Test
    void missingDefaultModelDirectoryReturnsNullGracefully(@TempDir Path emptyDir) throws Exception {
        assertNull(BuiltinDefaultModelLoader.loadFromDirectory(emptyDir, "default"));
        assertNull(BuiltinDefaultModelLoader.loadFromClasspath("/assets/sparkle_morpher/builtin/nonexistent_default", null, "default"));
    }

    @Test
    void noTestFixtureDependsOnBuiltinDefaultModelAssets() throws Exception {
        Path testRoot = Path.of("common/src/test/java");
        if (!Files.isDirectory(testRoot)) {
            testRoot = Path.of("../common/src/test/java");
        }
        assertTrue(Files.isDirectory(testRoot), "common test root must exist");

        List<String> offenders = new ArrayList<>();
        try (Stream<Path> files = Files.walk(testRoot)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String name = file.getFileName().toString();
                if ("BuiltinActionResourceIsolationTest.java".equals(name)
                        || "BuiltinDefaultModelLoaderTest.java".equals(name)) {
                    continue;
                }
                String content = Files.readString(file, StandardCharsets.UTF_8);
                if (content.contains("builtin/default")) {
                    offenders.add(testRoot.relativize(file).toString().replace('\\', '/'));
                }
            }
        }
        assertTrue(offenders.isEmpty(),
                "Tests must stay decoupled from builtin/default so the default model can be freely swapped: " + offenders);
    }

    private static byte[] tinyPng() throws Exception {
        var img = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                img.setRGB(x, y, 0xFF88CCFF);
            }
        }
        var out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
