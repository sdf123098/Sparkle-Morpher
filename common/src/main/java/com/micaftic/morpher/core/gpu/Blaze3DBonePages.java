package com.micaftic.morpher.core.gpu;

/**
 * Static page geometry for the GPU bone texel buffers.
 *
 * <p>An RGBA32F texel is 16 bytes and one bone record is 9 texels (144 bytes).
 * OpenGL only guarantees {@code GL_MAX_TEXTURE_BUFFER_SIZE >= 65,536}, so the
 * conservative page capacity shared by OpenGL and Vulkan is
 * {@code floor(65_536 / 9) = 7,281} bones. There is deliberately no global
 * bone-count limit: larger models simply consume more pages.</p>
 */
public final class Blaze3DBonePages {
    public static final int TEXELS_PER_BONE = 9;
    public static final int TEXEL_BYTES = Float.BYTES * 4;
    public static final int BONE_BYTES = TEXELS_PER_BONE * TEXEL_BYTES;
    public static final int MIN_TEXEL_BUFFER_TEXELS = 65_536;
    public static final int MAX_BONES_PER_PAGE = MIN_TEXEL_BUFFER_TEXELS / TEXELS_PER_BONE;
    public static final int MAX_TEXELS_PER_PAGE = MAX_BONES_PER_PAGE * TEXELS_PER_BONE;
    public static final int MAX_PAGE_BYTES = MAX_BONES_PER_PAGE * BONE_BYTES;

    static {
        if (BONE_BYTES != 144 || MAX_BONES_PER_PAGE != 7_281
                || TEXEL_BYTES != Blaze3DBoneStorage.TEXEL_BYTES) {
            throw new ExceptionInInitializerError("Unexpected bone texel layout");
        }
    }

    private Blaze3DBonePages() {
    }

    public static int pageCount(int boneCount) {
        if (boneCount <= 0) {
            return 0;
        }
        return (boneCount + MAX_BONES_PER_PAGE - 1) / MAX_BONES_PER_PAGE;
    }

    public static int pageBase(int pageIndex) {
        if (pageIndex < 0 || pageIndex > Integer.MAX_VALUE / MAX_BONES_PER_PAGE) {
            throw new IllegalArgumentException("Invalid bone page index " + pageIndex);
        }
        return pageIndex * MAX_BONES_PER_PAGE;
    }

    public static int pageForBone(int boneIndex) {
        if (boneIndex < 0) {
            throw new IllegalArgumentException("Invalid global bone index " + boneIndex);
        }
        return boneIndex / MAX_BONES_PER_PAGE;
    }

    public static int boneCountInPage(int totalBoneCount, int pageIndex) {
        int pages = pageCount(totalBoneCount);
        if (pageIndex < 0 || pageIndex >= pages) {
            return 0;
        }
        int base = pageBase(pageIndex);
        return Math.min(MAX_BONES_PER_PAGE, totalBoneCount - base);
    }

    public static int pageByteOffset(int totalBoneCount, int pageIndex) {
        int base = pageBase(pageIndex);
        if (base < 0 || base >= Math.max(0, totalBoneCount)) {
            throw new IllegalArgumentException("Bone page " + pageIndex + " is outside " + totalBoneCount);
        }
        return Math.multiplyExact(base, BONE_BYTES);
    }

    public static int pageBytes(int totalBoneCount, int pageIndex) {
        return boneCountInPage(totalBoneCount, pageIndex) * BONE_BYTES;
    }

    public static int pageTexels(int totalBoneCount, int pageIndex) {
        return boneCountInPage(totalBoneCount, pageIndex) * TEXELS_PER_BONE;
    }

    /** Actual bytes in all page slices for one model; one record is 144 bytes. */
    public static long bufferBytes(int boneCount) {
        return boneCount <= 0 ? 0L : (long) boneCount * BONE_BYTES;
    }
}
