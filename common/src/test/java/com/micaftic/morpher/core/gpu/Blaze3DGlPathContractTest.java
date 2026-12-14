package com.micaftic.morpher.core.gpu;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 26.1.2 的 Blaze3D/OpenGL 路径契约。
 *
 * <p>这一代没有 26.2/26.3 的 {@code FeatureRenderer} 扩展点，所以挂点、骨骼通道与 opt-in 开关
 * 都是手写的；任何一处被"顺手"改回去，GL 就会静默回落 CPU 蒙皮且没有日志。这里把关键不变量钉住。</p>
 */
class Blaze3DGlPathContractTest {

    private static final String MAIN = "common/src/main/";
    private static final String GPU = MAIN + "java/com/micaftic/morpher/core/gpu/";

    @Test
    void blaze3DPathIsTheDefaultAndNotVulkanGated() throws IOException {
        String source = read(GPU + "Blaze3DRenderPath.java");
        // 2026-12-14 第二轮：raw OpenGL 直绘整体移除后，Blaze3D 成为 26.1.2 唯一的 GPU 路径，
        // 因此默认启用；只保留 -Dsm.blaze3d.gl=false 作为排查用的逃生开关。
        assertTrue(source.contains("equalsIgnoreCase(\"false\")"),
                "默认必须是启用，只有显式 -Dsm.blaze3d.gl=false 才关闭");
        assertFalse(source.contains("Boolean.getBoolean(ENABLE_PROPERTY)"),
                "不能再回到「未设置就关闭」的 opt-in 语义");
        assertTrue(source.contains("SmGraphicsBackend.OPENGL"),
                "路径应只在该后端上启用");
        assertFalse(source.contains("SmGraphicsBackend.VULKAN"),
                "26.1.2 没有 Vulkan 后端，不该出现 Vulkan 判定");
    }

