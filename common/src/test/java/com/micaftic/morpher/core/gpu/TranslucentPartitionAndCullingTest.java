package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.resource.bundle.TextureAlphaAnalyzer;
import com.micaftic.morpher.resource.models.GeometryDescription;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TranslucentPartitionAndCullingTest {

    private static RawYsmModel.RawFace faceWithUv(float u0, float v0, float u1, float v1) {
        RawYsmModel.RawFace face = new RawYsmModel.RawFace();
        face.positions = new float[][]{{0, 0, 0}, {1, 0, 0}, {1, 1, 0}, {0, 1, 0}};
        face.u = new float[]{u0, u1, u1, u0};
        face.v = new float[]{v0, v0, v1, v1};
        face.normal = new float[]{0, 0, 1};
        return face;
    }

    @Test
    void textureAlphaAnalyzer_distinguishesCutoutFromColoredTranslucency() {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        // Top-left 4x4: solid opaque (alpha 255)
        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 4; y++) {
                img.setRGB(x, y, 0xFFFFFFFF);
            }
        }
        // Top-right 4x4: cutout (alpha 0 and 255 only)
        for (int x = 4; x < 8; x++) {
            for (int y = 0; y < 4; y++) {
                img.setRGB(x, y, ((x + y) % 2 == 0) ? 0xFFFFFFFF : 0x00000000);
            }
        }
        // Bottom-left 4x4: semi-transparent (alpha 128)
        for (int x = 0; x < 4; x++) {
            for (int y = 4; y < 8; y++) {
                img.setRGB(x, y, 0x80FFFFFF);
            }
        }
        // Bottom-right 4x4: fully invisible (alpha 0)

        TextureAlphaAnalyzer analyzer = new TextureAlphaAnalyzer(new BufferedImage[]{img}, 1);

        assertEquals(TextureAlphaAnalyzer.STATE_OPAQUE, analyzer.scan(faceWithUv(0f, 0f, 0.5f, 0.5f)));
        assertFalse(analyzer.lastFaceHadColoredTranslucent(), "Opaque face must not enter translucent pass");

        assertEquals(TextureAlphaAnalyzer.STATE_TRANSLUCENT, analyzer.scan(faceWithUv(0.5f, 0f, 1.0f, 0.5f)));
        assertFalse(analyzer.lastFaceHadColoredTranslucent(), "Cutout-only face (alpha 0/255) must skip translucent pass");

        assertEquals(TextureAlphaAnalyzer.STATE_TRANSLUCENT, analyzer.scan(faceWithUv(0f, 0.5f, 0.5f, 1.0f)));
        assertTrue(analyzer.lastFaceHadColoredTranslucent(), "Semi-transparent face (0<alpha<255) must enter translucent pass");
        assertTrue(analyzer.getResults()[0], "Texture must still be marked translucent");

        assertEquals(TextureAlphaAnalyzer.STATE_INVISIBLE, analyzer.scan(faceWithUv(0.5f, 0.5f, 1.0f, 1.0f)));
        assertFalse(analyzer.lastFaceHadColoredTranslucent(), "Invisible face must not enter translucent pass");
    }

    @Test
    void gpuMeshDataBuilder_partitionsOpaqueAndTranslucentIndices() {
        BuiltModel model = new BuiltModel(
                new ModelBone[]{new ModelBone("root", false, false, false, 0, 0, 0, 0, 0, 0)},
                new String[37][0],
                new boolean[]{false, false, false},
                new GeometryDescription("test", 16, 16, 0, 0, new double[]{0, 0, 0}),
                new boolean[]{true}
        );

        BuiltModel.BakedBone body = new BuiltModel.BakedBone();
        body.name = "body";
        body.partMask = 0;
        BuiltModel.BakedCube c0 = new BuiltModel.BakedCube();
        c0.cullable = true;
        c0.quads.add(makeQuad(false));
        c0.quads.add(makeQuad(false));
        c0.quads.add(makeQuad(true));
        body.cubes.add(c0);

        BuiltModel.BakedBone leftArm = new BuiltModel.BakedBone();
        leftArm.name = "LeftArm";
        leftArm.partMask = 1;
        BuiltModel.BakedCube c1 = new BuiltModel.BakedCube();
        c1.cullable = true;
        c1.quads.add(makeQuad(false));
        c1.quads.add(makeQuad(true));
        leftArm.cubes.add(c1);

        BuiltModel.BakedBone rightArm = new BuiltModel.BakedBone();
        rightArm.name = "RightArm";
        rightArm.partMask = 2;
        BuiltModel.BakedCube c2 = new BuiltModel.BakedCube();
        c2.cullable = false;
        c2.quads.add(makeQuad(false));
        rightArm.cubes.add(c2);

        model.bakedBones = List.of(body, leftArm, rightArm);

        GpuMeshData data = GpuMeshDataBuilder.build(model);
        assertNotNull(data);
        try {
            assertEquals(6 * 4, data.vertexCount);
            assertEquals(6 * 6, data.indexCount);
            // 4 opaque quads (24 indices) followed by 2 translucent quads (12 indices)
            assertEquals(24, data.translucentStart);
            assertEquals(12, data.translucentCount);
            assertEquals(6, data.partMask1Count);
            assertEquals(6, data.partMask1TransCount);
            assertEquals(6, data.partMask2Count);
            assertEquals(0, data.partMask2TransCount);
            assertEquals(0, data.partMask3Count);
            assertEquals(0, data.partMask3TransCount);
        } finally {
            data.release();
        }
    }

    @Test
    void conservativeRenderOnly_preservesPerCubeCulling() {
        BuiltModel model = new BuiltModel(
                new ModelBone[]{new ModelBone("root", false, false, false, 0, 0, 0, 0, 0, 0)},
                new String[37][0],
                new boolean[]{false, false, false},
                new GeometryDescription("test", 16, 16, 0, 0, new double[]{0, 0, 0}),
                new boolean[]{false}
        );
        BuiltModel.BakedBone bone = new BuiltModel.BakedBone();
        bone.name = "body";
        BuiltModel.BakedCube solidCube = new BuiltModel.BakedCube();
        solidCube.cullable = true;
        solidCube.quads.add(makeQuad(false));
        BuiltModel.BakedCube negCube = new BuiltModel.BakedCube();
        negCube.cullable = false;
        negCube.quads.add(makeQuad(false));
        bone.cubes.add(solidCube);
        bone.cubes.add(negCube);
        List<BuiltModel.BakedBone> bones = new java.util.ArrayList<>();
        bones.add(bone);
        for (int i = 0; i < 12; i++) {
            BuiltModel.BakedBone rotated = new BuiltModel.BakedBone();
            rotated.name = "rot_" + i;
            rotated.rotX = 1.0f;
            bones.add(rotated);
        }
        model.bakedBones = bones;

        com.micaftic.morpher.resource.ModelOptimizationStats stats = new com.micaftic.morpher.resource.ModelOptimizationStats();
        stats.negativeSizedFaces = 12;
        stats.quadsAfter = 2000;
        model.optimizationStats = stats;

        assertTrue(model.ensureConservativeRenderOnly());
        assertTrue(solidCube.cullable, "Solid positive-sized cube must stay cullable");
        assertFalse(negCube.cullable, "Negative-sized cube must remain non-cullable");
    }

    private static BuiltModel.BakedQuad makeQuad(boolean translucent) {
        BuiltModel.BakedQuad q = new BuiltModel.BakedQuad();
        q.translucent = translucent;
        q.setNormal(0, 0, 1);
        q.setVertex(0, 0, 0, 0, 0, 0);
        q.setVertex(1, 1, 0, 0, 1, 0);
        q.setVertex(2, 1, 1, 0, 1, 1);
        q.setVertex(3, 0, 1, 0, 0, 1);
        return q;
    }
}
