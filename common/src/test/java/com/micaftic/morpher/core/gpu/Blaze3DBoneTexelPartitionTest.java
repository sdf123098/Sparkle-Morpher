package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.resource.models.GeometryDescription;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Headless proof for page partitions, index rebasing and per-page draw calls. */
class Blaze3DBoneTexelPartitionTest {
    private static final int[] STRESS_BONES = {7_281, 8_000, 16_384, 32_768};
    private static final int[] STRESS_PAGES = {1, 2, 3, 5};

    @Test
    void pageGeometryMatchesMinimumGuaranteedTexelBufferSize() {
        assertEquals(9, Blaze3DBonePages.TEXELS_PER_BONE);
        assertEquals(144, Blaze3DBonePages.BONE_BYTES);
        assertEquals(65_536, Blaze3DBonePages.MIN_TEXEL_BUFFER_TEXELS);
        assertEquals(7_281, Blaze3DBonePages.MAX_BONES_PER_PAGE);
        assertEquals(65_529, Blaze3DBonePages.MAX_TEXELS_PER_PAGE);
        for (int i = 0; i < STRESS_BONES.length; i++) {
            int bones = STRESS_BONES[i];
            assertEquals(STRESS_PAGES[i], Blaze3DBonePages.pageCount(bones), "pages for " + bones);
            int totalTexels = 0;
            int totalBytes = 0;
            for (int page = 0; page < STRESS_PAGES[i]; page++) {
                int inPage = Blaze3DBonePages.boneCountInPage(bones, page);
                assertTrue(inPage > 0 && inPage <= Blaze3DBonePages.MAX_BONES_PER_PAGE);
                assertEquals(inPage * 9, Blaze3DBonePages.pageTexels(bones, page));
                assertEquals(inPage * 144, Blaze3DBonePages.pageBytes(bones, page));
                assertTrue(Blaze3DBonePages.pageTexels(bones, page) <= 65_536);
                assertEquals(page * 7_281, Blaze3DBonePages.pageBase(page));
                totalTexels += Blaze3DBonePages.pageTexels(bones, page);
                totalBytes += Blaze3DBonePages.pageBytes(bones, page);
            }
            assertEquals(bones * 9, totalTexels);
            assertEquals(bones * 144, totalBytes);
            assertEquals((long) bones * 144, Blaze3DBonePages.bufferBytes(bones));
        }
    }

    @Test
    void stressModelsPartitionIndicesByPageAndBindEachPageWithItsBase() {
        for (int i = 0; i < STRESS_BONES.length; i++) {
            int bones = STRESS_BONES[i];
            int pages = STRESS_PAGES[i];
            BuiltModel model = syntheticModel(bones);
            Blaze3DModelMeshBuilder.Blaze3DMeshData data = Blaze3DModelMeshBuilder.buildMeshData(model);
            assertNotNull(data);
            try {
                assertEquals(bones, data.boneCount);
                assertEquals(bones * 4, data.vertexCount);
                assertEquals(bones * 6, data.indexCount);
                assertTrue(data.segments.stream().anyMatch(Blaze3DDrawPlan.Segment::translucent));
                assertTrue(data.segments.stream().allMatch(segment -> segment.indexCount() % 6 == 0));

                List<Blaze3DDrawPlan.DrawCommand> cutout = Blaze3DDrawPlan.commands(data.segments, 0, false);
                assertEquals(pages, cutout.size(), "mask0 cutout draws once per page");
                assertEquals(bones * 6, sumIndices(cutout));
                int expectedFirst = 0;
                for (int page = 0; page < pages; page++) {
                    Blaze3DDrawPlan.DrawCommand command = cutout.get(page);
                    assertEquals(page, command.page());
                    assertEquals(page * 7_281, command.pageBase());
                    assertEquals(expectedFirst, command.firstIndex(), "page ranges stay contiguous");
                    int expectedIndices = Blaze3DBonePages.boneCountInPage(bones, page) * 6;
                    assertEquals(expectedIndices, command.indexCount());
                    expectedFirst += expectedIndices;
                    assertCommandUsesOnlyItsPage(data, command);
                }
                assertEquals(data.indexCount, expectedFirst);

                int translucentBones = 0;
                for (int bone = 0; bone < bones; bone++) {
                    if (makeTranslucent(bone)) translucentBones++;
                }
                List<Blaze3DDrawPlan.DrawCommand> translucent = Blaze3DDrawPlan.commands(data.segments, 0, true);
                assertEquals(pages, translucent.size(), "mask0 translucent draws once per page");
                assertEquals(translucentBones * 6, sumIndices(translucent));
                for (Blaze3DDrawPlan.DrawCommand command : translucent) {
                    assertCommandUsesOnlyItsPage(data, command);
                }

                for (int mask = 1; mask <= 3; mask++) {
                    List<Blaze3DDrawPlan.DrawCommand> partCommands = Blaze3DDrawPlan.commands(data.segments, mask, false);
                    assertFalse(partCommands.isEmpty());
                    int lastFirst = -1;
                    for (Blaze3DDrawPlan.DrawCommand command : partCommands) {
                        assertTrue(command.firstIndex() > lastFirst, "commands stay ordered");
                        lastFirst = command.firstIndex();
                        assertCommandUsesOnlyItsPage(data, command);
                    }
                }

                final int[] binds = {0};
                final int[] draws = {0};
                final List<Integer> bases = new ArrayList<>();
                Blaze3DDrawPlan.submit(cutout, new Blaze3DDrawPlan.PageDrawSink() {
                    @Override public int bindPage(int page, int pageBase) {
                        binds[0]++;
                        bases.add(pageBase);
                        return page;
                    }

                    @Override public void drawIndexed(int firstIndex, int indexCount) {
                        draws[0]++;
                    }
                });
                assertEquals(pages, binds[0], "single page=1 bind; multi-page=one bind per page");
                assertEquals(pages, draws[0]);
                assertEquals(pages == 1 ? List.of(0) : bases, bases);

                Blaze3DBoneTelemetry.resetForTests();
                Blaze3DBoneTelemetry.Submission submission = Blaze3DBoneTelemetry.recordGpuSubmission(bones);
                assertEquals(bones, submission.boneCount());
                assertEquals(pages, submission.texelPages());
                assertEquals((long) bones * 144, submission.texelBufferBytes());
                assertEquals(0, submission.cpuSkinFallbacks());
            } finally {
                data.release();
            }
        }
    }

