package com.micaftic.morpher.core.gpu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.GpuFence;

/**
 * Single-arena bone storage for the Blaze3D/Vulkan skinning path.
 *
 * <h2>Why an arena</h2>
 * The previous design gave <em>every model</em> its own {@code GpuBuffer} and retired it with a
 * per-model fence. Two consequences showed up in game:
 * <ul>
 *   <li>a per-model fence that was re-created every frame raced the buffer reuse check, so a bone
 *       snapshot could be overwritten while the GPU was still reading it — the model collapsed to
 *       nothing for a frame (visible as a 1-frame flicker with the entity shadow still drawn);</li>
 *   <li>hundreds of small allocations plus one fence object per model per frame is pure driver
 *       overhead at 800+ FPS.</li>
 * </ul>
 *
 * <p>This class replaces that with two large storage buffers used round-robin, one per frame, and a
 * single fence per frame. Within a frame each model gets a 256-byte-aligned slice; the frame's draws
 * all reference the same buffer, and the buffer is only reused after the frame that last used it has
 * completed on the GPU. No per-model lifetime tracking is involved, so a model can never observe a
 * half-written snapshot.</p>
 *
 * <h2>Frame boundary</h2>
 * {@link #beginFrame()} / {@link #endFrame()} are called from the world render hook
 * ({@code WorldRendererMixin}, {@code render} HEAD/RETURN), which is unconditional — the arena keeps
 * working even when the in-pipeline draw channel is disabled.
 *
 * <h2>Overflow</h2>
 * If a frame needs more than one slot's capacity the arena stops handing out slices for that frame and
 * the caller falls back to the CPU skinning path for the rest of the frame. That is a correctness-first
 * degradation: nothing is drawn from a wrapper-around buffer.
 */
public final class VulkanBoneArena {
    /** Per-slot capacity. Three slots are live at once (2 in-flight GPU submits + 1 CPU recording slot). */
    private static final long SLOT_BYTES = Long.getLong("sm.vulkan.boneArenaBytesPerSlot", 16L << 20);
    /**
     * 256 bytes covers {@code minStorageBufferOffsetAlignment} and
     * {@code minUniformBufferOffsetAlignment} on every desktop driver we target (AMD 16/4, NVIDIA
     * 32/16, Intel 64/16, Apple 256/16).
     */
    private static final long ALIGNMENT = 256L;
    /** Do not hand out a slice for a 1-bone model that still costs a cache line of bookkeeping. */
    private static final long MIN_SLICE = 1024L;

    /** Triple-buffered arena: RenderPearl allows 2 submits in flight, so 3 slots keep 1 free every frame. */
    static final int SLOTS = 3;

    /** Minimal fence view so slot lifecycle and cursor reset can be unit-tested without a Vulkan device. */
    interface FenceHandle {
        boolean isComplete();
        void close();
    }

    /** Pure slot/fence/cursor state machine shared by the live Vulkan arena and unit tests. */
    static final class RingState {
        final int slotCount;
        final long slotBytes;
        final FenceHandle[] fences;
        final long[] cursors;
        int slot;
        boolean open;
        boolean slotAcquired;
        boolean overflowed;
        long allocatedThisFrame;
        long framesServed;
        long overflowFrames;
        long reuseWaits;

        RingState(int slotCount, long slotBytes) {
            this.slotCount = slotCount;
            this.slotBytes = slotBytes;
            this.fences = new FenceHandle[slotCount];
            this.cursors = new long[slotCount];
            this.slot = slotCount - 1;
        }

        boolean beginFrame() {
            open = true;
            overflowed = false;
            slotAcquired = false;
            allocatedThisFrame = 0L;
            framesServed++;

            for (int attempt = 1; attempt <= slotCount; attempt++) {
                int candidate = (slot + attempt) % slotCount;
                FenceHandle pending = fences[candidate];
                if (pending != null) {
                    if (!pending.isComplete()) {
                        // Keep the in-flight fence intact so we never overwrite a slot the GPU is still reading.
                        continue;
                    }
                    pending.close();
                    fences[candidate] = null;
                }
                slot = candidate;
                // Reset the bump cursor every time a completed/free slot is acquired for a new frame.
                cursors[slot] = 0L;
                slotAcquired = true;
                return true;
            }

            reuseWaits++;
            overflowed = true;
            return false;
        }

        long allocate(long bytes) {
            if (!open || !slotAcquired || overflowed) {
                return -1L;
            }
            long need = Math.max(MIN_SLICE, roundUp(bytes, ALIGNMENT));
            long offset = cursors[slot];
            if (offset + need > slotBytes) {
                overflowed = true;
                overflowFrames++;
                return -1L;
            }
            cursors[slot] = offset + need;
            allocatedThisFrame += need;
            return offset;
        }

        void endFrame(java.util.function.Supplier<FenceHandle> fenceSupplier) {
            if (!open) {
                return;
            }
            open = false;
            if (!slotAcquired) {
                // Every slot was in flight; never clear another slot's pending fence.
                return;
            }
            if (allocatedThisFrame > 0L) {
                fences[slot] = fenceSupplier.get();
            } else {
                fences[slot] = null;
            }
        }

        void closeAll() {
            for (int i = 0; i < slotCount; i++) {
                if (fences[i] != null) {
                    fences[i].close();
                    fences[i] = null;
                }
                cursors[i] = 0L;
            }
            open = false;
            slotAcquired = false;
            overflowed = false;
            allocatedThisFrame = 0L;
        }
    }

