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
        assertTrue(vsh.contains("// @spm-include spm_handedness.glsl"), "vertex shader must include shared spm_handedness.glsl rule");
        assertTrue(vsh.contains("spm_facing_sign(u_viewSign, 1.0, determinant(mat3(b.transform)))"),
                "vertex shader must combine viewSign and bone determinant via spm_facing_sign");
        assertFalse(fsh.contains("bool doCull = v_facingSign >= 0.0;"),
                "fragment shader must not disable culling on mirrored transforms");
        assertTrue(fsh.contains("// @spm-include spm_culling.glsl"), "fragment shader must include shared spm_culling.glsl rule");
        assertTrue(fsh.contains("spm_should_discard_backface(v_cullable > 0.5, gl_FrontFacing, v_facingSign)"),
                "fragment shader must cull via spm_should_discard_backface");
        assertTrue(shader.contains("\"u_viewSign\""), "BoneSkinShader must look up u_viewSign uniform");
        assertTrue(path.contains("WindingAndHandedness.viewSign("),
                "GpuRenderPath must compute u_viewSign via WindingAndHandedness.viewSign");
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
