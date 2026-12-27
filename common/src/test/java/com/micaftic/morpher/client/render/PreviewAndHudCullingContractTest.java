package com.micaftic.morpher.client.render;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreviewAndHudCullingContractTest {

    private static Path resolveRepoRoot() {
        Path cur = Path.of("").toAbsolutePath();
        while (cur != null) {
            if (Files.exists(cur.resolve("common/src/main/resources"))) {
                return cur;
            }
            cur = cur.getParent();
        }
        throw new IllegalStateException("Cannot locate repository root from " + Path.of("").toAbsolutePath());
    }

    @Test
    void blaze3dShadersFlipFrontFaceInsteadOfDisablingCulling() throws IOException {
        Path root = resolveRepoRoot();
        String vsh = Files.readString(root.resolve(
                "common/src/main/resources/assets/sparkle_morpher/shaders/core/blaze3d_bone_skin_texel.vsh"));
        String fsh = Files.readString(root.resolve(
                "common/src/main/resources/assets/sparkle_morpher/shaders/core/blaze3d_bone_skin.fsh"));

        assertTrue(vsh.contains("ProjMat[0][0] * ProjMat[1][1]"),
                "vertex shader must include projection XY handedness in facingSign");
        assertTrue(vsh.contains("mat3(ModelViewMat) * mat3(boneTransform)"),
                "vertex shader must include ModelViewMat handedness in facingSign");
        assertFalse(fsh.contains("bool doCull = facingSign >= 0.0;"),
                "fragment shader must not disable culling on mirrored transforms");
        assertTrue(fsh.contains("bool isFront = (facingSign < 0.0) ? !gl_FrontFacing : gl_FrontFacing;"),
                "fragment shader must flip gl_FrontFacing when facingSign is negative");
        assertTrue(fsh.contains("if (cullable != 0u && !isFront)"),
                "fragment shader must cull based on flipped isFront");
    }

    @Test
    void cpuBridgeCullingMatchesPerspectiveWorldAndMirroredOrthographicPreviews() {
        // World camera sits at origin looking down -Z.
        // Quad on z = -5 facing +Z (CCW): front face -> kept; CW (inverted shell outer) -> culled.
        assertFalse(ModelRendererBridge.isBackfaceCulled(
                -1, -1, -5, 1, -1, -5, 1, 1, -5, 1.0f, false),
                "world outward CCW face must not be culled");
        assertTrue(ModelRendererBridge.isBackfaceCulled(
                1, -1, -5, -1, -1, -5, -1, 1, -5, 1.0f, false),
                "world inverted-hull CW outer face must be culled");

        // Mirrored world bone (detSign = -1): winding flips, culling flips to match.
        assertTrue(ModelRendererBridge.isBackfaceCulled(
                -1, -1, -5, 1, -1, -5, 1, 1, -5, -1.0f, false),
                "mirrored world bone CW-effective face must be culled");
        assertFalse(ModelRendererBridge.isBackfaceCulled(
                1, -1, -5, -1, -1, -5, -1, 1, -5, -1.0f, false),
                "mirrored world bone CCW-effective face must be kept");

        // Orthographic preview (isPreview = true), non-mirrored (detSign = +1):
        assertFalse(ModelRendererBridge.isBackfaceCulled(
                0, 0, 0, 1, 0, 0, 1, 1, 0, 1.0f, true),
                "preview outward CCW face must be kept");
        assertTrue(ModelRendererBridge.isBackfaceCulled(
                1, 0, 0, 0, 0, 0, 0, 1, 0, 1.0f, true),
                "preview inverted-hull CW outer face must be culled");

        // Orthographic mirrored preview (e.g. scale(s, s, -s), detSign = -1):
        // The nearer face after -Z flip has CW winding in view space (cz < 0), so detSign * cz > 0 -> kept.
        assertFalse(ModelRendererBridge.isBackfaceCulled(
                1, 0, 0, 0, 0, 0, 0, 1, 0, -1.0f, true),
                "mirrored preview true front face must be kept");
        assertTrue(ModelRendererBridge.isBackfaceCulled(
                0, 0, 0, 1, 0, 0, 1, 1, 0, -1.0f, true),
                "mirrored preview inverted-hull outer face must be culled");
    }
}
