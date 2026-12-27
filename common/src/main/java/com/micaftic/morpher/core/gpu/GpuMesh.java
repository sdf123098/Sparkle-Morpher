package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.util.ModelMemoryProfiler;
import com.micaftic.morpher.util.ResourceLifecycleStats;
import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.*;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class GpuMesh {
    /**
     * Dynamic bone data is written more than once per display frame (world, hand and paper-doll passes).
     * Rotating across eight stores keeps the CPU from overwriting an SSBO that an earlier GPU draw still reads.
     */
    public static final int BONE_SSBO_RING_SIZE = 8;

    public final long pointer;
    public final int vao;
    public final int vbo;
    public final int ibo;
    private final int[] boneSsbos;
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
    public final ByteBuffer perFrameBoneBuffer;
    public final long estimatedBytes;

    private int xformVbo = 0;
    private int xformVao = 0;
    private int boneSsboCursor = 0;
    private boolean disposed = false;

    GpuMesh(long pointer, int vao, int vbo, int ibo, int[] boneSsbos, int vertexCount, int indexCount, int boneCount,
            int translucentStart, int translucentCount,
            int pm1s, int pm1c, int pm2s, int pm2c, int pm3s, int pm3c,
            int pm1ts, int pm1tc, int pm2ts, int pm2tc, int pm3ts, int pm3tc,
            long estimatedBytes) {
        this.pointer = pointer;
        this.vao = vao;
        this.vbo = vbo;
        this.ibo = ibo;
        this.boneSsbos = boneSsbos;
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
        this.estimatedBytes = estimatedBytes;
        int boneBufferBytes = boneCount * 144;
        this.perFrameBoneBuffer = MemoryUtil.memAlloc(boneBufferBytes).order(ByteOrder.nativeOrder());
        ResourceLifecycleStats.onDirectBufferAllocated(null, boneBufferBytes);
        ResourceLifecycleStats.onGpuMeshCreated(null, estimatedBytes);
        ModelMemoryProfiler.log("gpu-mesh-created", null);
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

    /** Returns a different dynamic bone store for each draw submission. Render-thread only. */
    public int nextBoneSsbo() {
        int id = boneSsbos[boneSsboCursor];
        boneSsboCursor = (boneSsboCursor + 1) % boneSsbos.length;
        return id;
    }

    public int xformVbo() {
        return xformVbo;
    }

    public int xformVao() {
        return xformVao;
    }

    public void ensureXformBuffers() {
        if (xformVao != 0) return;
        xformVbo = GlStateManager._glGenBuffers();
        GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, xformVbo);
        GL45.glBufferData(GL15.GL_ARRAY_BUFFER, (long) vertexCount * 36, GL15.GL_DYNAMIC_DRAW);
        xformVao = GL45.glGenVertexArrays();
        GL45.glBindVertexArray(xformVao);
        GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, xformVbo);
        GlStateManager._glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL15.GL_FLOAT, false, 36, 0L);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, 36, 12L);
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 2, GL15.GL_FLOAT, false, 36, 16L);
        GL20.glEnableVertexAttribArray(3);
        GL30.glVertexAttribIPointer(3, 2, GL11.GL_SHORT, 36, 24L);
        GL20.glEnableVertexAttribArray(4);
        GL30.glVertexAttribIPointer(4, 2, GL11.GL_SHORT, 36, 28L);
        GL20.glEnableVertexAttribArray(5);
        GL20.glVertexAttribPointer(5, 3, GL11.GL_BYTE, true, 36, 32L);
        GL45.glBindVertexArray(0);
        GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GlStateManager._glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    public void dispose() {
        if (disposed) return;
        disposed = true;
        GlStateManager._glDeleteBuffers(vbo);
        GlStateManager._glDeleteBuffers(ibo);
        for (int boneSsbo : boneSsbos) {
            if (boneSsbo != 0) {
                GlStateManager._glDeleteBuffers(boneSsbo);
            }
        }
        GL45.glDeleteVertexArrays(vao);
        if (xformVbo != 0) GlStateManager._glDeleteBuffers(xformVbo);
        if (xformVao != 0) GL45.glDeleteVertexArrays(xformVao);
        int boneBufferBytes = perFrameBoneBuffer.capacity();
        MemoryUtil.memFree(perFrameBoneBuffer);
        ResourceLifecycleStats.onDirectBufferFreed(null, boneBufferBytes);
        ResourceLifecycleStats.onGpuMeshDisposed(null, estimatedBytes);
        ModelMemoryProfiler.log("gpu-mesh-released", null);
    }
}
