package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.client.ClientModelInfo;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.model.MainModelData;
import com.micaftic.morpher.client.model.core.CoreTextureBinder.BoundTextures;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.resource.bundle.ClientModelBundleAssembler;
import com.micaftic.morpher.resource.bundle.TextureDecoder;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.ModelDocument;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 适配层结构测试：内核 {@code ModelDocument} → 宿主 {@code BuiltModel} / {@code AnimationClipSet}
 * / {@code OuterFileTexture}。每条断言都钉住一处「单位或符号」的换算，防止适配层悄悄漂移。
 */
class CoreModelImportTest {

    private static final int TEX_SIZE = 16;

    /** 真 PNG（ImageIO 写出的 16×16），避免用不可解码的微型 base64 造成假失败。 */
    private static String embeddedPng() {
        try {
            java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                    TEX_SIZE, TEX_SIZE, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < TEX_SIZE; y++) {
                for (int x = 0; x < TEX_SIZE; x++) {
                    image.setRGB(x, y, 0xFF3366CC);
                }
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("PNG fixture", failure);
        }
    }

    private static String fixture() {
        String source = embeddedPng();
        return """
                {
                  "meta": { "format_version": "4.5", "model_format": "free" },
                  "resolution": { "width": 16, "height": 16 },
                  "name": "Core Fixture",
                  "model_identifier": "fixture:core",
                  "elements": [
                    {
                      "uuid": "cube-arm",
                      "type": "cube",
                      "name": "arm_cube",
                      "from": [0, 0, 0],
                      "to": [2, 8, 2],
                      "origin": [2, 10, 0],
                      "faces": {
                        "north": { "uv": [0, 0, 2, 8], "texture": 0 },
                        "south": { "uv": [2, 0, 4, 8], "texture": 0 },
                        "east":  { "uv": [4, 0, 6, 8], "texture": 0 },
                        "west":  { "uv": [6, 0, 8, 8], "texture": 0 },
                        "up":    { "uv": [0, 8, 2, 10], "texture": 0 },
                        "down":  { "uv": [2, 8, 4, 10], "texture": 0 }
                      }
                    }
                  ],
                  "outliner": [
                    {
                      "name": "body",
                      "uuid": "group-body",
                      "origin": [0, 12, 0],
                      "rotation": [10, 0, 0],
                      "children": [
                        {
                          "name": "RightArm",
                          "uuid": "group-arm",
                          "origin": [2, 10, 0],
                          "children": [ "cube-arm" ]
                        }
                      ]
                    }
                  ],
                  "textures": [
                    { "uuid": "tex-1", "name": "skin", "width": 16, "height": 16, "source": "%s" }
                  ],
                  "animations": [
                    {
                      "uuid": "anim-1", "name": "wave", "loop": "hold", "length": 1.0,
                      "animators": {
                        "a1": { "name": "RightArm", "type": "bone", "rotation": { "0": [0, 0, 0], "1": [0, 45, 0] } }
                      }
                    }
                  ]
                }
                """.formatted(source);
    }

    @Test
    void kernelDocumentProjectsToHostGeometryWithIdenticalUnits() throws Exception {
        try (CoreModelSource source = CoreModelSource.open(fixture().getBytes(StandardCharsets.UTF_8), "core.bbmodel")) {
            ModelDocument document = source.document();
            RawYsmModel.RawGeometry geometry = CoreGeometryBaker.projectGeometry(document, "core_fixture");

            // pivot：内核 block 单位 → 宿主像素（渲染端再 /16）
            RawYsmModel.RawBone body = findBone(geometry, "body");
            assertNotNull(body, "outliner 组必须成为骨骼");
            assertEquals(12.0f, body.pivot[1], 1e-4f, "origin y=12 → 像素 12");
            assertEquals(0.0f, body.parentName.isEmpty() ? 0.0f : 1.0f, 0.0f, "根骨 parentName 为空");

            // bind rotation：作者 10° → 宿主 (-x, -y, +z) 弧度
            assertEquals(-Math.toRadians(10.0), body.rotation[0], 1e-5, "X 轴取负");
            assertEquals(0.0, body.rotation[1], 1e-6);
            assertEquals(0.0, body.rotation[2], 1e-6);

            // 立方体面：内核 mesh → 6 个 quad，UV 已归一化到 0..1
            int faces = 0;
            float maxU = 0f;
            for (RawYsmModel.RawBone bone : geometry.bones) {
                for (RawYsmModel.RawCube cube : bone.cubes) {
                    faces += cube.faces.size();
                    for (RawYsmModel.RawFace face : cube.faces) {
                        for (float u : face.u) {
                            maxU = Math.max(maxU, u);
                        }
                    }
                }
            }
            assertEquals(6, faces, "一个 cube 的 6 个面必须都落地");
            assertTrue(maxU <= 1.0f && maxU > 0.0f, "UV 必须已归一化：" + maxU);
        }
    }

