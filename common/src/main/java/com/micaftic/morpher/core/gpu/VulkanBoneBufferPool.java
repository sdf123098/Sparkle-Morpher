package com.micaftic.morpher.core.gpu;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.List;

/** Render-thread pool. A bone snapshot cannot be overwritten before its GPU fence completes. */
final class VulkanBoneBufferPool implements AutoCloseable {
    private final long bytes;
    private final List<Lease> buffers = new ArrayList<>();
    private boolean closed;

    VulkanBoneBufferPool(long bytes) { this.bytes = bytes; }

    /**
     * Render-thread ref-counted wrapper around a single {@link GpuFence} so all bone leases
     * retired at the end of a frame share one GPU fence instead of creating one per entity draw.
     */
    static final class SharedFence {
        private GpuFence fence;
        private int refs;
        private boolean completed;

        SharedFence(GpuFence fence, int refs) {
            this.fence = fence;
            this.refs = refs;
        }

        boolean isComplete() {
            if (completed) return true;
            if (fence == null || fence.awaitCompletion(0)) {
                completed = true;
                return true;
            }
            return false;
        }

        void release() {
            if (--refs <= 0 && fence != null) {
                fence.close();
                fence = null;
            }
        }
    }

    static SharedFence createSharedFence(int leaseCount) {
        if (leaseCount <= 0) return null;
        return new SharedFence(RenderSystem.getDevice().createCommandEncoder().createFence(), leaseCount);
    }

    Lease acquire() {
        if (closed) throw new IllegalStateException("Bone storage pool is closed");
        for (Lease lease : buffers) {
            if (lease.reserved) continue;
            if (lease.sharedFence != null) {
                if (!lease.sharedFence.isComplete()) continue;
                if (lease.ssboSubmitted) VulkanBoneStorage.ssboDrawCompleted();
                lease.sharedFence.release();
                lease.sharedFence = null;
            } else if (lease.fence != null) {
                if (!lease.fence.awaitCompletion(0)) continue;
                if (lease.ssboSubmitted) VulkanBoneStorage.ssboDrawCompleted();
                lease.fence.close();
                lease.fence = null;
            }
            lease.ssboSubmitted = false;
            lease.reserved = true;
            return lease;
        }
        Lease lease = new Lease(RenderSystem.getDevice().createBuffer(
                () -> "sparkle_morpher_bone_storage", VulkanBoneStorage.bufferUsage(), bytes));
        buffers.add(lease);
        return lease;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        for (Lease lease : buffers) {
            if (lease.sharedFence != null) {
                lease.sharedFence.release();
                lease.sharedFence = null;
            }
            if (lease.fence != null) {
                lease.fence.close();
                lease.fence = null;
            }
            lease.buffer.close(); // Minecraft defers the actual Vulkan destruction.
        }
        buffers.clear();
    }

    final class Lease {
        final GpuBuffer buffer;
        boolean ssboSubmitted;
        private GpuFence fence;
        private SharedFence sharedFence;
        private boolean reserved = true;
        private Lease(GpuBuffer buffer) { this.buffer = buffer; }

        void retire() {
            if (!reserved) return;
            reserved = false;
            if (!closed) fence = RenderSystem.getDevice().createCommandEncoder().createFence();
        }

        void retire(SharedFence frameFence) {
            if (!reserved) return;
            reserved = false;
            if (!closed && frameFence != null) {
                sharedFence = frameFence;
            } else if (frameFence != null) {
                frameFence.release();
            }
        }
    }
}
