package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.util.ResourceLifecycleStats;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class GpuMeshDataBuilder {
    private GpuMeshDataBuilder() {
    }

    static GpuMeshData build(BuiltModel model) {
        int totalQuads = 0;
        for (BuiltModel.BakedBone bone : model.bakedBones) {
            for (BuiltModel.BakedCube cube : bone.cubes) {
                totalQuads += cube.quads.size();
            }
        }

        int vertexCount = totalQuads * 4;
        int indexCount = totalQuads * 6;
        long vertexBytes = (long) vertexCount * GpuMeshData.VERTEX_STRIDE;
        long indexBytes = (long) indexCount * Integer.BYTES;
        ByteBuffer vertices = MemoryUtil.memAlloc(Math.toIntExact(vertexBytes)).order(ByteOrder.nativeOrder());
        ResourceLifecycleStats.onDirectBufferAllocated(null, vertexBytes);
        List<QuadRecord> quads = new ArrayList<>(totalQuads);

        for (int boneIdx = 0; boneIdx < model.bakedBones.size(); boneIdx++) {
            BuiltModel.BakedBone bone = model.bakedBones.get(boneIdx);
            for (BuiltModel.BakedCube cube : bone.cubes) {
                for (BuiltModel.BakedQuad quad : cube.quads) {
                    int vertexOffset = vertices.position() / GpuMeshData.VERTEX_STRIDE;
                    int normal = packNormal(quad.normalX(), quad.normalY(), quad.normalZ());
                    for (int v = 0; v < 4; v++) {
                        vertices.putFloat(quad.x(v));
                        vertices.putFloat(quad.y(v));
                        vertices.putFloat(quad.z(v));
                        vertices.putFloat(quad.u(v));
                        vertices.putFloat(quad.v(v));
                        vertices.putInt(normal);
                        vertices.putShort((short) (boneIdx & 0xFFFF));
                        vertices.put((byte) (bone.partMask & 0xFF));
                        vertices.put((byte) (cube.cullable ? 1 : 0));
                        vertices.putInt(0);
                    }
                    quads.add(new QuadRecord(vertexOffset, bone.partMask, quad.translucent));
                }
            }
        }
        vertices.flip();

        quads.sort(Comparator.comparingInt((QuadRecord q) -> q.translucent ? 1 : 0).thenComparingInt(q -> q.partMask));
        ByteBuffer indices = MemoryUtil.memAlloc(Math.toIntExact(indexBytes)).order(ByteOrder.nativeOrder());
        ResourceLifecycleStats.onDirectBufferAllocated(null, indexBytes);
        GpuMeshData data = new GpuMeshData(vertices, indices, vertexCount, indexCount, model.bakedBones.size());
        int currentPartMask = -1;
        boolean currentTranslucent = false;
        boolean startedTranslucent = false;
        int rangeStart = 0;
        int indexOffset = 0;
        for (QuadRecord quad : quads) {
            if (quad.translucent && !startedTranslucent) {
                closeRange(data, currentPartMask, currentTranslucent, rangeStart, indexOffset);
                data.translucentStart = indexOffset;
                startedTranslucent = true;
                currentTranslucent = true;
                currentPartMask = quad.partMask;
                rangeStart = indexOffset;
            } else if (quad.partMask != currentPartMask || quad.translucent != currentTranslucent) {
                closeRange(data, currentPartMask, currentTranslucent, rangeStart, indexOffset);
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
        closeRange(data, currentPartMask, currentTranslucent, rangeStart, indexOffset);
        if (startedTranslucent) {
            data.translucentCount = indexOffset - data.translucentStart;
        } else {
            data.translucentStart = indexOffset;
            data.translucentCount = 0;
        }
        indices.flip();
        return data;
    }

    private static void closeRange(GpuMeshData data, int partMask, boolean translucent, int start, int end) {
        int count = end - start;
        if (count <= 0) {
            return;
        }
        if (!translucent) {
            switch (partMask) {
                case 1 -> { data.partMask1Start = start; data.partMask1Count = count; }
                case 2 -> { data.partMask2Start = start; data.partMask2Count = count; }
                case 3 -> { data.partMask3Start = start; data.partMask3Count = count; }
                default -> { }
            }
        } else {
            switch (partMask) {
                case 1 -> { data.partMask1TransStart = start; data.partMask1TransCount = count; }
                case 2 -> { data.partMask2TransStart = start; data.partMask2TransCount = count; }
                case 3 -> { data.partMask3TransStart = start; data.partMask3TransCount = count; }
                default -> { }
            }
        }
    }

    private static int packNormal(float x, float y, float z) {
        return packComponent(x) | (packComponent(y) << 10) | (packComponent(z) << 20);
    }

    private static int packComponent(float value) {
        int packed = Math.round(value * 511.0f);
        if (packed < -512) packed = -512;
        if (packed > 511) packed = 511;
        return packed & 0x3FF;
    }

    private record QuadRecord(int vertexOffset, int partMask, boolean translucent) {
    }
}