    @Test
    void textureBinderUsesMaterialResourcesAndKeepsPngBytes() throws Exception {
        try (CoreModelSource source = CoreModelSource.open(fixture().getBytes(StandardCharsets.UTF_8), "core.bbmodel")) {
            BoundTextures textures = CoreTextureBinder.bind(source, "core_fixture");
            assertEquals(1, textures.rawTextures().size(), "一个材质 → 一张贴图");
            RawYsmModel.RawTexture raw = textures.rawTextures().values().iterator().next();
            assertEquals("skin", raw.name, "贴图名取作者 name");
            assertTrue(TextureDecoder.isPng(raw.data), "宿主贴图必须是 PNG 字节");
            assertEquals(TEX_SIZE, raw.width, "宽度取解码后的光栅");
            assertEquals(TEX_SIZE, raw.height, "高度取解码后的光栅");
            assertFalse(textures.textureBytesMissing(), "夹具的内嵌贴图必须能取到字节");
        }
    }

    @Test
    void assembledBundleExposesBuiltModelAndClipSpec() throws Exception {
        CoreModelImporter.Assembly assembly = CoreModelImporter.assemble(
                fixture().getBytes(StandardCharsets.UTF_8), "core.bbmodel", "core_fixture");
        ClientModelInfo bundle = ClientModelBundleAssembler.buildCoreBundle(assembly);
        MainModelData data = bundle.getMainModelData();

        assertEquals(2, data.getModels().size(), "主 + 手臂两条 mesh");
        BuiltModel main = data.getModels().get(0);
        assertNotNull(main.bakedBones, "几何必须走宿主唯一的烘焙后端（bakedBones 已填）");
        assertFalse(main.bakedBones.isEmpty(), "烘焙后必须有骨骼");
        ModelBone rightArm = null;
        for (ModelBone bone : main.bones) {
            if ("RightArm".equals(bone.getName())) {
                rightArm = bone;
            }
        }
        assertNotNull(rightArm, "右臂骨必须保留原始骨名");
        assertEquals(2, rightArm.partMask, "归一化骨名 rightArm → partMask=2（第一人称手部分区）");

        AnimationClipSet clips = data.getAnimations().get(CoreClipRuntime.ANIMATION_FILE_KEY);
        assertNotNull(clips, "动画文件键必须是 animation-main");
        assertNotNull(clips.getAnimations().get("wave"), "内核 clip 必须成为 ClipSpec");
        assertEquals(1.0, clips.getAnimations().get("wave").lengthSeconds(), 1e-5);
        assertTrue(clips.getAnimations().get("wave").isCoreBacked(), "C6: Core clip must attach CoreClipRuntime");
        assertTrue(clips.getAnimations().get("wave").raw().boneAnimations.isEmpty(),
                "C6: Core clip must keep metadata only with zero keyframe write-back");
        assertNotNull(data.getCoreClipRuntime(), "C6: MainModelData must carry CoreClipRuntime");
        var sampledWave = data.getCoreClipRuntime().sample("wave", 1.0, 1.0 / 60.0);
        int rightArmIdx = assembly.document().skeleton().names().indexOf("RightArm");
        assertTrue(rightArmIdx >= 0);
        // Core library returns Blockbench/host radians on sample directly
        assertTrue(Math.abs(sampledWave.rotations()[rightArmIdx * 3 + 1]) > 0.5,
                "C6: CoreClipRuntime must sample wave directly from BbmodelAnimationSource");

        // Verify C6 CoreClipRuntime survives YSMBinarySerializer/Deserializer round-trip
        byte[] serialized;
        try (var buf = com.micaftic.morpher.resource.YSMBinarySerializer.serialize(assembly.raw(), 32, true)) {
            serialized = buf.toArray();
        }
        try (var deserializer = new com.micaftic.morpher.resource.YSMBinaryDeserializer(serialized, 32)) {
            RawYsmModel restoredRaw = deserializer.deserialize();
            ClientModelInfo restoredInfo = ClientModelBundleAssembler.buildParsedBundle(restoredRaw, "core_fixture");
            assertNotNull(restoredInfo.getMainModelData().getCoreClipRuntime(),
                    "C6: cache round-trip must preserve CoreClipRuntime");
            assertTrue(restoredInfo.getMainModelData().getCoreClipRuntime().contains("wave"));
        }

        assertEquals("sparkle_morpher:bbmodel_import", bundle.getInfo().getExtra(),
                "导入标记决定 ModelAssemblyFactory 走 vanilla humanoid 动作预设");
    }

    private static RawYsmModel.RawBone findBone(RawYsmModel.RawGeometry geometry, String name) {
        for (RawYsmModel.RawBone bone : geometry.bones) {
            if (bone.name != null && bone.name.toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT))) {
                return bone;
            }
        }
        return null;
    }
}
