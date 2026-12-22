package com.micaftic.morpher.client.model.core;

import dev.spm.core.api.BonePose;
import dev.spm.core.runtime.ModernSession;
import dev.spm.core.scene.EulerConventions;
import java.util.Objects;

/**
 * Pure conversion/read helpers for a Core Modern {@link BonePose}. There are two deliberately
 * separate host targets; their vector results have distinct types so they cannot be fed to the
 * wrong consumer by accident.
 *
 * <h2>Target A: legacy clip author vectors ({@link AuthorVectors})</h2>
 * {@code CoreAnimationAdapter.keyframe(double, int, int, int, float[], float[], float[], float[])}
 * (<code>CoreAnimationAdapter.java:376-400</code>) stores keyframe <em>author units</em> that the
 * legacy host evaluator later turns into render values (<code>:25-37</code>). Positions use
 * <code>(-kx*16, +ky*16, +kz*16)</code> at <code>:392-395</code>. Rotations are converted by
 * {@code CoreEulerCompat.xyzToHostStorage} at <code>:385-390</code>; that delegates to
 * {@link EulerConventions#toHostStorageDegrees(float,float,float)}
 * (<code>CoreEulerCompat.java:23-25</code>). Single-axis inputs match
 * {@code (-deg x, -deg y, +deg z)}; non-zero multi-axis sets are decomposed from Core's
 * {@code Rx*Ry*Rz}/{@code ZYX} composition to host storage {@code Rz*Ry*Rx}/{@code XYZ}
 * (spm-core {@code scene/.../EulerConventions.java:58-80}). This bridge uses the same
 * {@link EulerConventions} function, so it also preserves true multi-axis equivalence instead of
 * only negating components.
 *
 * <h2>Target B: live scene matrices ({@link ScenePoseVectors})</h2>
 * {@code com.micaftic.morpher.client.render.ModelScenePose.writeBonePose(BonePose)}
 * (<code>ModelScenePose.java:185-196</code>) forwards directly to
 * {@code writePoseVectors(pose, pose.rotations(), pose.translations(), pose.scales())}. That
 * writer expects Core radians and Core block-unit translations and performs the host pixel
 * conversion itself at <code>:232-242</code>: it stores rotation radians unchanged, writes
 * {@code -px*16, +py*16, +pz*16}, and scales unchanged at <code>:243-252</code>. Therefore
 * {@link #toScenePoseVectors(BonePose)} copies the Core vectors with <em>no</em> sign flip, degree
 * conversion or pixel scaling. For example Core rotation X=0.5 rad stays 0.5; Core translation
 * X=-1/16 block stays -1/16 (the host writer later emits +1 pixel). Feeding
 * {@link AuthorVectors} to that writer would apply the translation conversion twice; never mix
 * the two conventions.
 *
 * <h2>Tint, visibility and glow read helpers</h2>
 * Core {@code colorsRgba} is {@code 0xAABBGGRR}: red in bits 0..7, green 8..15, blue 16..23,
 * alpha 24..31 (spm-core {@code api/.../BonePose.java:5-9}). Glow is a raw {@code 0..15}
 * override or {@code 255} to follow host light (<code>BonePose.java:7-9,26</code>).
 * {@code ModelScenePose.writePoseVectors} currently uses colors only for its
 * {@code alpha == 0} own-bone hide check at <code>ModelScenePose.java:253</code>; RGB tint is not
 * forwarded into its matrix buffer or vertex color, and glow is not rendered directly by that
 * method. It only encodes a dynamic glow override into the spare fourth slot of
 * {@code absPivotData} at <code>:255-265</code> (<code>0</code> = static default,
 * <code>-1</code> = explicitly disable static glow, <code>1..16</code> = level 0..15).
 * Downstream {@code SpmCoreBoneMatrixWriter} reads that slot for light resolution (see
 * {@code resolveBonePackedLight} there). The helpers below are pure reads/conversions and do not
 * mutate a scene or pretend RGB is already rendered there.
 */
public final class CpmModernPoseBridge {
    private CpmModernPoseBridge() {
    }

    /**
     * Author-unit vectors for the legacy {@code CoreAnimationAdapter} clip path only.
     * Rotations are host storage degrees, translations are YSM pixels, scales are multipliers.
     */
    public record AuthorVectors(float[] rotationsDegrees, float[] translationsPixels, float[] scales) {
        public AuthorVectors {
            rotationsDegrees = Objects.requireNonNull(rotationsDegrees, "rotationsDegrees").clone();
            translationsPixels = Objects.requireNonNull(translationsPixels, "translationsPixels").clone();
            scales = Objects.requireNonNull(scales, "scales").clone();
            if (rotationsDegrees.length != translationsPixels.length
                    || rotationsDegrees.length != scales.length
                    || rotationsDegrees.length % 3 != 0) {
                throw new IllegalArgumentException("Pose vector sizes disagree");
            }
        }

        @Override public float[] rotationsDegrees() { return rotationsDegrees.clone(); }
        @Override public float[] translationsPixels() { return translationsPixels.clone(); }
        @Override public float[] scales() { return scales.clone(); }
    }

    /**
     * Core-space vectors for {@code ModelScenePose.writePoseVectors(pose, rot, pos, scale)}.
     * Rotation is radians, translation is Core blocks, scale is a multiplier; the scene writer
     * performs its own pixel and axis conversion. Pass the original same {@link BonePose} to the
     * writer for hidden/children/color/glow metadata.
     */
    public record ScenePoseVectors(float[] rotations, float[] translations, float[] scales) {
        public ScenePoseVectors {
            rotations = Objects.requireNonNull(rotations, "rotations").clone();
            translations = Objects.requireNonNull(translations, "translations").clone();
            scales = Objects.requireNonNull(scales, "scales").clone();
            if (rotations.length != translations.length || rotations.length != scales.length
                    || rotations.length % 3 != 0) {
                throw new IllegalArgumentException("Pose vector sizes disagree");
            }
        }

