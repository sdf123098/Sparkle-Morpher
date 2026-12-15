package com.micaftic.morpher.core.gpu;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-12-14：raw OpenGL 模型直绘路径整体移除，GPU 蒙皮只剩 Blaze3D。
 * 这里钉住删除结果，防止某次同步把 GpuRenderPath / bone_skin.* 再带回来。
 */
class RawGlModelPathRemovedContractTest {

    private static final String MAIN = "common/src/main/";
    private static final String GPU = MAIN + "java/com/micaftic/morpher/core/gpu/";

    @Test
    void rawGlModelPathFilesStayRemoved() throws IOException {
        Path root = repoRoot();
        for (String removed : new String[]{
                GPU + "GpuRenderPath.java",
                GPU + "BoneSkinShader.java",
                GPU + "GpuMesh.java",
                GPU + "GpuMeshBuilder.java",
                GPU + "GpuMeshData.java",
                GPU + "GpuMeshRegistry.java",
                GPU + "OpenGlGpuRenderBackend.java",
                GPU + "OpenGlModelFeatureRenderer.java",
                "fabric/src/main/java/com/micaftic/morpher/core/gpu/GpuCapability.java",
                "neoforge/src/main/java/com/micaftic/morpher/core/gpu/GpuCapability.java",
                "fabric/src/main/java/com/micaftic/morpher/core/gpu/GpuMeshDataBuilder.java",
                "neoforge/src/main/java/com/micaftic/morpher/core/gpu/GpuMeshDataBuilder.java",
                "fabric/src/main/resources/bone_skin.vsh",
                "fabric/src/main/resources/bone_skin.fsh",
                "neoforge/src/main/resources/bone_skin.vsh",
                "neoforge/src/main/resources/bone_skin.fsh"}) {
            assertFalse(Files.exists(root.resolve(removed)), "raw OpenGL 模型直绘已移除: " + removed);
        }
    }

    @Test
    void backendDecisionHasNoRawGlBranch() throws IOException {
        String source = read(MAIN + "java/com/micaftic/morpher/core/render/RenderBackendDecision.java");
        assertTrue(source.contains("Blaze3DRenderPath.isEnabled()"), "决策里必须有 Blaze3D 分支");
        assertFalse(source.contains("GpuCapability"), "raw GL 能力探测已删除");
        assertFalse(source.contains("isOpenGlLegacyGpuRendererEnabled"), "raw GL 闸门已删除");
        assertFalse(source.contains("Backend.GPU"), "Backend 枚举不再有 raw GPU 值");
    }

    @Test
    void gpuBackendIsBlaze3DOnly() throws IOException {
        String source = read(GPU + "Blaze3DGpuRenderBackend.java");
        assertTrue(source.contains("Blaze3DRenderPath.tryRender"), "GPU 后端必须是 Blaze3D");
        assertFalse(source.contains("GpuRenderPath"), "raw GL 直绘已移除");
        String registry = read(MAIN + "java/com/micaftic/morpher/client/render/RenderBackends.java");
        assertFalse(registry.contains("OpenGlGpuRenderBackend"), "后端注册表只剩 Blaze3D");
    }

    private static Path repoRoot() throws IOException {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null) {
            if (Files.isDirectory(directory.resolve("common/src/main/java"))) {
                return directory;
            }
            directory = directory.getParent();
        }
        throw new IOException("Cannot locate repository root");
    }

    private static String read(String repoRelative) throws IOException {
        Path root = repoRoot();
        return Files.readString(root.resolve(repoRelative));
    }
}