    private static final GpuBuffer[] buffers = new GpuBuffer[SLOTS];
    private static final RingState ring = new RingState(SLOTS, SLOT_BYTES);
    /**
     * True when the currently open arena frame was opened by a PIP/GUI preview pass rather than
     * by {@code GameRenderer.render}. PIP preparation can run after the client-frame hook has
     * already closed the world frame; without this the preview's {@link #allocate(long)} returned
     * -1 and every HUD/preview draw silently fell back to CPU skinning.
     */
    private static boolean previewFrameOpened;

    private VulkanBoneArena() {
    }

    /**
     * Rotates to a completed slot and resets its bump cursor for the new frame.
     * Any slot whose GPU fence has not signaled yet keeps its fence intact and is skipped.
     */
    public static void beginFrame() {
        if (!isAvailable()) {
            return;
        }
        if (!ring.beginFrame()) {
            GpuDebugLog.warn("All {} Vulkan bone arena slots still in flight; skipping GPU skinning for "
                    + "this frame (occurrence {})", SLOTS, ring.reuseWaits);
        }
    }

    /**
     * Opens an arena frame for a GUI/PIP preview when the client-frame arena is already closed.
     * Reuses an already-open frame (no fence/rotation churn). Must be paired with
     * {@link #endPreviewFrame()} at the end of the PIP prepare call.
     */
    public static void beginPreviewFrame() {
        if (!isAvailable() || ring.open) {
            return;
        }
        beginFrame();
        previewFrameOpened = ring.open;
    }

    /** Closes the preview-opened arena frame (no-op when the frame belonged to GameRenderer). */
    public static void endPreviewFrame() {
        if (!previewFrameOpened) {
            return;
        }
        previewFrameOpened = false;
        endFrame();
    }

    /** Closes the frame by publishing one fence that covers every slice handed out this frame. */
    public static void endFrame() {
        if (!isAvailable() || !ring.open) {
            return;
        }
        ring.endFrame(() -> {
            GpuFence raw = RenderSystem.getDevice().createCommandEncoder().createFence();
            return new FenceHandle() {
                @Override public boolean isComplete() { return raw.awaitCompletion(0L); }
                @Override public void close() { raw.close(); }
            };
        });
        if (ring.framesServed % 600L == 0L) {
            GpuDebugLog.verbose("[SM-VULKAN-ARENA] {}", diagnostics());
        }
    }

    /**
     * Reserves {@code bytes} in the current slot, or returns {@code -1} when the frame has already
     * overflowed (or the arena is not usable). Every returned offset is 256-byte aligned.
     */
    public static long allocate(long bytes) {
        if (!isAvailable() || !ring.open || !ring.slotAcquired || ring.overflowed) {
            return -1L;
        }
        int activeSlot = ring.slot;
        GpuBuffer buffer = buffers[activeSlot];
        if (buffer == null) {
            try {
                buffer = RenderSystem.getDevice().createBuffer(
                        () -> "sparkle_morpher_bone_arena_" + activeSlot,
                        VulkanBoneStorage.bufferUsage(), SLOT_BYTES);
            } catch (Throwable t) {
                ring.overflowed = true;
                GpuDebugLog.warn("Vulkan bone arena could not allocate slot {}: {}", activeSlot, t.toString());
                return -1L;
            }
            buffers[activeSlot] = buffer;
        }
        long beforeOffset = ring.cursors[activeSlot];
        long offset = ring.allocate(bytes);
        if (offset < 0L) {
            long need = Math.max(MIN_SLICE, roundUp(bytes, ALIGNMENT));
            GpuDebugLog.warn("Vulkan bone arena slot {} overflowed (need {} more bytes, {} of {} used); "
                    + "falling back to CPU skinning for the rest of this frame",
                    activeSlot, need, beforeOffset, SLOT_BYTES);
            return -1L;
        }
        return offset;
    }

    /** Uploads {@code data} into the slice returned by {@link #allocate(long)}. */
    public static void upload(long offset, java.nio.ByteBuffer data) {
        if (offset < 0L || !ring.slotAcquired || !isAvailable()) {
            return;
        }
        GpuBuffer buffer = buffers[ring.slot];
        if (buffer == null) {
            return;
        }
        // The kernel sizes the copy from data.remaining(), so the slice length has to match it
        // exactly; callers keep the staging buffer at position 0 (capacity == bone bytes).
        RenderSystem.getDevice().createCommandEncoder().writeToBuffer(
                buffer.slice(offset, data.remaining()), data);
    }

    /** The bound slice for a draw; {@code null} means the caller must not draw. */
    public static GpuBufferSlice slice(long offset, long length) {
        GpuBuffer buffer = (offset < 0L || !ring.slotAcquired) ? null : buffers[ring.slot];
        return buffer == null ? null : buffer.slice(offset, length);
    }

    public static boolean isAvailable() {
        return VulkanBoneStorage.arenaEnabled() && RenderSystem.getDevice() != null;
    }

    public static void close() {
        ring.closeAll();
        previewFrameOpened = false;
        for (int i = 0; i < SLOTS; i++) {
            if (buffers[i] != null) {
                buffers[i].close();
                buffers[i] = null;
            }
        }
    }

    public static String diagnostics() {
        int live = 0;
        for (int i = 0; i < SLOTS; i++) {
            if (buffers[i] != null) live++;
        }
        return "frames=" + ring.framesServed + " overflow_frames=" + ring.overflowFrames
                + " reuse_waits=" + ring.reuseWaits
                + " slot0_bytes=" + ring.cursors[0] + " slot1_bytes=" + ring.cursors[1]
                + " slot2_bytes=" + ring.cursors[2]
                + " slots_live=" + live;
    }

    private static long roundUp(long value, long alignment) {
        long remainder = value % alignment;
        return remainder == 0L ? value : value + (alignment - remainder);
    }
}


