package com.micaftic.morpher.core.gpu;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 26.1.2 Blaze3D 管线的**静态初始化**契约。
 *
 * <p>26.3 那轮实机崩在 {@code Blaze3DBoneSkinPipeline.<clinit>}（OIT 管线 id 里带了冒号），
 * 一个静态初始化异常会让整个类之后每次使用都变成 {@code NoClassDefFoundError}，
 * 而 {@code prepare} 每帧都调用它 —— 症状是「GL Blaze3D 一次都没画过」，却只有一条日志。
 * 这一代同样有静态初始化（自定义顶点元素注册 + 6 条管线），所以把「类能初始化 + 结构对」钉成测试。</p>
 */
class Blaze3DBoneSkinPipelineInitTest {

    @Test
    void classInitializesAndExposesExpectedPipelines() {
        // 触碰类即触发 <clinit>：自定义 VertexFormatElement.register + 三条管线 + 顶点格式。
        assertNotNull(Blaze3DBoneSkinPipeline.PIPELINE, "opaque 管线必须构建成功");
        assertNotNull(Blaze3DBoneSkinPipeline.TRANSLUCENT_PIPELINE, "translucent 管线必须构建成功");
        assertNotNull(Blaze3DBoneSkinPipeline.OUTLINE_PIPELINE, "outline 管线必须构建成功");
        assertNotNull(Blaze3DBoneSkinPipeline.VERTEX_FORMAT, "顶点格式必须构建成功");
    }

    @Test
    void vertexFormatIsTheShared32ByteLayout() {
        VertexFormat format = Blaze3DBoneSkinPipeline.VERTEX_FORMAT;
        assertEquals(5, format.getElements().size(), "Position/UV0/Normal/BoneId/Cullable 五个元素");
        assertEquals(32, format.getVertexSize(), "与 26.2/26.3 共用的 32 字节顶点步长");
        assertEquals(List.of("Position", "UV0", "Normal", "BoneId", "Cullable"),
                format.getElementAttributeNames(),
                "属性名顺序决定 GL 的 glBindAttribLocation 槽位，着色器里 in 变量名必须一一对应");
    }

    @Test
    void everyPipelineDeclaresTheTexelBoneChannel() {
        assertTexelChannel(Blaze3DBoneSkinPipeline.PIPELINE);
        assertTexelChannel(Blaze3DBoneSkinPipeline.TRANSLUCENT_PIPELINE);
        assertTexelChannel(Blaze3DBoneSkinPipeline.OUTLINE_PIPELINE);
    }

    private static void assertTexelChannel(RenderPipeline pipeline) {
        RenderPipeline.UniformDescription bones = pipeline.getUniforms().stream()
                .filter(u -> Blaze3DBoneStorage.NAME.equals(u.name()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("管线缺少 " + Blaze3DBoneStorage.NAME + " uniform"));
        assertEquals(UniformType.TEXEL_BUFFER, bones.type(), "骨骼通道必须是 uniform texel buffer");
        assertEquals(TextureFormat.RGBA8, bones.textureFormat(),
                "26.1.2 只有 RGBA8/RED8/RED8I/DEPTH32，骨骼 float 以字节承载");
        assertTrue(pipeline.getUniforms().stream().anyMatch(u -> "DynamicTransforms".equals(u.name())
                        || (u.type() == UniformType.UNIFORM_BUFFER)),
                "必须声明默认 UBO（Projection/Fog/DynamicTransforms/Lighting），供 bindDefaultUniforms 填充");
        assertEquals(3, pipeline.getSamplers().size(), "Sampler0/1/2");
    }
}
