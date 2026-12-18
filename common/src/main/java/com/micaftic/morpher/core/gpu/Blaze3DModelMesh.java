package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.util.ModelMemoryProfiler;
import com.micaftic.morpher.util.ResourceLifecycleStats;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/**
 * Blaze3D-owned model mesh resources shared by OpenGL and Vulkan.
 * Index ranges are grouped by bone texel page, opacity and part mask. The
 * vertex {@code BoneId} stays global and each page draw supplies its {@code pageBase}.
 */
public final class Blaze3DModelMesh implements AutoCloseable {
    static final int BONE_MATRIX_BYTES = Blaze3DBonePages.BONE_BYTES;
    static final int BONE_MATRIX_TEXELS = Blaze3DBonePages.TEXELS_PER_BONE;
    /** Position(12)+UV0(8)+Normal(4)+BoneId(4)+Cullable(4)=32, 4-byte aligned for Vulkan. */
    static final int VERTEX_STRIDE = 32;
    static final int GL_BONE_RING = 4;
    static final boolean GL_REUSE_RING = !"legacy".equalsIgnoreCase(System.getProperty("sm.gl.boneRing", "reuse"));

    public final GpuBuffer vertexBuffer;
    public final GpuBuffer indexBuffer;
    public final ByteBuffer perFrameBoneBuffer;
    public final int vertexCount;
    public final int indexCount;
    public final int boneCount;
    public final int pageCount;
    public final long estimatedBytes;

    private final List<Blaze3DDrawPlan.Segment> segments;
    private final List<Blaze3DDrawPlan.BoneSpan> boneSpans;
    private final int[] geometryBones;
    private final List<Blaze3DDrawPlan.DrawCommand>[] cutoutPlans;
    private final List<Blaze3DDrawPlan.DrawCommand>[] translucentPlans;
    private final int[] pageMasks;
    private final GpuBuffer[][] glBoneRing = new GpuBuffer[GL_BONE_RING][];
    private final int[][] glBoneCapacities = new int[GL_BONE_RING][];
    private int glBoneCursor;
    private boolean closed;

    Blaze3DModelMesh(
            GpuBuffer vertexBuffer,
            GpuBuffer indexBuffer,
            int vertexCount,
            int indexCount,
            int boneCount,
            List<Blaze3DDrawPlan.Segment> segments
    ) {
        this(vertexBuffer, indexBuffer, vertexCount, indexCount, boneCount, segments, List.of(), new int[0]);
    }

    Blaze3DModelMesh(
            GpuBuffer vertexBuffer,
            GpuBuffer indexBuffer,
            int vertexCount,
            int indexCount,
            int boneCount,
            List<Blaze3DDrawPlan.Segment> segments,
            List<Blaze3DDrawPlan.BoneSpan> boneSpans,
            int[] geometryBones
    ) {
        this.vertexBuffer = vertexBuffer;
        this.indexBuffer = indexBuffer;
        this.vertexCount = vertexCount;
        this.indexCount = indexCount;
        this.boneCount = boneCount;
        this.pageCount = Blaze3DBonePages.pageCount(boneCount);
        this.segments = List.copyOf(segments);
        this.boneSpans = boneSpans == null ? List.of() : List.copyOf(boneSpans);
        this.geometryBones = geometryBones == null ? new int[0] : geometryBones;
        this.cutoutPlans = buildPlans(this.segments, false);
        this.translucentPlans = buildPlans(this.segments, true);
        this.pageMasks = buildPageMasks(this.cutoutPlans);
        this.estimatedBytes = estimateBytes(vertexCount, indexCount, boneCount);
        this.perFrameBoneBuffer = MemoryUtil.memAlloc(Math.multiplyExact(boneCount, BONE_MATRIX_BYTES))
                .order(ByteOrder.nativeOrder());
        ResourceLifecycleStats.onDirectBufferAllocated(null, (long) boneCount * BONE_MATRIX_BYTES);
        ResourceLifecycleStats.onGpuMeshCreated(null, this.estimatedBytes);
        ModelMemoryProfiler.log("blaze3d-mesh-built bones=" + boneCount + " pages=" + pageCount
                + " vertices=" + vertexCount + " indices=" + indexCount, null);
    }

