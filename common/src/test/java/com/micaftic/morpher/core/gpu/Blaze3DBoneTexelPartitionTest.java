package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.resource.models.GeometryDescription;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Headless proof for 26.1.2 RGBA8 page partitions (1,820 bones/page) and per-page draw plans. */
class Blaze3DBoneTexelPartitionTest {
    private static final int[] STRESS_BONES = {1_820, 2_000, 6_409, 16_384};
    private static final int[] STRESS_PAGES = {1, 2, 4, 10};

    @Test
    void pageGeometryMatchesMinimumGuaranteedRgba8TexelBufferSize() {
        assertEquals(36, Blaze3DBonePages.TEXELS_PER_BONE);
        assertEquals(144, Blaze3DBonePages.BONE_BYTES);
        assertEquals(65_536, Blaze3DBonePages.MIN_TEXEL_BUFFER_TEXELS);
        assertEquals(1_820, Blaze3DBonePages.MAX_BONES_PER_PAGE);
        assertEquals(65_520, Blaze3DBonePages.MAX_TEXELS_PER_PAGE);
        for (int i = 0; i < STRESS_BONES.length; i++) {
            int bones = STRESS_BONES[i];
            assertEquals(STRESS_PAGES[i], Blaze3DBonePages.pageCount(bones));
            int totalTexels = 0;
            int totalBytes = 0;
            for (int page = 0; page < STRESS_PAGES[i]; page++) {
                int inPage = Blaze3DBonePages.boneCountInPage(bones, page);
                assertTrue(inPage > 0 && inPage <= Blaze3DBonePages.MAX_BONES_PER_PAGE);
                assertEquals(inPage * 36, Blaze3DBonePages.pageTexels(bones, page));
                assertEquals(inPage * 144, Blaze3DBonePages.pageBytes(bones, page));
                assertTrue(Blaze3DBonePages.pageTexels(bones, page) <= 65_536);
                assertEquals(page * 1_820, Blaze3DBonePages.pageBase(page));
                totalTexels += Blaze3DBonePages.pageTexels(bones, page);
                totalBytes += Blaze3DBonePages.pageBytes(bones, page);
            }
            assertEquals(bones * 36, totalTexels);
            assertEquals(bones * 144, totalBytes);
        }
    }

    @Test
    void stressModelsPartitionIndicesByPageWithLocalBoneIds() {
        for (int i = 0; i < STRESS_BONES.length; i++) {
            int bones = STRESS_BONES[i];
            int pages = STRESS_PAGES[i];
            BuiltModel model = syntheticModel(bones);
            Blaze3DModelMeshBuilder.Blaze3DMeshData data = Blaze3DModelMeshBuilder.buildMeshData(model);
            assertNotNull(data);
            try {
                List<Blaze3DDrawPlan.DrawCommand> cutout = Blaze3DDrawPlan.commands(data.segments, 0, false);
                assertEquals(pages, cutout.size());
                int expectedFirst = 0;
                for (int page = 0; page < pages; page++) {
                    Blaze3DDrawPlan.DrawCommand cmd = cutout.get(page);
                    assertEquals(page, cmd.page());
                    assertEquals(page * 1_820, cmd.pageBase());
                    assertEquals(expectedFirst, cmd.firstIndex());
                    int expectedIndices = Blaze3DBonePages.boneCountInPage(bones, page) * 6;
                    assertEquals(expectedIndices, cmd.indexCount());
                    expectedFirst += expectedIndices;
                    int pageBones = Blaze3DBonePages.boneCountInPage(data.boneCount, cmd.page());
                    for (int k = 0; k < cmd.indexCount(); k++) {
                        int vertexIndex = data.indices.getInt((cmd.firstIndex() + k) * Integer.BYTES);
                        int localBone = data.vertices.getInt(vertexIndex * Blaze3DModelMesh.VERTEX_STRIDE + 24);
                        assertTrue(localBone >= 0 && localBone < pageBones);
                    }
                }
                assertEquals(data.indexCount, expectedFirst);
            } finally {
                data.release();
            }
        }
    }

    private static BuiltModel syntheticModel(int boneCount) {
        List<BuiltModel.BakedBone> bones = new ArrayList<>(boneCount);
        for (int i = 0; i < boneCount; i++) {
            BuiltModel.BakedBone bone = new BuiltModel.BakedBone();
            bone.name = "bone_" + i;
            bone.parentIdx = -1;
            bone.partMask = 1;
            BuiltModel.BakedCube cube = new BuiltModel.BakedCube();
            BuiltModel.BakedQuad quad = new BuiltModel.BakedQuad();
            quad.translucent = (i % 7) == 0;
            quad.setNormal(0f, 0f, 1f);
            quad.setVertex(0, 0f, 0f, 0f, 0f, 0f);
            quad.setVertex(1, 1f, 0f, 0f, 1f, 0f);
            quad.setVertex(2, 1f, 1f, 0f, 1f, 1f);
            quad.setVertex(3, 0f, 1f, 0f, 0f, 1f);
            cube.quads.add(quad);
            bone.cubes.add(cube);
            bones.add(bone);
        }
        BuiltModel model = new BuiltModel(
                new ModelBone[0],
                new String[37][0],
                new boolean[3],
                new GeometryDescription("geometry.rgba8_stress", 64, 64, 1, 1, new double[]{0, 0, 0}),
                new boolean[1]);
        model.bakedBones = bones;
        int[] order = new int[bones.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        model.bakedBoneOrder = order;
        return model;
    }
}
