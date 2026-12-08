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
    /** Per-slot capacity. Two slots are live at once, so the resident cost is twice this. */
    private static final long SLOT_BYTES = Long.getLong("sm.vulkan.boneArenaBytesPerSlot", 32L << 20);
    /**
     * 256 bytes covers {@code minStorageBufferOffsetAlignment} and
     * {@code minUniformBufferOffsetAlignment} on every desktop driver we target (AMD 16/4, NVIDIA
     * 32/16, Intel 64/16, Apple 256/16).
     */
    private static final long ALIGNMENT = 256L;
    /** Do not hand out a slice for a 1-bone model that still costs a cache line of bookkeeping. */
    private static final long MIN_SLICE = 1024L;

    private static final int SLOTS = 2;

    private static final GpuBuffer[] buffers = new GpuBuffer[SLOTS];
    private static final GpuFence[] fences = new GpuFence[SLOTS];
    private static final long[] cursors = new long[SLOTS];
    private static int slot = SLOTS - 1;
    private static boolean open;
    private static boolean overflowed;
    private static long allocatedThisFrame;
    private static long framesServed;
    private static long overflowFrames;
    private static long reuseWaits;

    private VulkanBoneArena() {
    }

    /**
     * Rotates to the other slot. The slot being re-entered must have finished on the GPU, otherwise its
     * slices are still being sampled by a draw from two frames ago.
     */
    public static void beginFrame() {
        if (!isAvailable()) {
            return;
        }
        slot = (slot + 1) % SLOTS;
        open = true;
        overflowed = false;
        allocatedThisFrame = 0;
        framesServed++;

        GpuFence pending = fences[slot];
        if (pending != null) {
            // Never block the render thread on a slot: if the GPU has not finished with it, skip GPU
            // skinning for this frame (the caller falls back to CPU skinning, the picture stays right)
            // and let the next frame retry. Blocking with an unknown timeout unit risks a frame hitch
            // or a multi-second stall, and overwriting a live snapshot corrupts geometry.
            if (!pending.awaitCompletion(0L)) {
                reuseWaits++;
                overflowed = true;
                GpuDebugLog.warn("Vulkan bone arena slot {} still in flight; skipping GPU skinning for "
                        + "this frame (occurrence {})", slot, reuseWaits);
            }
            pending.close();
            fences[slot] = null;
        }
    }

    /** Closes the frame by publishing one fence that covers every slice handed out this frame. */
    public static void endFrame() {
        if (!isAvailable() || !open) {
            return;
        }
        open = false;
        if (allocatedThisFrame > 0) {
            fences[slot] = RenderSystem.getDevice().createCommandEncoder().createFence();
        } else {
            // Nothing was drawn from this slot; its buffer can be reused without waiting.
            fences[slot] = null;
        }
        if (framesServed % 600L == 0L) {
            GpuDebugLog.verbose("[SM-VULKAN-ARENA] {}", diagnostics());
        }
    }

    /**
     * Reserves {@code bytes} in the current slot, or returns {@code -1} when the frame has already
     * overflowed (or the arena is not usable). Every returned offset is 256-byte aligned.
     */
    public static long allocate(long bytes) {
        if (!isAvailable() || !open || overflowed) {
            return -1L;
        }
        long need = Math.max(MIN_SLICE, roundUp(bytes, ALIGNMENT));
        GpuBuffer buffer = buffers[slot];
        if (buffer == null) {
            try {
                buffer = RenderSystem.getDevice().createBuffer(
                        () -> "sparkle_morpher_bone_arena_" + slot,
                        VulkanBoneStorage.bufferUsage(), SLOT_BYTES);
            } catch (Throwable t) {
                overflowed = true;
                GpuDebugLog.warn("Vulkan bone arena could not allocate slot {}: {}", slot, t.toString());
                return -1L;
            }
            buffers[slot] = buffer;
            cursors[slot] = 0L;
        }
        long offset = cursors[slot];
        if (offset + need > SLOT_BYTES) {
            overflowed = true;
            overflowFrames++;
            GpuDebugLog.warn("Vulkan bone arena slot {} overflowed (need {} more bytes, {} of {} used); "
                    + "falling back to CPU skinning for the rest of this frame",
                    slot, need, offset, SLOT_BYTES);
            return -1L;
        }
        cursors[slot] = offset + need;
        allocatedThisFrame += need;
        return offset;
    }

    /** Uploads {@code data} into the slice returned by {@link #allocate(long)}. */
    public static void upload(long offset, java.nio.ByteBuffer data) {
        if (offset < 0L || !isAvailable()) {
            return;
        }
        GpuBuffer buffer = buffers[slot];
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
        GpuBuffer buffer = offset < 0L ? null : buffers[slot];
        return buffer == null ? null : buffer.slice(offset, length);
    }

    public static boolean isAvailable() {
        return VulkanBoneStorage.arenaEnabled() && RenderSystem.getDevice() != null;
    }

    public static void close() {
        for (int i = 0; i < SLOTS; i++) {
            if (fences[i] != null) {
                fences[i].close();
                fences[i] = null;
            }
            if (buffers[i] != null) {
                buffers[i].close();
                buffers[i] = null;
            }
            cursors[i] = 0L;
        }
        open = false;
        overflowed = false;
    }

    public static String diagnostics() {
        return "frames=" + framesServed + " overflow_frames=" + overflowFrames
                + " reuse_waits=" + reuseWaits
                + " slot0_bytes=" + cursors[0] + " slot1_bytes=" + cursors[1]
                + " slots_live=" + (buffers[0] != null ? 1 : 0) + (buffers[1] != null ? 1 : 0);
    }

    private static long roundUp(long value, long alignment) {
        long remainder = value % alignment;
        return remainder == 0L ? value : value + (alignment - remainder);
    }
}