    @SuppressWarnings("unchecked")
    private static List<Blaze3DDrawPlan.DrawCommand>[] buildPlans(
            List<Blaze3DDrawPlan.Segment> segments, boolean translucentOnly) {
        List<Blaze3DDrawPlan.DrawCommand>[] plans = new List[4];
        for (int mask = 0; mask < plans.length; mask++) {
            plans[mask] = Blaze3DDrawPlan.commands(segments, mask, translucentOnly);
        }
        return plans;
    }

    private static long estimateBytes(int vertexCount, int indexCount, int boneCount) {
        long vertexBytes = (long) vertexCount * VERTEX_STRIDE;
        long indexBytes = (long) indexCount * Integer.BYTES;
        long perFrameBoneBytes = (long) boneCount * BONE_MATRIX_BYTES;
        return vertexBytes + indexBytes + perFrameBoneBytes;
    }

    public GpuBufferSlice vertexSlice() {
        return vertexBuffer.slice();
    }

    public GpuBufferSlice indexSlice() {
        return indexBuffer.slice();
    }

    public List<Blaze3DDrawPlan.DrawCommand> drawCommands(int renderPartMask, boolean translucentOnly) {
        if (renderPartMask < 0 || renderPartMask > 3) {
            return List.of();
        }
        return (translucentOnly ? translucentPlans : cutoutPlans)[renderPartMask];
    }

    public int indexDrawCount(int renderPartMask) {
        int count = 0;
        for (Blaze3DDrawPlan.DrawCommand command : drawCommands(renderPartMask, false)) {
            count += command.indexCount();
        }
        return count;
    }

    public int translucentIndexCount(int renderPartMask) {
        int count = 0;
        for (Blaze3DDrawPlan.DrawCommand command : drawCommands(renderPartMask, true)) {
            count += command.indexCount();
        }
        return count;
    }

    public boolean hasTranslucentIndices(int renderPartMask) {
        return !drawCommands(renderPartMask, true).isEmpty();
    }

    private static int[] buildPageMasks(List<Blaze3DDrawPlan.DrawCommand>[] cutoutPlans) {
        int[] masks = new int[4];
        for (int mask = 0; mask < plansLength(cutoutPlans); mask++) {
            int bits = 0;
            for (Blaze3DDrawPlan.DrawCommand command : cutoutPlans[mask]) {
                if (command.page() >= 0 && command.page() < 31) {
                    bits |= 1 << command.page();
                }
            }
            masks[mask] = bits;
        }
        return masks;
    }

    private static int plansLength(List<Blaze3DDrawPlan.DrawCommand>[] plans) {
        return plans == null ? 0 : plans.length;
    }

    public int requiredPageMask(int renderPartMask) {
        if (renderPartMask < 0 || renderPartMask >= pageMasks.length) {
            return ~0;
        }
        int bits = pageMasks[renderPartMask];
        return bits == 0 ? 1 : bits;
    }

    public boolean[] inspectHiddenGeometryBones(ByteBuffer bones) {
        if (bones == null || boneSpans.isEmpty() || geometryBones.length == 0) {
            return null;
        }
        boolean anyHidden = false;
        for (int i = 0; i < geometryBones.length; i++) {
            int boneIdx = geometryBones[i];
            if (bones.getFloat(boneIdx * BONE_MATRIX_BYTES + 132) > 0.5f) {
                anyHidden = true;
                break;
            }
        }
        if (!anyHidden) {
            return null;
        }
        boolean[] hidden = new boolean[boneCount];
        for (int i = 0; i < geometryBones.length; i++) {
            int boneIdx = geometryBones[i];
            if (bones.getFloat(boneIdx * BONE_MATRIX_BYTES + 132) > 0.5f) {
                hidden[boneIdx] = true;
            }
        }
        return hidden;
    }

    public List<Blaze3DDrawPlan.DrawCommand> visibleDrawCommands(
            int renderPartMask,
            boolean translucentOnly,
            boolean[] hiddenBones
    ) {
        List<Blaze3DDrawPlan.DrawCommand> fallback = drawCommands(renderPartMask, translucentOnly);
        if (hiddenBones == null || boneSpans.isEmpty()) {
            return fallback;
        }
        return Blaze3DDrawPlan.visibleCommands(
                boneSpans, renderPartMask, translucentOnly, hiddenBones, fallback, 32, 10);
    }