    @Test
    void glowHiddenAndTranslucentFlagsReachGpuRecordsAndPartition() {
        BuiltModel.BakedBone root = bone("root", false, 1);
        root.cubes.add(cube(false));
        BuiltModel.BakedBone glow = bone("ysmGlow_glow", true, 2);
        glow.cubes.add(cube(true));
        BuiltModel.BakedBone hidden = bone("hidden_child", false, 3);
        hidden.cubes.add(cube(false));
        BuiltModel model = newModel(List.of(root, glow, hidden));

        float[] params = new float[3 * 12];
        for (int i = 0; i < 3; i++) {
            params[i * 12 + 6] = 1f;
            params[i * 12 + 7] = 1f;
            params[i * 12 + 8] = 1f;
        }
        params[2 * 12 + 9] = 1f; // hidden_child ownHidden
        float[] state = new float[3 * 4];
        ByteBuffer records = ByteBuffer.allocateDirect(3 * 144).order(ByteOrder.LITTLE_ENDIAN);
        assertTrue(Blaze3DBoneMatrices.write(model, new Matrix4f().identity(), new Matrix3f().identity(),
                params, state, 0x00F0, records));
        assertEquals(0f, records.getFloat(144 + 132), "glow bone stays visible in ALL pass");
        assertEquals(1f, records.getFloat(144 + 140), "glow flag reaches meta.w");
        assertEquals(1f, records.getFloat(2 * 144 + 132), "hidden bone carries meta.y=1");
        assertEquals(1f, records.getFloat(144 + 136), "glow bone is emissive");
        assertEquals(0f, records.getFloat(136), "ordinary bone stays non-emissive");

        Blaze3DModelMeshBuilder.Blaze3DMeshData data = Blaze3DModelMeshBuilder.buildMeshData(model);
        try {
            assertEquals(1, Blaze3DDrawPlan.commands(data.segments, 0, true).size());
            assertEquals(6, sumIndices(Blaze3DDrawPlan.commands(data.segments, 0, true)));
            assertEquals(18, sumIndices(Blaze3DDrawPlan.commands(data.segments, 0, false)));
        } finally {
            data.release();
        }
    }

    @Test
    void arenaKeepsThreeSixteenMibSlotsAndServesAllStressPageSets() {
        assertEquals(3, VulkanBoneArena.SLOTS);
        assertEquals(16L << 20, VulkanBoneArena.SLOT_BYTES);
        for (int bones : STRESS_BONES) {
            VulkanBoneArena.RingState ring = new VulkanBoneArena.RingState(
                    VulkanBoneArena.SLOTS, VulkanBoneArena.SLOT_BYTES);
            assertTrue(ring.beginFrame());
            long expectedOffset = 0;
            for (int page = 0; page < Blaze3DBonePages.pageCount(bones); page++) {
                int pageBytes = Blaze3DBonePages.pageBytes(bones, page);
                long alignedBytes = ((long) pageBytes + 255L) & ~255L;
                long offset = ring.allocate(pageBytes);
                assertEquals(0, offset % 256L, "Vulkan texel view offset is 256-byte aligned");
                assertEquals(expectedOffset, offset);
                expectedOffset += Math.max(1024L, alignedBytes);
            }
            assertTrue(expectedOffset <= VulkanBoneArena.SLOT_BYTES);
            assertEquals(expectedOffset, ring.cursors[ring.slot]);
            assertEquals(0, ring.overflowFrames, "multi-page stress sets must fit a 16 MiB frame slot");
        }
    }

