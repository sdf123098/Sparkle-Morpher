package com.micaftic.morpher.core.gpu;

/**
 * Static page geometry for 26.1.2's RGBA8 uniform texel bone buffers.
 *
 * <p>26.1.2's OpenGL backend uses RGBA8 texels (4 bytes/texel), so one 144-byte bone
 * record consumes 36 texels. OpenGL guarantees {@code GL_MAX_TEXTURE_BUFFER_SIZE >= 65,536},
 * giving a conservative page capacity of {@code floor(65_536 / 36) = 1,820} bones per page
 * with no global bone-count limit.</p>
 */
public final class Blaze3DBonePages {
    public static final int TEXELS_PER_BONE = 36;
    public static final int TEXEL_BYTES = Byte.BYTES * 4;
    public static final int BONE_BYTES = TEXELS_PER_BONE * TEXEL_BYTES;
    public static final int MIN_TEXEL_BUFFER_TEXELS = 65_536;
    public static final int MAX_BONES_PER_PAGE = MIN_TEXEL_BUFFER_TEXELS / TEXELS_PER_BONE;
    public static final int MAX_TEXELS_PER_PAGE = MAX_BONES_PER_PAGE * TEXELS_PER_BONE;
    public static final int MAX_PAGE_BYTES = MAX_BONES_PER_PAGE * BONE_BYTES;

    static {
        if (BONE_BYTES != 144 || MAX_BONES_PER_PAGE != 1_820) {
            throw new ExceptionInInitializerError("Unexpected 26.1.2 RGBA8 bone texel layout");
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

    public static long bufferBytes(int boneCount) {
        return boneCount <= 0 ? 0L : (long) boneCount * BONE_BYTES;
    }
}
