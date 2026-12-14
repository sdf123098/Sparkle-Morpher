package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.util.ModelMemoryProfiler;
import com.micaftic.morpher.util.ResourceLifecycleStats;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 26.1.2 的 Blaze3D 模型网格资源。
 *
 * <p>顶点布局与 26.2/26.3 相同（32 字节：Position/UV0/Normal/BoneId/Cullable），
 * 只把缓冲类型换成这一代的 {@code com.mojang.blaze3d.buffers.GpuBuffer}。
 * 骨骼数据每次 draw 一块独立的 uniform texel buffer（GL 的 texel buffer 不吃切片偏移），
 * 用固定的 4 槽位轮换持有并择机释放。</p>
 */
public final class Blaze3DModelMesh implements AutoCloseable {
    static final int BONE_MATRIX_BYTES = 144;
    /** 顶点步长：Position(12)+UV0(8)+Normal(4)+BoneId(4)+Cullable(4)。 */
    static final int VERTEX_STRIDE = 32;
    /**
     * GL 骨骼缓冲轮换槽位数：一个槽位要等 {@code GL_BONE_RING} 次 draw 之后才被释放/覆盖，
     * 覆盖 RenderPearl/GL 允许的在飞窗口，既不泄漏也不会删掉仍被引用的缓冲。
     */
    static final int GL_BONE_RING = 4;

    public final GpuBuffer vertexBuffer;
    public final GpuBuffer indexBuffer;
    public final ByteBuffer perFrameBoneBuffer;
    public final int vertexCount;
    public final int indexCount;
    public final int boneCount;
    public final int translucentStart, translucentCount;
    public final int partMask1Start, partMask1Count;
    public final int partMask2Start, partMask2Count;
    public final int partMask3Start, partMask3Count;
    public final int partMask1TransStart, partMask1TransCount;
    public final int partMask2TransStart, partMask2TransCount;
    public final int partMask3TransStart, partMask3TransCount;
    public final long estimatedBytes;

    private final GpuBuffer[] glBoneRing = new GpuBuffer[GL_BONE_RING];
    private int glBoneCursor;
    private boolean closed;

    Blaze3DModelMesh(
            GpuBuffer vertexBuffer,
            GpuBuffer indexBuffer,
            int vertexCount,
            int indexCount,
            int boneCount,
            int translucentStart,
            int translucentCount,
            int pm1s,
            int pm1c,
            int pm2s,
            int pm2c,
            int pm3s,
            int pm3c,
            int pm1ts,
            int pm1tc,
            int pm2ts,
            int pm2tc,
            int pm3ts,
            int pm3tc
    ) {
        this.vertexBuffer = vertexBuffer;
        this.indexBuffer = indexBuffer;
        this.vertexCount = vertexCount;
        this.indexCount = indexCount;
        this.boneCount = boneCount;
        this.translucentStart = translucentStart;
        this.translucentCount = translucentCount;
        this.partMask1Start = pm1s;
        this.partMask1Count = pm1c;
        this.partMask2Start = pm2s;
        this.partMask2Count = pm2c;
        this.partMask3Start = pm3s;
        this.partMask3Count = pm3c;
        this.partMask1TransStart = pm1ts;
        this.partMask1TransCount = pm1tc;
        this.partMask2TransStart = pm2ts;
        this.partMask2TransCount = pm2tc;
        this.partMask3TransStart = pm3ts;
        this.partMask3TransCount = pm3tc;
        this.estimatedBytes = estimateBytes(vertexCount, indexCount, boneCount);
        this.perFrameBoneBuffer = MemoryUtil.memAlloc(boneCount * BONE_MATRIX_BYTES).order(ByteOrder.nativeOrder());
        ResourceLifecycleStats.onDirectBufferAllocated(null, (long) boneCount * BONE_MATRIX_BYTES);
        ResourceLifecycleStats.onGpuMeshCreated(null, this.estimatedBytes);
        ModelMemoryProfiler.log("blaze3d-mesh-built bones=" + boneCount + " vertices=" + vertexCount
                + " indices=" + indexCount + " translucentIndices=" + translucentCount, null);
    }

    private static long estimateBytes(int vertexCount, int indexCount, int boneCount) {
        long vertexBytes = (long) vertexCount * VERTEX_STRIDE;
        long indexBytes = (long) indexCount * Integer.BYTES;
        long boneBytes = (long) boneCount * BONE_MATRIX_BYTES * GL_BONE_RING;
        long perFrameBoneBytes = (long) boneCount * BONE_MATRIX_BYTES;
        return vertexBytes + indexBytes + boneBytes + perFrameBoneBytes;
    }

    public GpuBufferSlice boneSlice(GpuBuffer buffer) {
        return buffer.slice();
    }

    public int indexDrawCount(int renderPartMask) {
        if (renderPartMask == 0) return indexCount;
        if (renderPartMask == 1) return partMask1Count + partMask1TransCount;
        if (renderPartMask == 2) return partMask2Count + partMask2TransCount;
        if (renderPartMask == 3) return partMask3Count + partMask3TransCount;
        return 0;
    }

    public int translucentIndexStart(int renderPartMask) {
        if (renderPartMask == 0) return translucentStart;
        if (renderPartMask == 1) return partMask1TransStart;
        if (renderPartMask == 2) return partMask2TransStart;
        if (renderPartMask == 3) return partMask3TransStart;
        return 0;
    }

    public int translucentIndexCount(int renderPartMask) {
        if (renderPartMask == 0) return translucentCount;
        if (renderPartMask == 1) return partMask1TransCount;
        if (renderPartMask == 2) return partMask2TransCount;
        if (renderPartMask == 3) return partMask3TransCount;
        return 0;
    }

    public boolean hasTranslucentIndices(int renderPartMask) {
        if (translucentIndexCount(renderPartMask) > 0) return true;
        return (renderPartMask == 1 || renderPartMask == 2) && partMask3TransCount > 0;
    }

    /** 取一个 GL 骨骼缓冲槽位；上一个占用该槽位的缓冲在这里释放（至少已存活 {@link #GL_BONE_RING} 次 draw）。 */
    public GpuBuffer rotateGlBoneBuffer(java.util.function.Supplier<GpuBuffer> factory) {
        int slot = glBoneCursor;
        glBoneCursor = (glBoneCursor + 1) % GL_BONE_RING;
        GpuBuffer created = factory.get();
        GpuBuffer previous = glBoneRing[slot];
        glBoneRing[slot] = created;
        if (previous != null && previous != created) {
            previous.close();
        }
        return created;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        vertexBuffer.close();
        indexBuffer.close();
        for (int i = 0; i < glBoneRing.length; i++) {
            GpuBuffer bone = glBoneRing[i];
            glBoneRing[i] = null;
            if (bone != null) {
                bone.close();
            }
        }
        MemoryUtil.memFree(perFrameBoneBuffer);
        ResourceLifecycleStats.onDirectBufferFreed(null, (long) boneCount * BONE_MATRIX_BYTES);
        ResourceLifecycleStats.onGpuMeshDisposed(null, this.estimatedBytes);
        ModelMemoryProfiler.log("blaze3d-mesh-disposed bones=" + boneCount + " vertices=" + vertexCount
                + " indices=" + indexCount, null);
    }
}