    @Test
    void rawOpenGlPathIsGone() throws IOException {
        Path root = repoRoot();
        for (String removed : new String[]{
                "common/src/main/java/com/micaftic/morpher/core/gpu/GpuRenderPath.java",
                "common/src/main/java/com/micaftic/morpher/core/gpu/BoneSkinShader.java",
                "common/src/main/java/com/micaftic/morpher/core/gpu/GpuMesh.java",
                "common/src/main/java/com/micaftic/morpher/core/gpu/GpuMeshRegistry.java",
                "common/src/main/java/com/micaftic/morpher/core/gpu/GpuCapability.java",
                "fabric/src/main/java/com/micaftic/morpher/core/gpu/GpuMeshBuilder.java",
                "neoforge/src/main/java/com/micaftic/morpher/core/gpu/GpuMeshBuilder.java",
                "fabric/src/main/resources/bone_skin.vsh",
                "fabric/src/main/resources/bone_skin.fsh",
                "neoforge/src/main/resources/bone_skin.vsh",
                "neoforge/src/main/resources/bone_skin.fsh"}) {
            assertFalse(Files.exists(root.resolve(removed)), "raw OpenGL 直绘已移除: " + removed);
        }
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

    @Test
    void backendDecisionHasNoRawGlBranchAnyMore() throws IOException {
        String source = read(MAIN + "java/com/micaftic/morpher/core/render/RenderBackendDecision.java");
        assertTrue(source.contains("Blaze3DRenderPath.isEnabled()"), "决策里必须有 Blaze3D 分支");
        assertFalse(source.contains("isRawOpenGlAllowed()"),
                "raw GL 闸门已随直绘路径一起移除");
        assertFalse(source.contains("GpuCapability"),
                "raw GL 能力探测已删除");
    }

    @Test
    void gpuBackendIsBlaze3DOnly() throws IOException {
        String source = read(GPU + "Blaze3DGpuRenderBackend.java");
        assertTrue(source.contains("Blaze3DRenderPath.trySubmit"), "GPU 后端必须是 Blaze3D");
        assertFalse(source.contains("GpuRenderPath.tryRender"), "raw GL 直绘已移除（注释里提名字不算）");
    }

    @Test
    void glowFlagIsWrittenToBothTailSlots() throws IOException {
        String source = read(GPU + "SpmCoreBoneMatrixWriter.java");
        assertTrue(source.contains("out.putFloat(tailPos + 8"),
                "26.2/26.3 的 blaze3d 着色器从尾 vec4 读 glow");
        assertTrue(source.contains("out.putFloat(tailPos + 12"),
                "26.1.2 的 raw bone_skin.vsh 读 pad1（尾第 4 分量），两个位置都要写");
    }

    @Test
    void texelVertexShaderReconstructsFloatsFromBytes() throws IOException {
        String source = read(MAIN + "resources/assets/sparkle_morpher/shaders/core/blaze3d_bone_skin_texel.vsh");
        assertTrue(source.contains("uniform samplerBuffer SpmBoneStorage"),
                "26.1.2 的 GL 后端只支持 uniform texel buffer（没有 SSBO 绑定类型）");
        assertTrue(source.contains("uintBitsToFloat"),
                "TextureFormat 只有 RGBA8/RED8/RED8I，float 必须从字节重建");
        assertTrue(source.contains("bone * 9"),
                "骨骼记录布局必须与 26.2/26.3 相同：每骨 9 个 vec4");
    }

    @Test
    void pipelineDeclaresTexelBufferWithRgba8And32ByteVertices() throws IOException {
        String source = read(GPU + "Blaze3DBoneSkinPipeline.java");
        assertTrue(source.contains("UniformType.TEXEL_BUFFER"), "骨骼通道必须是 texel buffer");
        assertTrue(source.contains("TextureFormat.RGBA8"),
                "26.1.2 的 TextureFormat 只有 RGBA8/RED8/RED8I/DEPTH32，用 RGBA8 承载 float 字节");
        assertTrue(source.contains("VertexFormatElement.register(7")
                        && source.contains("VertexFormatElement.register(8")
                        && source.contains("VertexFormatElement.register(9"),
                "BoneId/Cullable/Normal 需要自定义元素（26.1.2 只内置 7 个 id）");
        assertTrue(source.contains("VertexFormatElement.Type.UINT"),
                "BoneId 必须是未归一化整型：GL 才会走 glVertexAttribIFormat");
    }

    @Test
    void featureDispatcherFlushesBothPhases() throws IOException {
        String source = read(MAIN + "java/com/micaftic/morpher/mixin/client/FeatureRenderDispatcherMixin.java");
        assertTrue(source.contains("renderSolidFeatures"), "solid 阶段末尾要 flush opaque 队列");
        assertTrue(source.contains("renderTranslucentFeatures"), "translucent 阶段末尾要 flush 半透明队列");
    }

    @Test
    void drawIndexedUsesThe2612ArgumentOrder() throws IOException {
        String source = read(GPU + "Blaze3DRenderPath.java");
        // 26.1.2: (baseVertex, firstIndex, indexCount, instanceCount)
        // 26.2/26.3: (indexCount, instanceCount, firstIndex, baseVertex[, baseInstance])
        // 顺序写反时 instanceCount=0，GL 一个实例都不画：实机症状是「模型全部不渲染且无任何日志」。
        assertTrue(source.contains("pass.drawIndexed(0, firstIndex, count, 1)"),
                "26.1.2 的 drawIndexed 必须是 (baseVertex, firstIndex, indexCount, instanceCount)");
        assertFalse(source.contains("pass.drawIndexed(count, 1, firstIndex"),
                "不要套用 26.2/26.3 的参数顺序");
    }

    @Test
    void zeroAreaScissorIsTreatedAsDisabled() throws IOException {
        String source = read(GPU + "Blaze3DRenderPath.java");
        assertTrue(source.contains("scissorWidth > 0 && scissorHeight > 0"),
                "零面积 scissor 会把所有片段裁掉，必须当关闭处理");
    }

    @Test
    void translucentTwoPassStartsWithTheCutoutPipeline() throws IOException {
        String source = read(GPU + "Blaze3DRenderPath.java");
        // 两遍的三个判据必须互补：
        //   cutout  : discard a < 0.99
        //   blended : discard a >= 0.99 / a < 0.004
        // 第一遍若沿用半透明管线，a = 1.0 的纹素全被 discard —— 内置 default 模型 99.8% 的纹素是
        // a=0 或 a=255，实体就会整片消失（2026-12-14 实机就是这个症状）。
        assertTrue(source.contains("drawPass(pass, Blaze3DBoneSkinPipeline.PIPELINE, false)"),
                "半透明模型的第一遍必须切到 cutout 管线");
        assertTrue(source.contains("drawPass(pass, Blaze3DBoneSkinPipeline.TRANSLUCENT_PIPELINE, true)"),
                "第二遍才用半透明管线，且只画带半透明纹素的索引段");
    }

    private static String read(String repoRelative) throws IOException {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null) {
            Path candidate = directory.resolve(repoRelative);
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate);
            }
            directory = directory.getParent();
        }
        throw new IOException("Cannot locate " + repoRelative);
    }
}
