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
    void rawGlShadersAndRendererFlipFrontFaceInsteadOfDisablingCulling() throws IOException {
        Path root = resolveRepoRoot();
        String vsh = Files.readString(root.resolve("common/src/main/resources/bone_skin.vsh"));
        String fsh = Files.readString(root.resolve("common/src/main/resources/bone_skin.fsh"));
        String shader = Files.readString(root.resolve(
                "common/src/main/java/com/micaftic/morpher/core/gpu/BoneSkinShader.java"));
        String path = Files.readString(root.resolve(
                "common/src/main/java/com/micaftic/morpher/core/gpu/GpuRenderPath.java"));

        assertTrue(vsh.contains("uniform float u_viewSign;"), "vertex shader must declare u_viewSign");
        assertTrue(vsh.contains("v_facingSign = viewSign *"), "vertex shader must combine viewSign and bone determinant");
        assertFalse(fsh.contains("bool doCull = v_facingSign >= 0.0;"),
                "fragment shader must not disable culling on mirrored transforms");
        assertTrue(fsh.contains("bool isFront = (v_facingSign < 0.0) ? !gl_FrontFacing : gl_FrontFacing;"),
                "fragment shader must flip gl_FrontFacing when v_facingSign is negative");
        assertTrue(fsh.contains("if (u_alphaMode != 2 && v_cullable > 0.5 && !isFront)"),
                "fragment shader must cull based on flipped isFront");
        assertTrue(shader.contains("\"u_viewSign\""), "BoneSkinShader must look up u_viewSign uniform");
        assertTrue(path.contains("projMat.m00() * projMat.m11()"),
                "GpuRenderPath must include projection XY handedness in u_viewSign");
        assertTrue(path.contains("mvMat.determinant3x3()"),
                "GpuRenderPath must include model-view determinant in u_viewSign");
    }

    @Test
    void cpuBridgeCullingMatchesPerspectiveWorldAndMirroredOrthographicPreviews() {
        assertFalse(ModelRendererBridge.isBackfaceCulled(
                -1, -1, -5, 1, -1, -5, 1, 1, -5, 1.0f, false),
                "world outward CCW face must not be culled");
        assertTrue(ModelRendererBridge.isBackfaceCulled(
                1, -1, -5, -1, -1, -5, -1, 1, -5, 1.0f, false),
                "world inverted-hull CW outer face must be culled");

        assertTrue(ModelRendererBridge.isBackfaceCulled(
                -1, -1, -5, 1, -1, -5, 1, 1, -5, -1.0f, false),
                "mirrored world bone CW-effective face must be culled");
        assertFalse(ModelRendererBridge.isBackfaceCulled(
                1, -1, -5, -1, -1, -5, -1, 1, -5, -1.0f, false),
                "mirrored world bone CCW-effective face must be kept");

        assertFalse(ModelRendererBridge.isBackfaceCulled(
                0, 0, 0, 1, 0, 0, 1, 1, 0, 1.0f, true),
                "preview outward CCW face must be kept");
        assertTrue(ModelRendererBridge.isBackfaceCulled(
                1, 0, 0, 0, 0, 0, 0, 1, 0, 1.0f, true),
                "preview inverted-hull CW outer face must be culled");

        assertFalse(ModelRendererBridge.isBackfaceCulled(
                1, 0, 0, 0, 0, 0, 0, 1, 0, -1.0f, true),
                "mirrored preview true front face must be kept");
        assertTrue(ModelRendererBridge.isBackfaceCulled(
                0, 0, 0, 1, 0, 0, 1, 1, 0, -1.0f, true),
                "mirrored preview inverted-hull outer face must be culled");
    }
}