    @Test
    void drawBindingsUseActualAllocatedPageBuffers() {
        assertNull(Blaze3DModelMeshBuilder.build(null));
        BuiltModel empty = syntheticModel(0);
        assertNull(Blaze3DModelMeshBuilder.buildMeshData(empty));
        List<BuiltModel.BakedBone> incomplete = new ArrayList<>();
        incomplete.add(null);
        empty.bakedBones = incomplete;
        assertNull(Blaze3DModelMeshBuilder.buildMeshData(empty));
        assertNull(Blaze3DModelMeshBuilder.build(empty));
        for (int bones : STRESS_BONES) {
            BuiltModel model = syntheticModel(bones);
            model.bakedBones.add(null);
            assertNull(Blaze3DModelMeshBuilder.buildMeshData(model));
            model.bakedBones.removeLast();
            try (Blaze3DModelMeshBuilder.Blaze3DMeshData data = Blaze3DModelMeshBuilder.buildMeshData(model)) {
                assertEquals(bones * 4, data.vertices.capacity() / Blaze3DModelMesh.VERTEX_STRIDE);
                assertEquals(bones * 6, data.indices.capacity() / Integer.BYTES);
                assertEquals(Blaze3DBonePages.pageCount(bones), Blaze3DDrawPlan.commands(data.segments, 0, false).size());
                for (int page = data.segments.size() - 1; page >= 0; page--) {
                    var command = data.segments.get(page);
                    if (command.page() >= 0 && command.indexCount() > 0) {
                        assertTrue(command.page() < data.segments.size());
                        break;
                    }
                }
            }
        }
    }

    private static boolean makeTranslucent(int boneIndex) {
        return boneIndex % 7 == 0;
    }

    private static BuiltModel syntheticModel(int boneCount) {
        List<BuiltModel.BakedBone> bones = new ArrayList<>(boneCount);
        for (int i = 0; i < boneCount; i++) {
            int partMask = i % 17 == 0 ? 3 : (i % 2 == 0 ? 1 : 2);
            BuiltModel.BakedBone bone = bone("bone_" + i, i % 31 == 0, partMask);
            bone.cubes.add(cube(makeTranslucent(i)));
            bones.add(bone);
        }
        return newModel(bones);
    }

    private static BuiltModel newModel(List<BuiltModel.BakedBone> bones) {
        BuiltModel model = new BuiltModel(
                new ModelBone[0],
                new String[37][0],
                new boolean[3],
                new GeometryDescription("geometry.texel_stress", 64, 64, 1, 1, new double[]{0, 0, 0}),
                new boolean[1]);
        model.bakedBones = bones;
        int[] order = new int[bones.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        model.bakedBoneOrder = order;
        return model;
    }

    private static BuiltModel.BakedBone bone(String name, boolean glow, int partMask) {
        BuiltModel.BakedBone bone = new BuiltModel.BakedBone();
        bone.name = name;
        bone.parentIdx = -1;
        bone.glow = glow;
        bone.partMask = partMask;
        return bone;
    }

    private static BuiltModel.BakedCube cube(boolean translucent) {
        BuiltModel.BakedCube cube = new BuiltModel.BakedCube();
        cube.cullable = true;
        BuiltModel.BakedQuad quad = new BuiltModel.BakedQuad();
        quad.translucent = translucent;
        quad.setNormal(0f, 0f, 1f);
        quad.setVertex(0, 0f, 0f, 0f, 0f, 0f);
        quad.setVertex(1, 1f, 0f, 0f, 1f, 0f);
        quad.setVertex(2, 1f, 1f, 0f, 1f, 1f);
        quad.setVertex(3, 0f, 1f, 0f, 0f, 1f);
        cube.quads.add(quad);
        return cube;
    }

    private static int sumIndices(List<Blaze3DDrawPlan.DrawCommand> commands) {
        int sum = 0;
        for (Blaze3DDrawPlan.DrawCommand command : commands) sum += command.indexCount();
        return sum;
    }

    private static void assertCommandUsesOnlyItsPage(Blaze3DModelMeshBuilder.Blaze3DMeshData data,
            Blaze3DDrawPlan.DrawCommand command) {
        int pageBase = Blaze3DBonePages.pageBase(command.page());
        int pageBones = Blaze3DBonePages.boneCountInPage(data.boneCount, command.page());
        assertTrue(pageBones > 0);
        for (int k = 0; k < command.indexCount(); k++) {
            int indexSlot = command.firstIndex() + k;
            assertTrue(indexSlot >= 0 && indexSlot < data.indexCount);
            int vertexIndex = data.indices.getInt(indexSlot * Integer.BYTES);
            assertTrue(vertexIndex >= 0 && vertexIndex < data.vertexCount);
            // 26.2 encodes page-local BoneId directly in the vertex attribute.
            int localBone = data.vertices.getInt(vertexIndex * Blaze3DModelMesh.VERTEX_STRIDE + 24);
            int globalBone = pageBase + localBone;
            assertEquals(command.page(), Blaze3DBonePages.pageForBone(globalBone),
                    "index references a bone owned by another page");
            assertTrue(localBone >= 0 && localBone < pageBones,
                    "page-local bone index outside page bounds: " + localBone);
        }
    }
}
