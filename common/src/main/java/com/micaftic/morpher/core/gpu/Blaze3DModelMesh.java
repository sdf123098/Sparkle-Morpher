package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.util.ModelMemoryProfiler;
import com.micaftic.morpher.util.ResourceLifecycleStats;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Blaze3D-owned model mesh resources for Minecraft's modern graphics backend.
 * This deliberately does not expose OpenGL object ids, so it can be used when
 * Minecraft runs through Vulkan.
 */
public final class Blaze3DModelMesh implements AutoCloseable {
    static final int BONE_MATRIX_BYTES = 144;
    static final int BONE_MATRIX_TEXELS = 9;
    /** Vulkan 要求顶点步长 4 字节对齐：Position(12)+UV0(8)+Normal(4)+BoneId(4)+Cullable(4)=32。 */
    static final int VERTEX_STRIDE = 32;
    /**
     * OpenGL 骨骼缓冲的轮换槽位数。
     *
     * <p>GL 的 uniform texel buffer 按整个 texture view 绑定，不吃切片偏移，所以每次 draw 需要独立的
     * buffer。每 draw 新建并立即释放会把仍在 GPU 管线里的数据删掉，永久保留又会泄漏，
     * 于是按槽位轮换：一个槽位要等 {@code GL_BONE_RING} 次 draw 之后才被释放/覆盖，
     * 覆盖了 RenderPearl 允许的 2 帧在飞窗口。</p>
     */
    static final int GL_BONE_RING = 4;

    public final GpuBuffer vertexBuffer;
    public final GpuBuffer indexBuffer;
    public final GpuBuffer boneMatrixBuffer;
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

    /** OpenGL texel-buffer 骨骼缓冲轮换槽位（Vulkan 后端不使用）。 */
    private final GpuBuffer[] glBoneRing = new GpuBuffer[GL_BONE_RING];
    private int glBoneCursor;

    private boolean closed;

    Blaze3DModelMesh(
            GpuBuffer vertexBuffer,
            GpuBuffer indexBuffer,
            GpuBuffer boneMatrixBuffer,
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
        this.boneMatrixBuffer = boneMatrixBuffer;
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
        ModelMemoryProfiler.log("blaze3d-mesh-built bones=" + boneCount + " vertices=" + vertexCount + " indices=" + indexCount + " translucentIndices=" + translucentCount, null);
    }

    private static long estimateBytes(int vertexCount, int indexCount, int boneCount) {
        long vertexBytes = (long) vertexCount * VERTEX_STRIDE;
        long indexBytes = (long) indexCount * Integer.BYTES;
        long boneBytes = (long) boneCount * BONE_MATRIX_BYTES;
        long perFrameBoneBytes = (long) boneCount * BONE_MATRIX_BYTES;
        return vertexBytes + indexBytes + boneBytes + perFrameBoneBytes;
    }

    public GpuBufferSlice vertexSlice() {
        return vertexBuffer.slice();
    }

    public GpuBufferSlice indexSlice() {
        return indexBuffer.slice();
    }

    public GpuBufferSlice boneMatrixSlice() {
        return boneMatrixBuffer.slice();
    }

    public int indexOffsetBytes(int renderPartMask) {
        if (renderPartMask == 0) return 0;
        if (renderPartMask == 1) return partMask1Start * Integer.BYTES;
        if (renderPartMask == 2) return partMask2Start * Integer.BYTES;
        if (renderPartMask == 3) return partMask3Start * Integer.BYTES;
        return 0;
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

    /**
     * 取一个 OpenGL 骨骼缓冲槽位：调用方传入「新建缓冲」的工厂，本方法负责在轮换到该槽位时释放上一个缓冲。
     *
     * <p>槽位轮换而不是「用完全局释放」，是为了让被 GPU 引用的缓冲至少再活 {@link #GL_BONE_RING} 次
     * draw：立即 close 会让已在管线里的一帧读到已删除对象，永不 close 就是每帧每 draw 泄漏一块缓冲。</p>
     */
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
        boneMatrixBuffer.close();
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
        ModelMemoryProfiler.log("blaze3d-mesh-disposed bones=" + boneCount + " vertices=" + vertexCount + " indices=" + indexCount, null);
    }
}

