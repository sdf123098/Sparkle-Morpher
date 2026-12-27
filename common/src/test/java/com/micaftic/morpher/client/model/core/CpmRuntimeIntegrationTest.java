package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.client.animation.controller.ImportedVanillaPoseController;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.ModelSourceKind;
import dev.spm.core.api.ResourceBudget;
import dev.spm.core.format.cpm.LegacySession;
import dev.spm.core.runtime.RemakeSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies end-to-end CPM Legacy &amp; Remake compatibility in the host adapter:
 * <ul>
 *   <li>CPM models are NOT stamped as {@code bbmodel_import}, do NOT get Bedrock/vanilla fallback
 *       clips, and preserve original bone casing for {@code LegacySession}/{@code RemakeSession}.</li>
 *   <li>Remake implied limb anchors match their Bedrock {@code *_c} child pivots in Core space
 *       (no detached shoulders or inward-folded flying arms).</li>
 *   <li>Both {@link LegacySession} and {@link RemakeSession} instantiate cleanly from
 *       {@link CpmRuntimeTemplate} and evaluate expressions/scripts + anchor rotations.</li>
 * </ul>
 */
class CpmRuntimeIntegrationTest {

    @Test
    void legacyCpmKeepsOwnMarkerBoneCaseAndEvaluatesVariables(@TempDir Path dir) throws Exception {
        String modelJson = """
                {
                  "modelId": "legacy_probe",
                  "modelName": "Legacy Probe",
                  "textureSize": [64, 64],
                  "variables": {
                    "left_arm_roll": "if(is_first_person, 0, -25)",
                    "right_arm_roll": "if(is_first_person, 0, 25)"
                  },
                  "bones": [
                    {
                      "id": "armLeft",
                      "parent": "left_arm",
                      "rotation": [0, 0, "var.left_arm_roll"],
                      "boxes": [{"coordinates": [-2, -8, 1, 2, 8, 2], "textureOffset": [0, 0]}]
                    },
                    {
                      "id": "armRight",
                      "parent": "right_arm",
                      "rotation": [0, 0, "var.right_arm_roll"],
                      "boxes": [{"coordinates": [0, -8, 1, 2, 8, 2], "textureOffset": [0, 0]}]
                    }
                  ]
                }
                """;
        Files.writeString(dir.resolve("model.json"), modelJson, StandardCharsets.UTF_8);

        try (CoreModelSource source = CoreModelSource.openFolder(dir)) {
            CoreModelImporter.Assembly assembly = CoreModelImporter.assemble(source, "cpm:legacy_probe");
            assertEquals(CpmRuntimeTemplate.CPM_LEGACY_EXTRA, assembly.raw().footer.extra);
            assertEquals(CpmRuntimeTemplate.CPM_LEGACY_EXTRA, assembly.bundle().getInfo().getExtra());

            // No Bedrock/bbmodel vanilla fallback clips injected.
            assertTrue(assembly.raw().mainEntity.animationFiles.isEmpty(),
                    "Legacy CPM must not receive synthetic bbmodel fallback animations");

            // Original camelCase bone names preserved.
            assertNotNull(findBone(assembly.raw().mainEntity.mainModel, "armLeft"));
            assertNotNull(findBone(assembly.raw().mainEntity.mainModel, "armRight"));
            assertNull(findBone(assembly.raw().mainEntity.mainModel, "armleft"));

            CpmRuntimeTemplate template = assembly.bundle().getMainModelData().getCpmRuntimeTemplate();
            assertNotNull(template);
            assertEquals(CpmRuntimeTemplate.Series.LEGACY, template.series());

            ResourceBudget budget = new ResourceBudget(8L << 20);
            try (LegacySession session = template.openLegacySession(budget)) {
                Map<String, Double> thirdPerson = new HashMap<>();
                thirdPerson.put("is_first_person", 0.0);
                thirdPerson.put("anchor.left_arm.rotation.z", -0.25);
                thirdPerson.put("anchor.right_arm.rotation.z", 0.25);
                BonePose pose = session.sample(0, 0.0, thirdPerson, new CancellationToken());
                int armLeft = template.document().skeleton().names().indexOf("armLeft");
                int armRight = template.document().skeleton().names().indexOf("armRight");
                int leftAnchor = template.document().skeleton().names().indexOf("left_arm");
                int rightAnchor = template.document().skeleton().names().indexOf("right_arm");

                assertEquals(Math.toRadians(-25), pose.rotationAt(armLeft, 2), 1e-5f);
                assertEquals(Math.toRadians(25), pose.rotationAt(armRight, 2), 1e-5f);
                assertEquals(-0.25f, pose.rotationAt(leftAnchor, 2), 1e-5f);
                assertEquals(0.25f, pose.rotationAt(rightAnchor, 2), 1e-5f);
                assertTrue(template.document().skeleton().pivot(leftAnchor, 0) < 0f);
                assertTrue(template.document().skeleton().pivot(rightAnchor, 0) > 0f);
            }
            assertEquals(0, budget.used());
        }
    }

