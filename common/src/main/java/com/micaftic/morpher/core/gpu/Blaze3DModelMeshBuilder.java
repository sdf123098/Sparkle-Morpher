package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.util.ResourceLifecycleStats;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class Blaze3DModelMeshBuilder {
    private Blaze3DModelMeshBuilder() {
    }

    public static Blaze3DModelMesh build(BuiltModel model) {
        if (model == null || model.bakedBones == null || model.bakedBones.isEmpty()
                || model.bakedBones.stream().anyMatch(java.util.Objects::isNull)) return null;
        RenderSystem.assertOnRenderThread();
        GpuDevice device = RenderSystem.getDevice();
        if (device == null) {
            GpuDebugLog.warn("Blaze3D mesh build skipped: RenderSystem device is null");
            return null;
        }

        Blaze3DMeshData meshData = buildMeshData(model);
        if (meshData == null) return null;
        GpuBuffer vertexBuffer = null;
        GpuBuffer indexBuffer = null;
        try {
            if (meshData.vertexCount <= 0 || meshData.indexCount <= 0 || meshData.boneCount <= 0) {
                GpuDebugLog.warn("Blaze3D mesh build failed: invalid mesh vertices={} indices={} bones={}",
                        meshData.vertexCount, meshData.indexCount, meshData.boneCount);
                return null;
            }

            vertexBuffer = device.createBuffer(
                    () -> "sparkle_morpher_model_vertices",
                    GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST,
                    meshData.vertices
            );
            indexBuffer = device.createBuffer(
                    () -> "sparkle_morpher_model_indices",
                    GpuBuffer.USAGE_INDEX | GpuBuffer.USAGE_COPY_DST,
                    meshData.indices
            );

            GpuDebugLog.info("Blaze3D mesh buffers built vertices={} indices={} bones={} pages={} segments={}",
                    meshData.vertexCount, meshData.indexCount, meshData.boneCount,
                    Blaze3DBonePages.pageCount(meshData.boneCount), meshData.segments.size());

            return new Blaze3DModelMesh(
                    vertexBuffer,
                    indexBuffer,
                    meshData.vertexCount,
                    meshData.indexCount,
                    meshData.boneCount,
                    meshData.segments,
                    meshData.boneSpans,
                    meshData.geometryBones
            );
        } catch (Throwable t) {
            closeQuietly(vertexBuffer);
            closeQuietly(indexBuffer);
            GpuDebugLog.warn("Blaze3D mesh build failed: {}: {}", t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
            return null;
        } finally {
            meshData.release();
        }
    }

    /**
     * Pure CPU mesh layout used by the GPU upload path and by headless partition tests.
     * Callers own the returned direct buffers and must call {@link Blaze3DMeshData#release()}.
     */
    static Blaze3DMeshData buildMeshData(BuiltModel model) {
        if (model == null || model.bakedBones == null || model.bakedBones.isEmpty()
                || model.bakedBones.stream().anyMatch(java.util.Objects::isNull)) {
            return null;
        }
        int totalQuads = 0;
        for (BuiltModel.BakedBone bone : model.bakedBones) {
            for (BuiltModel.BakedCube cube : bone.cubes) {
                totalQuads += cube.quads.size();
            }
        }

        int vertexCount = totalQuads * 4;
        int indexCount = totalQuads * 6;
        long vertexBytes = (long) vertexCount * Blaze3DModelMesh.VERTEX_STRIDE;
        long indexBytes = (long) indexCount * Integer.BYTES;
        if (vertexBytes > Integer.MAX_VALUE || indexBytes > Integer.MAX_VALUE) {
            return null;
        }
        ByteBuffer vertices = MemoryUtil.memAlloc((int) vertexBytes).order(ByteOrder.nativeOrder());
        ResourceLifecycleStats.onDirectBufferAllocated(null, vertexBytes);
        ByteBuffer indices = null;
        try {
            List<QuadRecord> quads = new ArrayList<>(totalQuads);
            for (int boneIdx = 0; boneIdx < model.bakedBones.size(); boneIdx++) {
                BuiltModel.BakedBone bone = model.bakedBones.get(boneIdx);
                int page = Blaze3DBonePages.pageForBone(boneIdx);
                // 26.2 RenderPass has no push_constant API, so BoneId stores the page-local bone index.
                int pageLocalBoneId = boneIdx - Blaze3DBonePages.pageBase(page);
                for (BuiltModel.BakedCube cube : bone.cubes) {
                    for (BuiltModel.BakedQuad quad : cube.quads) {
                        int vertexOffset = vertices.position() / Blaze3DModelMesh.VERTEX_STRIDE;
                        for (int v = 0; v < 4; v++) {
                            vertices.putFloat(quad.x(v));
                            vertices.putFloat(quad.y(v));
                            vertices.putFloat(quad.z(v));
                            vertices.putFloat(quad.u(v));
                            vertices.putFloat(quad.v(v));
                            vertices.put(packSnorm8(quad.normalX));
                            vertices.put(packSnorm8(quad.normalY));
                            vertices.put(packSnorm8(quad.normalZ));
                            vertices.put((byte) 0);
                            vertices.putInt(pageLocalBoneId);
                            vertices.putInt(cube.cullable ? 1 : 0);
                        }
                        quads.add(new QuadRecord(vertexOffset, page, bone.partMask, quad.translucent, boneIdx));
                    }
                }
            }
            vertices.flip();

            quads.sort(Comparator.comparingInt(QuadRecord::page)
                    .thenComparingInt(q -> q.translucent ? 1 : 0)
                    .thenComparingInt(QuadRecord::partMask)
                    .thenComparingInt(QuadRecord::boneIdx));
            indices = MemoryUtil.memAlloc((int) indexBytes).order(ByteOrder.nativeOrder());
            ResourceLifecycleStats.onDirectBufferAllocated(null, indexBytes);
            Blaze3DMeshData data = new Blaze3DMeshData(vertices, indices, vertexCount, indexCount, model.bakedBones.size());
            int currentPage = -1;
            int currentPartMask = -1;
            boolean currentTranslucent = false;
            int rangeStart = 0;
            int boneStart = 0;
            int currentBone = -1;
            int indexOffset = 0;
            boolean[] hasGeom = new boolean[model.bakedBones.size()];
            int geomBoneCount = 0;
            for (QuadRecord quad : quads) {
                if (!hasGeom[quad.boneIdx]) {
                    hasGeom[quad.boneIdx] = true;
                    geomBoneCount++;
                }
                boolean segmentBreak = quad.page != currentPage
                        || quad.partMask != currentPartMask
                        || quad.translucent != currentTranslucent;
                if (segmentBreak || quad.boneIdx != currentBone) {
                    closeBoneSpan(data, currentPage, currentPartMask, currentTranslucent, currentBone, boneStart, indexOffset);
                    currentBone = quad.boneIdx;
                    boneStart = indexOffset;
                }
                if (segmentBreak) {
                    closeSegment(data, currentPage, currentPartMask, currentTranslucent, rangeStart, indexOffset);
                    currentPage = quad.page;
                    currentPartMask = quad.partMask;
                    currentTranslucent = quad.translucent;
                    rangeStart = indexOffset;
                }
                int v = quad.vertexOffset;
                indices.putInt(v);
                indices.putInt(v + 1);
                indices.putInt(v + 2);
                indices.putInt(v);
                indices.putInt(v + 2);
                indices.putInt(v + 3);
                indexOffset += 6;
            }
            closeBoneSpan(data, currentPage, currentPartMask, currentTranslucent, currentBone, boneStart, indexOffset);
            closeSegment(data, currentPage, currentPartMask, currentTranslucent, rangeStart, indexOffset);
            int[] geometryBones = new int[geomBoneCount];
            int gIdx = 0;
            for (int b = 0; b < hasGeom.length; b++) {
                if (hasGeom[b]) {
                    geometryBones[gIdx++] = b;
                }
            }
            data.geometryBones = geometryBones;
            indices.flip();
            return data;
        } catch (Throwable failure) {
            if (indices != null) {
                ResourceLifecycleStats.onDirectBufferFreed(null, indexBytes);
                MemoryUtil.memFree(indices);
            }
            ResourceLifecycleStats.onDirectBufferFreed(null, vertexBytes);
            MemoryUtil.memFree(vertices);
            throw failure;
        }
    }

    private static byte packSnorm8(float value) {
        int packed = Math.round(value * 127.0f);
        if (packed < -128) packed = -128;
        if (packed > 127) packed = 127;
        return (byte) packed;
    }

    private static void closeBoneSpan(Blaze3DMeshData data, int page, int partMask,
            boolean translucent, int boneIdx, int start, int end) {
        int count = end - start;
        if (count > 0 && page >= 0 && boneIdx >= 0) {
            data.boneSpans.add(new Blaze3DDrawPlan.BoneSpan(page, partMask, translucent, boneIdx, start, count));
        }
    }

    private static void closeSegment(Blaze3DMeshData data, int page, int partMask,
            boolean translucent, int start, int end) {
        int count = end - start;
        if (count > 0 && page >= 0) {
            data.segments.add(new Blaze3DDrawPlan.Segment(page, partMask, translucent, start, count));
        }
    }

    private static void closeQuietly(GpuBuffer buffer) {
        if (buffer == null) {
            return;
        }
        try {
            buffer.close();
        } catch (Throwable ignored) {
        }
    }

    static final class Blaze3DMeshData implements AutoCloseable {
        final ByteBuffer vertices;
        final ByteBuffer indices;
        final int vertexCount;
        final int indexCount;
        final int boneCount;
        final List<Blaze3DDrawPlan.Segment> segments = new ArrayList<>();
        final List<Blaze3DDrawPlan.BoneSpan> boneSpans = new ArrayList<>();
        int[] geometryBones = new int[0];

        Blaze3DMeshData(ByteBuffer vertices, ByteBuffer indices, int vertexCount, int indexCount, int boneCount) {
            this.vertices = vertices;
            this.indices = indices;
            this.vertexCount = vertexCount;
            this.indexCount = indexCount;
            this.boneCount = boneCount;
        }

        @Override public void close() { release(); }

        void release() {
            if (vertices != null) {
                ResourceLifecycleStats.onDirectBufferFreed(null, (long) vertexCount * Blaze3DModelMesh.VERTEX_STRIDE);
                MemoryUtil.memFree(vertices);
            }
            if (indices != null) {
                ResourceLifecycleStats.onDirectBufferFreed(null, (long) indexCount * Integer.BYTES);
                MemoryUtil.memFree(indices);
            }
        }
    }

    private record QuadRecord(int vertexOffset, int page, int partMask, boolean translucent, int boneIdx) {
    }
}