        @Override public float[] rotations() { return rotations.clone(); }
        @Override public float[] translations() { return translations.clone(); }
        @Override public float[] scales() { return scales.clone(); }
    }

    public static AuthorVectors toHostAuthorVectors(ModernSession.Frame frame) {
        Objects.requireNonNull(frame, "frame");
        return toHostAuthorVectors(frame.pose());
    }

    /**
     * Converts Core final local channels into legacy author-unit keyframe vectors.
     * This is not the input format for {@code ModelScenePose}; use
     * {@link #toScenePoseVectors(BonePose)} for that path.
     */
    public static AuthorVectors toHostAuthorVectors(BonePose pose) {
        Objects.requireNonNull(pose, "pose");
        float[] coreRotation = pose.rotations();
        float[] coreTranslation = pose.translations();
        float[] scales = pose.scales();
        int n = coreRotation.length;
        float[] rotationsDegrees = new float[n];
        float[] translationsPixels = new float[n];
        for (int i = 0; i < n; i += 3) {
            // Same conversion CoreAnimationAdapter keyframe() applies before storing ClipSpec.
            float[] storage = EulerConventions.toHostStorageDegrees(
                    (float) Math.toDegrees(coreRotation[i]),
                    (float) Math.toDegrees(coreRotation[i + 1]),
                    (float) Math.toDegrees(coreRotation[i + 2]));
            rotationsDegrees[i] = storage[0];
            rotationsDegrees[i + 1] = storage[1];
            rotationsDegrees[i + 2] = storage[2];
            // Core blocks (+X right) -> legacy author pixels (-X,+Y,+Z), CoreAnimationAdapter:392-395.
            translationsPixels[i] = (float) (-coreTranslation[i] * 16.0);
            translationsPixels[i + 1] = (float) (coreTranslation[i + 1] * 16.0);
            translationsPixels[i + 2] = (float) (coreTranslation[i + 2] * 16.0);
        }
        return new AuthorVectors(rotationsDegrees, translationsPixels, scales);
    }

    public static ScenePoseVectors toScenePoseVectors(ModernSession.Frame frame) {
        Objects.requireNonNull(frame, "frame");
        return toScenePoseVectors(frame.pose());
    }

    /**
     * Copies Core vectors unchanged for {@code ModelScenePose.writePoseVectors}. The writer at
     * {@code ModelScenePose.java:185-196,218-252} writes rotation radians directly, negates and
     * pixel-scales translation X itself, and keeps scales and Y/Z signs unchanged.
     */
    public static ScenePoseVectors toScenePoseVectors(BonePose pose) {
        Objects.requireNonNull(pose, "pose");
        return new ScenePoseVectors(pose.rotations(), pose.translations(), pose.scales());
    }

    /** Raw packed Core tint {@code 0xAABBGGRR} for one bone. */
    public static int tintRgba(BonePose pose, int boneIndex) {
        Objects.requireNonNull(pose, "pose");
        Objects.checkIndex(boneIndex, pose.boneCount());
        return pose.colorAt(boneIndex);
    }

    /** Normalised RGBA floats in display order {@code r,g,b,a} from Core's little-endian packed int. */
    public static float[] tintRgbaFloat(BonePose pose, int boneIndex) {
        int rgba = tintRgba(pose, boneIndex);
        return new float[]{
                ((rgba >>> 0) & 0xff) / 255.0f,
                ((rgba >>> 8) & 0xff) / 255.0f,
                ((rgba >>> 16) & 0xff) / 255.0f,
                ((rgba >>> 24) & 0xff) / 255.0f};
    }

    /** Normalised RGB floats in display order {@code r,g,b}; alpha is intentionally not applied. */
    public static float[] tintRgbFloat(BonePose pose, int boneIndex) {
        float[] rgba = tintRgbaFloat(pose, boneIndex);
        return new float[]{rgba[0], rgba[1], rgba[2]};
    }

    /** Whether the scene writer's own-bone hide rule sees zero alpha in this tint. */
    public static boolean tintHidesOwnBone(BonePose pose, int boneIndex) {
        return (tintRgba(pose, boneIndex) >>> 24) == 0;
    }

    /** Raw Core dynamic glow value: {@code 0..15} override, or {@code 255} to follow host light. */
    public static int glowLevel(BonePose pose, int boneIndex) {
        Objects.requireNonNull(pose, "pose");
        Objects.checkIndex(boneIndex, pose.boneCount());
        return pose.glowAt(boneIndex);
    }

    /** True for Core's {@code 255} sentinel: no dynamic override, use the host/static bone light. */
    public static boolean glowFollowsHostLight(BonePose pose, int boneIndex) {
        return glowLevel(pose, boneIndex) == 255;
    }

    /**
     * Pure equivalent of the glow-slot encoding in {@code ModelScenePose.java:255-265}.
     *
     * @param coreGlow Core glow value {@code 0..15} or {@code 255}
     * @param staticGlow the host model's baked static glow flag for that bone
     * @return the float to store in {@code absPivotData[boneIndex*4+3]}
     */
    public static float sceneAbsPivotGlowSlot(int coreGlow, boolean staticGlow) {
        if (coreGlow >= 0 && coreGlow <= 15) {
            return staticGlow && coreGlow == 15 ? 0.0f : (float) (coreGlow + 1);
        }
        if (coreGlow == 255) {
            return staticGlow ? -1.0f : 0.0f;
        }
        throw new IllegalArgumentException("Core glow must be 0..15 or 255: " + coreGlow);
    }
}