    @Test
    void remakeCpmAnchorsAlignWithChildrenAndRunAnimationScript(@TempDir Path dir) throws Exception {
        String modelJson = """
                {
                  "name": "Remake Probe",
                  "skeleton": {
                    "type": "biped",
                    "param": {
                      "arm_interval": 6,
                      "arm_pivot_height": 17.5,
                      "leg_interval": 4,
                      "leg_length": 9
                    },
                    "left_arm": ["left_arm"],
                    "right_arm": ["right_arm"]
                  },
                  "parts": [{"name": "main_model"}]
                }
                """;
        String geoJson = """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": {
                      "identifier": "geometry.remake_probe",
                      "texture_width": 64,
                      "texture_height": 64
                    },
                    "bones": [
                      {"name": "left_arm_c", "pivot": [3, 17.5, 0], "cubes": [{"origin": [2, 8.5, -1], "size": [2, 9, 2], "uv": [0, 0]}]},
                      {"name": "right_arm_c", "pivot": [-3, 17.5, 0], "cubes": [{"origin": [-4, 8.5, -1], "size": [2, 9, 2], "uv": [0, 0]}]},
                      {"name": "left_leg_c", "pivot": [2, 9, 0], "cubes": [{"origin": [1, 0, -1], "size": [2, 9, 2], "uv": [0, 0]}]},
                      {"name": "right_leg_c", "pivot": [-2, 9, 0], "cubes": [{"origin": [-3, 0, -1], "size": [2, 9, 2], "uv": [0, 0]}]},
                      {"name": "ScarfTip", "parent": "left_arm_c", "pivot": [3, 15, 1], "cubes": [{"origin": [2, 12, 1], "size": [2, 3, 1], "uv": [0, 0]}]}
                    ]
                  }]
                }
                """;
        String script = """
                var tip;
                function init(entity, model) {
                    tip = model.getBone("ScarfTip");
                }
                function update(entity, model) {
                    tip.setRotationZ(15);
                }
                """;
        Files.writeString(dir.resolve("model.json"), modelJson, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("main_model.json"), geoJson, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("animation.js"), script, StandardCharsets.UTF_8);

        try (CoreModelSource source = CoreModelSource.openFolder(dir)) {
            CoreModelImporter.Assembly assembly = CoreModelImporter.assemble(source, "cpm:remake_probe");
            assertEquals(CpmRuntimeTemplate.CPM_REMAKE_EXTRA, assembly.raw().footer.extra);
            assertTrue(assembly.raw().mainEntity.animationFiles.isEmpty());
            assertNotNull(findBone(assembly.raw().mainEntity.mainModel, "ScarfTip"));

            CpmRuntimeTemplate template = assembly.bundle().getMainModelData().getCpmRuntimeTemplate();
            assertNotNull(template);
            assertEquals(CpmRuntimeTemplate.Series.REMAKE, template.series());
            assertFalse(template.animationScript().isEmpty());

            var rig = template.document().skeleton();
            for (String limb : new String[]{"left_arm", "right_arm", "left_leg", "right_leg"}) {
                int child = rig.names().indexOf(limb + "_c");
                int anchor = rig.parent(child);
                assertTrue(anchor >= 0, limb + " must have implied anchor");
                assertEquals(rig.pivot(child, 0), rig.pivot(anchor, 0), 1e-6f,
                        limb + " anchor X pivot must match child (no shoulder detachment)");
            }

            ResourceBudget budget = new ResourceBudget(8L << 20);
            try (RemakeSession session = template.openRemakeSession(budget)) {
                Map<String, Double> inputs = new HashMap<>();
                inputs.put("pose_fall_flying", 1.0);
                inputs.put("anchor.left_arm.rotation.z", -0.25);
                inputs.put("anchor.right_arm.rotation.z", 0.25);
                BonePose pose = session.sample(0, 1, inputs, new CancellationToken()).pose();
                int tipIdx = rig.names().indexOf("ScarfTip");
                int leftAnchor = rig.names().indexOf("left_arm");
                int rightAnchor = rig.names().indexOf("right_arm");
                assertEquals((float) Math.toRadians(15), pose.rotationAt(tipIdx, 2), 1e-5f);
                assertEquals(-0.25f, pose.rotationAt(leftAnchor, 2), 1e-5f);
                assertEquals(0.25f, pose.rotationAt(rightAnchor, 2), 1e-5f);
                // Negative X left_arm + negative Z rotates outward (-X); positive X right_arm + positive Z rotates outward (+X).
                assertTrue(rig.pivot(leftAnchor, 0) < 0f && pose.rotationAt(leftAnchor, 2) < 0f);
                assertTrue(rig.pivot(rightAnchor, 0) > 0f && pose.rotationAt(rightAnchor, 2) > 0f);
            }
            assertEquals(0, budget.used());
        }
    }