    public GpuBuffer[] acquireGlBoneBuffers(
            GpuDevice device,
            int pages,
            IntUnaryOperator pageBytesFn,
            IntFunction<ByteBuffer> pageDataFn,
            IntFunction<GpuBuffer> legacyFactory
    ) {
        if (!GL_REUSE_RING || device == null) {
            return rotateGlBoneBuffers(pages, legacyFactory);
        }
        if (pages <= 0) {
            return new GpuBuffer[0];
        }
        if (pages > pageCount) {
            throw new IllegalArgumentException("No bone page geometry for " + pages + "/" + pageCount);
        }
        int slot = glBoneCursor;
        glBoneCursor = (glBoneCursor + 1) % GL_BONE_RING;
        GpuBuffer[] buffers = glBoneRing[slot];
        int[] capacities = glBoneCapacities[slot];
        if (buffers == null || buffers.length != pages) {
            if (buffers != null) {
                for (GpuBuffer old : buffers) {
                    if (old != null) {
                        old.close();
                    }
                }
            }
            buffers = new GpuBuffer[pages];
            capacities = new int[pages];
            glBoneRing[slot] = buffers;
            glBoneCapacities[slot] = capacities;
        }
        CommandEncoder encoder = null;
        for (int page = 0; page < pages; page++) {
            int requiredBytes = pageBytesFn.applyAsInt(page);
            ByteBuffer data = pageDataFn.apply(page);
            if (buffers[page] == null || capacities[page] != requiredBytes) {
                if (buffers[page] != null) {
                    buffers[page].close();
                }
                final int p = page;
                buffers[page] = device.createBuffer(
                        () -> "spm-bone-texel-gl-p" + p, Blaze3DBoneStorage.bufferUsage(), data);
                capacities[page] = requiredBytes;
            } else {
                if (encoder == null) {
                    encoder = device.createCommandEncoder();
                }
                encoder.writeToBuffer(buffers[page].slice(0, requiredBytes), data);
            }
        }
        return buffers;
    }

    /**
     * Rotates one full set of per-page OpenGL texel buffers into a ring slot.
     * OpenGL binds the whole buffer (RenderPearl's GL backend ignores a buffer
     * slice offset), so every page is its own immutable buffer with offset 0.
     */
    public GpuBuffer[] rotateGlBoneBuffers(int pages, IntFunction<GpuBuffer> factory) {
        if (pages <= 0) {
            return new GpuBuffer[0];
        }
        if (pages > pageCount) {
            throw new IllegalArgumentException("No bone page geometry for " + pages + "/" + pageCount);
        }
        GpuBuffer[] created = new GpuBuffer[pages];
        try {
            for (int page = 0; page < pages; page++) {
                created[page] = factory.apply(page);
                if (created[page] == null) {
                    throw new IllegalStateException("Null OpenGL bone page buffer " + page);
                }
            }
        } catch (Throwable failure) {
            for (GpuBuffer buffer : created) {
                if (buffer != null) {
                    try {
                        buffer.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
            throw failure;
        }
        int slot = glBoneCursor;
        glBoneCursor = (glBoneCursor + 1) % GL_BONE_RING;
        GpuBuffer[] previous = glBoneRing[slot];
        glBoneRing[slot] = created;
        if (previous != null) {
            for (GpuBuffer buffer : previous) {
                if (buffer != null) {
                    buffer.close();
                }
            }
        }
        return created;
    }

    public List<Blaze3DDrawPlan.Segment> segments() {
        return segments;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        vertexBuffer.close();
        indexBuffer.close();
        for (int i = 0; i < glBoneRing.length; i++) {
            GpuBuffer[] pages = glBoneRing[i];
            glBoneRing[i] = null;
            if (pages != null) {
                for (GpuBuffer page : pages) {
                    if (page != null) {
                        page.close();
                    }
                }
            }
        }
        MemoryUtil.memFree(perFrameBoneBuffer);
        ResourceLifecycleStats.onDirectBufferFreed(null, (long) boneCount * BONE_MATRIX_BYTES);
        ResourceLifecycleStats.onGpuMeshDisposed(null, this.estimatedBytes);
        ModelMemoryProfiler.log("blaze3d-mesh-disposed bones=" + boneCount + " pages=" + pageCount
                + " vertices=" + vertexCount + " indices=" + indexCount, null);
    }
}
