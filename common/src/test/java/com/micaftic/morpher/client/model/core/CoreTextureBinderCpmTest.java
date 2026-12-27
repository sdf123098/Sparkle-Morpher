package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoreTextureBinderCpmTest {

    @TempDir
    Path tempDir;

    private static void writePng(Path path, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, 0xFF44AA88);
            }
        }
        ImageIO.write(image, "png", path.toFile());
    }

    @Test
    void remakeFolderBindsMaterialZeroAndPreservesYsmBoneSpace() throws IOException {
        Path dir = tempDir.resolve("remake-sample");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("model.json"), """
                {
                  "name": "Sample Remake",
                  "url": "http://example.invalid/model", // author note
                  "skeleton": {"type": "biped"},
                  "parts": [{"name": "Body.geo", "texture": "BODY"}]
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("Body.geo.json"), """
                {
                  "format_version": "1.16.5",
                  "minecraft:geometry": [{
                    "description": {
                      "identifier": "geometry.body",
                      "texture_width": 32,
                      "texture_height": 16
                    },
                    "bones": [{
                      "name": "head_c",
                      "pivot": [0, 24, 0],
                      "rotation": [10, 20, 30],
                      "cubes": [{"origin": [-4, 24, -4], "size": [8, 8, 8], "uv": [0, 0]}]
                    }]
                  }]
                }
                """, StandardCharsets.UTF_8);
        writePng(dir.resolve("body.png"), 32, 16);

        try (CoreModelSource source = CoreModelSource.openFolder(dir)) {
            assertEquals("cpm-remake", source.document().sourceFormat());
            assertTrue(CoreGeometryBaker.ysmBoneSpace(source.document()));

            CoreTextureBinder.BoundTextures bound = CoreTextureBinder.bind(source, "sample_remake");
            assertFalse(bound.textureBytesMissing());
            assertEquals(1, bound.rawTextures().size());
            assertEquals(1, bound.textures().size());
            assertEquals(32.0, bound.description().getTextureWidth(), 1e-6);
            assertEquals(16.0, bound.description().getTextureHeight(), 1e-6);

            double[] resolution = CoreTextureBinder.documentResolution(source.document(), 64.0, 64.0);
            assertEquals(32.0, resolution[0], 1e-6);
            assertEquals(16.0, resolution[1], 1e-6);

            RawYsmModel.RawGeometry geometry = CoreGeometryBaker.projectGeometry(source.document(), "sample_remake");
            int docBoneIndex = source.document().skeleton().names().indexOf("head_c");
            assertTrue(docBoneIndex >= 0, "head_c bone must exist in document skeleton");
            RawYsmModel.RawBone headBone = geometry.bones.stream()
                    .filter(b -> "head_c".equals(b.name))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("head_c bone must exist in projected geometry"));
            float[] expected = source.document().bindPose().rotations();
            assertEquals(expected[docBoneIndex * 3], headBone.rotation[0], 1e-6f);
            assertEquals(expected[docBoneIndex * 3 + 1], headBone.rotation[1], 1e-6f);
            assertEquals(expected[docBoneIndex * 3 + 2], headBone.rotation[2], 1e-6f);
            // BedrockJsonImporter outputs (-x, -y, +z) radians; verify no double negation.
            assertEquals((float) Math.toRadians(-10.0), headBone.rotation[0], 1e-5f);
            assertEquals((float) Math.toRadians(-20.0), headBone.rotation[1], 1e-5f);
            assertEquals((float) Math.toRadians(30.0), headBone.rotation[2], 1e-5f);
        }
    }

    @Test
    void legacyFolderBindsMaterialZeroAndPreservesYsmBoneSpace() throws IOException {
        Path dir = tempDir.resolve("legacy-sample");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("model.json"), """
                {
                  "modelId": "legacy_sample",
                  "modelName": "Legacy Sample",
                  "texture": "tex.skin_alt",
                  "textureSize": [64, 32],
                  "bones": [{
                    "id": "head_c",
                    "parent": "head",
                    "rotation": [15, 25, 35],
                    "boxes": [{"textureOffset": [0, 0], "coordinates": [-4, 0, -4, 8, 8, 8]}]
                  }]
                }
                """, StandardCharsets.UTF_8);
        writePng(dir.resolve("skin_alt.png"), 64, 32);

        try (CoreModelSource source = CoreModelSource.openFolder(dir)) {
            assertEquals("cpm-legacy", source.document().sourceFormat());
            assertTrue(CoreGeometryBaker.ysmBoneSpace(source.document()));

            CoreTextureBinder.BoundTextures bound = CoreTextureBinder.bind(source, "legacy_sample");
            assertFalse(bound.textureBytesMissing());
            assertEquals(1, bound.rawTextures().size());
            assertEquals(64.0, bound.description().getTextureWidth(), 1e-6);
            assertEquals(32.0, bound.description().getTextureHeight(), 1e-6);

            RawYsmModel.RawGeometry geometry = CoreGeometryBaker.projectGeometry(source.document(), "legacy_sample");
            float[] expected = source.document().bindPose().rotations();
            assertEquals(expected[0], geometry.bones.get(0).rotation[0], 1e-6f);
            assertEquals(expected[1], geometry.bones.get(0).rotation[1], 1e-6f);
            assertEquals(expected[2], geometry.bones.get(0).rotation[2], 1e-6f);
        }
    }
}