    @Test
    void vanillaAnchorPoseWritesExpectedJointKeys() {
        ImportedVanillaPoseController.VanillaAnchorPose anchor =
                new ImportedVanillaPoseController.VanillaAnchorPose(
                        "elytra_fly",
                        0.1f, -0.2f, 0.3f,
                        0f, 0f, 0f,
                        0.15f, 0f, -0.25f,
                        0.15f, 0f, 0.25f,
                        0f, 0f, 0f,
                        0f, 0f, 0f);
        Map<String, Double> out = new HashMap<>();
        anchor.putAnchorInputs(out);
        assertEquals(-0.25, out.get("anchor.left_arm.rotation.z"), 1e-6);
        assertEquals(0.25, out.get("anchor.right_arm.rotation.z"), 1e-6);
        assertEquals(-0.2, out.get("anchor.head.rotation.y"), 1e-6);
    }

    @Test
    void wrappedCpmZipWithGeoAndBbmodelRoutesToCpmArchiveAndLoadsScript() throws Exception {
        String modelJson = """
                {
                  "name": "Wrapped Remake",
                  "skeleton": {"type": "biped", "param": {"arm_interval": 6, "arm_pivot_height": 17.5}},
                  "parts": [{"name": "body.geo.json"}]
                }
                """;
        String geoJson = """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": {"identifier": "geometry.wrapped", "texture_width": 8, "texture_height": 8},
                    "bones": [
                      {"name": "left_arm_c", "pivot": [3, 17.5, 0], "cubes": [{"origin": [2, 8.5, -1], "size": [2, 9, 2], "uv": [0, 0]}]}
                    ]
                  }]
                }
                """;
        String script = "function update(e, m) { m.getBone(\"left_arm_c\").setRotationZ(-10); }";
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(baos)) {
            writeZipEntry(zip, "WrappedRemake/model.json", modelJson.getBytes(StandardCharsets.UTF_8));
            writeZipEntry(zip, "WrappedRemake/body.geo.json", geoJson.getBytes(StandardCharsets.UTF_8));
            writeZipEntry(zip, "WrappedRemake/backup.bbmodel", "{}".getBytes(StandardCharsets.UTF_8));
            writeZipEntry(zip, "WrappedRemake/animation.js", script.getBytes(StandardCharsets.UTF_8));
        }
        byte[] zipBytes = baos.toByteArray();
        assertEquals(ModelSourceKind.UNKNOWN, CoreModelSource.classify(zipBytes, "wrapped.zip"));
        try (CoreModelSource source = CoreModelSource.open(zipBytes, "wrapped.zip")) {
            CoreModelImporter.Assembly assembly = CoreModelImporter.assemble(source, "cpm:wrapped");
            assertEquals(CpmRuntimeTemplate.CPM_REMAKE_EXTRA, assembly.raw().footer.extra);
            CpmRuntimeTemplate template = assembly.bundle().getMainModelData().getCpmRuntimeTemplate();
            assertNotNull(template);
            assertTrue(template.animationScript().contains("setRotationZ(-10)"),
                    "Subdirectory-wrapped CPM ZIP must load animation.js");
            var rig = template.document().skeleton();
            int child = rig.names().indexOf("left_arm_c");
            int anchor = rig.parent(child);
            assertEquals(rig.pivot(child, 0), rig.pivot(anchor, 0), 1e-6f);
        }
    }

    @Test
    void multiMaterialCpmStitchesVerticalAtlasAndRemapsUvs(@TempDir Path dir) throws Exception {
        String modelJson = """
                {
                  "name": "Dual Tex",
                  "skeleton": {"type": "biped"},
                  "parts": [
                    {"name": "part_a", "texture": "red.png"},
                    {"name": "part_b", "texture": "blue.png"}
                  ]
                }
                """;
        String geoA = """
                {"format_version":"1.12.0","minecraft:geometry":[{"description":{"identifier":"geometry.a","texture_width":8,"texture_height":8},
                "bones":[{"name":"bone_a","cubes":[{"origin":[0,0,0],"size":[2,2,2],"uv":[0,0]}]}]}]}
                """;
        String geoB = """
                {"format_version":"1.12.0","minecraft:geometry":[{"description":{"identifier":"geometry.b","texture_width":8,"texture_height":8},
                "bones":[{"name":"bone_b","cubes":[{"origin":[4,0,0],"size":[2,2,2],"uv":[0,0]}]}]}]}
                """;
        Files.writeString(dir.resolve("model.json"), modelJson, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("part_a.json"), geoA, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("part_b.json"), geoB, StandardCharsets.UTF_8);
        Files.write(dir.resolve("red.png"), solidPng(8, 8, Color.RED));
        Files.write(dir.resolve("blue.png"), solidPng(8, 8, Color.BLUE));

        try (CoreModelSource source = CoreModelSource.openFolder(dir)) {
            CoreModelImporter.Assembly assembly = CoreModelImporter.assemble(source, "cpm:dual_tex");
            assertEquals(1, assembly.raw().mainEntity.textures.size());
            RawYsmModel.RawTexture atlas = assembly.raw().mainEntity.textures.values().iterator().next();
            assertEquals(8, atlas.width);
            assertEquals(16, atlas.height);
            RawYsmModel.RawBone boneA = findBone(assembly.raw().mainEntity.mainModel, "0/bone_a");
            RawYsmModel.RawBone boneB = findBone(assembly.raw().mainEntity.mainModel, "1/bone_b");
            assertNotNull(boneA);
            assertNotNull(boneB);
            for (float v : boneA.cubes.get(0).faces.get(0).v) {
                assertTrue(v >= 0.0f && v <= 0.5001f, "part_a V must map into top half of atlas: " + v);
            }
            for (float v : boneB.cubes.get(0).faces.get(0).v) {
                assertTrue(v >= 0.4999f && v <= 1.0001f, "part_b V must map into bottom half of atlas: " + v);
            }
        }
    }

    @Test
    void untexturedCpmAssemblesWithoutEmptyTextureCrash(@TempDir Path dir) throws Exception {
        String modelJson = """
                {
                  "modelId": "untex",
                  "modelName": "Untextured",
                  "bones": [
                    {"id": "head_c", "parent": "head", "boxes": [{"coordinates": [-2, 0, 2, 4, 4, 4]}]}
                  ]
                }
                """;
        Files.writeString(dir.resolve("model.json"), modelJson, StandardCharsets.UTF_8);
        try (CoreModelSource source = CoreModelSource.openFolder(dir)) {
            CoreModelImporter.Assembly assembly = CoreModelImporter.assemble(source, "cpm:untex");
            assertEquals(CpmRuntimeTemplate.CPM_LEGACY_EXTRA, assembly.raw().footer.extra);
            assertTrue(assembly.raw().mainEntity.textures.isEmpty());
            assertNotNull(assembly.bundle().getMainModelData().getCpmRuntimeTemplate());
        }
    }

    @Test
    void legacyImplicitTextureSizeUsesActualImageDimensions(@TempDir Path dir) throws Exception {
        String modelJson = """
                {
                  "modelId": "implicit_hd",
                  "modelName": "Implicit HD",
                  "bones": [
                    {
                      "id": "head_c",
                      "parent": "head",
                      "texture": "tex.hd",
                      "boxes": [{"textureOffset": [96, 96], "coordinates": [-4, 0, 4, 8, 8, 8]}]
                    }
                  ]
                }
                """;
        Files.writeString(dir.resolve("model.json"), modelJson, StandardCharsets.UTF_8);
        Files.write(dir.resolve("hd.png"), solidPng(128, 128, Color.GREEN));

        try (CoreModelSource source = CoreModelSource.openFolder(dir)) {
            CoreModelImporter.Assembly assembly = CoreModelImporter.assemble(source, "cpm:implicit_hd");
            RawYsmModel.RawBone head = findBone(assembly.raw().mainEntity.mainModel, "head_c");
            assertNotNull(head);
            for (RawYsmModel.RawFace face : head.cubes.get(0).faces) {
                for (float u : face.u) {
                    assertTrue(u >= -0.001f && u <= 1.001f, "Implicit 128x128 U must stay in [0,1]: " + u);
                }
                for (float v : face.v) {
                    assertTrue(v >= -0.001f && v <= 1.001f, "Implicit 128x128 V must stay in [0,1]: " + v);
                }
            }
        }
    }

    @Test
    void legacyExplicitTextureSizeIsNotRescaledForHdTexture(@TempDir Path dir) throws Exception {
        String modelJson = """
                {
                  "modelId": "explicit_hd",
                  "modelName": "Explicit HD",
                  "bones": [
                    {
                      "id": "head_c",
                      "parent": "head",
                      "texture": "tex.hd",
                      "textureSize": [64, 64],
                      "boxes": [{"textureOffset": [32, 32], "coordinates": [-4, 0, 4, 8, 8, 8]}]
                    }
                  ]
                }
                """;
        Files.writeString(dir.resolve("model.json"), modelJson, StandardCharsets.UTF_8);
        Files.write(dir.resolve("hd.png"), solidPng(128, 128, Color.BLUE));

        try (CoreModelSource source = CoreModelSource.openFolder(dir)) {
            CoreModelImporter.Assembly assembly = CoreModelImporter.assemble(source, "cpm:explicit_hd");
            RawYsmModel.RawBone head = findBone(assembly.raw().mainEntity.mainModel, "head_c");
            assertNotNull(head);
            float maxU = 0f;
            for (RawYsmModel.RawFace face : head.cubes.get(0).faces) {
                for (float u : face.u) {
                    maxU = Math.max(maxU, u);
                }
            }
            // Box [32..32+16+16=64] on explicit 64x64 grid must reach u=1.0, not be halved to 0.5
            assertTrue(maxU > 0.75f && maxU <= 1.001f, "Explicit 64x64 grid must not be halved: maxU=" + maxU);
        }
    }

    private static void writeZipEntry(ZipOutputStream zip, String name, byte[] bytes) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static byte[] solidPng(int w, int h, Color color) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y, color.getRGB());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static RawYsmModel.RawBone findBone(RawYsmModel.RawGeometry geometry, String name) {
        for (RawYsmModel.RawBone bone : geometry.bones) {
            if (name.equals(bone.name)) {
                return bone;
            }
        }
        return null;
    }
}
