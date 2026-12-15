package com.micaftic.morpher.core.gpu;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.UniformType;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.util.spvc.SpvcReflectedResource;
import org.lwjgl.util.shaderc.Shaderc;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class Blaze3DBoneTexelStorageTest {
    @Test
    void compilesSharedTexelVertexShaderAndCrossCompilesItForOpenGl() throws Exception {
        String source = expand("assets/sparkle_morpher/shaders/core/blaze3d_bone_skin_texel.vsh");
        assertTrue(source.contains("uniform samplerBuffer SpmBoneStorage;"));
        assertTrue(source.contains("layout(push_constant)"));
        assertTrue(source.contains("int bone = int(BoneId) - bonePage.pageBase;"));
        assertFalse(source.contains("std430"));
        assertFalse(source.contains("SpmBoneStorage {"), "texel channel must not declare an SSBO block");
        ByteBuffer vulkanSpirv = compileVertex(source);
        compileOpenGl(vulkanSpirv.duplicate());
    }

    @Test
    void compilesAllProductionFragmentStagesWithTheSharedTexelVertexLayout() throws Exception {
        String[] files = {"blaze3d_bone_skin.fsh", "blaze3d_bone_outline.fsh",
                "blaze3d_bone_skin_translucent.fsh", "blaze3d_bone_skin_translucent.fsh",
                "blaze3d_bone_skin_translucent.fsh", "blaze3d_bone_skin_translucent.fsh"};
        String[][] defines = {{}, {}, {}, {"OIT", "OIT_ALPHA_ONLY", "OIT_DEPTH_BOUNDS"},
                {"OIT", "OIT_ALPHA_ONLY", "OIT_TRANSMITTANCE"}, {"OIT", "OIT_ACCUMULATE"}};
        for (int i = 0; i < files.length; i++) {
            long compiler = Shaderc.shaderc_compiler_initialize();
            long options = Shaderc.shaderc_compile_options_initialize();
            long result = 0;
            try {
                Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_vulkan,
                        Shaderc.shaderc_env_version_vulkan_1_2);
                Shaderc.shaderc_compile_options_set_auto_bind_uniforms(options, true);
                Shaderc.shaderc_compile_options_add_macro_definition(options, "OIT_WAVELET_RANK", "2");
                Shaderc.shaderc_compile_options_add_macro_definition(options, "OIT_COEFF_COUNT",
                        Integer.toString(net.minecraft.client.renderer.LevelRenderer.OIT_COEFFICIENT_COUNT));
                Shaderc.shaderc_compile_options_add_macro_definition(options, "OIT_COEFF_ATTACHMENT_COUNT",
                        Integer.toString(net.minecraft.client.renderer.LevelRenderer.OIT_TRANSMITTANCE_TARGET_COUNT));
                for (String define : defines[i]) {
                    Shaderc.shaderc_compile_options_add_macro_definition(options, define, "");
                }
                result = Shaderc.shaderc_compile_into_spv(compiler,
                        expand("assets/sparkle_morpher/shaders/core/" + files[i]),
                        Shaderc.shaderc_glsl_fragment_shader, files[i], "main", options);
                assertEquals(Shaderc.shaderc_compilation_status_success,
                        Shaderc.shaderc_result_get_compilation_status(result),
                        files[i] + " stage=" + i + ": " + Shaderc.shaderc_result_get_error_message(result));
            } finally {
                if (result != 0) Shaderc.shaderc_result_release(result);
                Shaderc.shaderc_compile_options_release(options);
                Shaderc.shaderc_compiler_release(compiler);
            }
        }
    }

    @Test
    void boneChannelUsesOnlyOfficialTexelBufferTypesAndUsage() {
        assertEquals("SpmBoneStorage", Blaze3DBoneStorage.NAME);
        int usage = Blaze3DBoneStorage.bufferUsage();
        assertEquals(UniformType.TEXEL_BUFFER, Blaze3DBoneStorage.DESCRIPTOR_TYPE);
        assertEquals(com.mojang.renderpearl.api.GpuFormat.RGBA32_FLOAT, Blaze3DBoneStorage.FORMAT);
        assertEquals(GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_COPY_DST, usage);
        assertTrue((usage & GpuBuffer.USAGE_UNIFORM) == 0, "no uniform-buffer usage carrier");
        assertEquals(List.of("COMBINED_IMAGE_SAMPLER", "UNIFORM_BUFFER", "TEXEL_BUFFER"),
                Arrays.stream(UniformType.values()).map(Enum::name).toList(), "no storage channel in the 26.3 API");
        assertTrue(Blaze3DBoneStorage.supports(UniformType.TEXEL_BUFFER, com.mojang.renderpearl.api.GpuFormat.RGBA32_FLOAT, usage));
        assertFalse(Blaze3DBoneStorage.supports(UniformType.UNIFORM_BUFFER, com.mojang.renderpearl.api.GpuFormat.RGBA32_FLOAT, usage));
        assertFalse(Blaze3DBoneStorage.supports(UniformType.TEXEL_BUFFER, com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM, usage));
        assertFalse(Blaze3DBoneStorage.supports(UniformType.TEXEL_BUFFER, com.mojang.renderpearl.api.GpuFormat.RGBA32_FLOAT, usage | 0x400));
        var report = com.micaftic.morpher.core.render.Blaze3D26_2Capability.report();
        assertTrue(com.micaftic.morpher.core.gpu.Blaze3DRenderPath.hasStableGraphicsApi(report));
        for (var missing : List.of(
                new com.micaftic.morpher.core.render.Blaze3D26_2Capability.Report(false, true, true, true, true, false, false, false, true, true, true),
                new com.micaftic.morpher.core.render.Blaze3D26_2Capability.Report(true, false, true, true, true, false, false, false, true, true, true),
                new com.micaftic.morpher.core.render.Blaze3D26_2Capability.Report(true, true, true, true, false, false, false, false, true, true, true))) {
            assertFalse(com.micaftic.morpher.core.gpu.Blaze3DRenderPath.hasStableGraphicsApi(missing));
        }
    }

    @Test
    void ssboReflectionMixinsAndOldVertexShaderStayDeleted() throws IOException {
        Path root = repoRoot();
        for (String removed : List.of(
                "common/src/main/java/com/micaftic/morpher/mixin/client/VulkanStorageReflectionMixin.java",
                "common/src/main/java/com/micaftic/morpher/mixin/client/VulkanStorageLayoutMixin.java",
                "common/src/main/java/com/micaftic/morpher/mixin/client/VulkanStorageDescriptorMixin.java",
                "common/src/main/java/com/micaftic/morpher/mixin/client/VulkanStorageUsageMixin.java",
                "common/src/main/java/com/micaftic/morpher/core/gpu/VulkanBoneStorage.java",
                "common/src/main/resources/assets/sparkle_morpher/shaders/core/blaze3d_bone_skin.vsh")) {
            assertFalse(Files.exists(root.resolve(removed)), "SSBO path must stay deleted: " + removed);
        }
        for (String json : List.of("fabric/src/main/resources/sparkle_morpher.mixins.json",
                "neoforge/src/main/resources/sparkle_morpher.mixins.json")) {
            String text = Files.readString(root.resolve(json));
            assertFalse(text.contains("VulkanStorage"), json + " must not register SSBO mixins");
        }
    }

    @Test
    void rollbackSwitchDefaultsToTexelAndAcceptsExplicitLegacy() {
        String prior = System.getProperty(Blaze3DBoneStorageMode.PROPERTY);
        try {
            System.clearProperty(Blaze3DBoneStorageMode.PROPERTY);
            assertEquals(Blaze3DBoneStorageMode.Mode.TEXEL, Blaze3DBoneStorageMode.current());
            assertTrue(Blaze3DBoneStorageMode.isTexelEnabled());
            for (String value : List.of("texel", "unknown", "false", "")) {
                System.setProperty(Blaze3DBoneStorageMode.PROPERTY, value);
                assertEquals(Blaze3DBoneStorageMode.Mode.TEXEL, Blaze3DBoneStorageMode.current(), value);
                assertTrue(Blaze3DBoneStorageMode.isTexelEnabled(), value);
            }
            for (String value : List.of("legacy", " LEGACY ", "Legacy\t")) {
                System.setProperty(Blaze3DBoneStorageMode.PROPERTY, value);
                assertEquals(Blaze3DBoneStorageMode.Mode.LEGACY, Blaze3DBoneStorageMode.current(), value);
                assertFalse(Blaze3DBoneStorageMode.isTexelEnabled(), value);
                assertEquals(2, Blaze3DBonePages.pageCount(8_000),
                        "the rollback mode never affects page geometry/tier selection");
            }
            System.clearProperty(Blaze3DBoneStorageMode.PROPERTY);
            assertEquals(Blaze3DBoneStorageMode.Mode.TEXEL, Blaze3DBoneStorageMode.current());
        } finally {
            if (prior == null) System.clearProperty(Blaze3DBoneStorageMode.PROPERTY);
            else System.setProperty(Blaze3DBoneStorageMode.PROPERTY, prior);
        }
    }

    @Test
    void reservationCountsOnlyAcceptedPageBindsAndCompletedPasses() {
        for (int bones : List.of(1, 7_281, 8_000, 16_384, 32_768)) {
            int pages = Blaze3DBonePages.pageCount(bones);
            Blaze3DBoneTelemetry.DrawLedger ledger = new Blaze3DBoneTelemetry.DrawLedger(bones);
            int bound = -1;
            for (int pass = 0; pass < 2; pass++) {
                for (int page = 0; page < pages; page++) {
                    if (page == 0) ledger.beginPass();
                    var command = new Blaze3DDrawPlan.DrawCommand(page, Blaze3DBonePages.pageBase(page),
                            6 * Blaze3DBonePages.pageBase(page), 6);
                    Blaze3DDrawPlan.DrawCommand pending = new Blaze3DDrawPlan.DrawCommand(page, command.pageBase(), 123, 0);
                    int drawsBefore = ledger.finish().drawCalls();
                    Blaze3DDrawPlan.PageDrawSink sink = new Blaze3DDrawPlan.PageDrawSink() {
                        @Override public int bindPage(int page, int pageBase) { return ledger.bind(page, pageBase); }
                        @Override public void drawIndexed(int firstIndex, int indexCount) { ledger.draw(firstIndex, indexCount); }
                    };
                    Blaze3DDrawPlan.submit(pending, bound, sink);
                    assertEquals(drawsBefore, ledger.finish().drawCalls(), "empty range must not draw");
                    Blaze3DDrawPlan.submit(command, bound, sink);
                    bound = command.page();
                }
            }
            var submission = ledger.finish().gpuSubmission(bones);
            assertNotNull(submission);
            assertEquals(bones, submission.boneCount());
            assertEquals(pages, submission.texelPages());
            assertEquals((long) bones * 144, submission.texelBufferBytes());
            assertEquals(0, submission.cpuSkinFallbacks());
            assertEquals(2 * pages, ledger.finish().drawCalls());
        }
        Blaze3DBoneTelemetry.DrawLedger missingPage = new Blaze3DBoneTelemetry.DrawLedger(8_000);
        missingPage.bind(0, 0);
        missingPage.beginPass();
        assertNull(missingPage.finish().gpuSubmission(8_000), "no draw means no completed pass");
        missingPage.draw(0, 6);
        assertNull(missingPage.finish().gpuSubmission(8_000));
        missingPage.bind(1, 7_281);
        assertNotNull(missingPage.finish().gpuSubmission(8_000), "telemetry is taken only after all passes");
        Blaze3DBoneTelemetry.resetForTests();
        Blaze3DBoneTelemetry.recordGpuSubmission(missingPage.finish().gpuSubmission(8_000));
        Blaze3DBoneTelemetry.recordCpuFallback(8_000);
        var total = Blaze3DBoneTelemetry.snapshot();
        assertEquals(2, total.submissions());
        assertEquals(2, total.texelPages());
        assertEquals(8_000L * 144, total.texelBufferBytes());
        assertEquals(1, total.cpuSkinFallbacks(), "each rejected submission has one fallback count");
    }

    private static ByteBuffer compileVertex(String source) {
        long compiler = Shaderc.shaderc_compiler_initialize();
        long options = Shaderc.shaderc_compile_options_initialize();
        long result = 0;
        try {
            // RenderPearl's GL backend compiles the same GLSL source to Vulkan SPIR-V (as
            // GlslCompiler does) and then cross-compiles SPIR-V to GLSL 330 via SPIRV-Cross.
            Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_vulkan,
                    Shaderc.shaderc_env_version_vulkan_1_2);
            Shaderc.shaderc_compile_options_set_auto_bind_uniforms(options, true);
            Shaderc.shaderc_compile_options_set_auto_map_locations(options, true);
            result = Shaderc.shaderc_compile_into_spv(compiler, source, Shaderc.shaderc_glsl_vertex_shader,
                    "sparkle_morpher:blaze3d_bone_skin_texel.vsh", "main", options);
            assertEquals(Shaderc.shaderc_compilation_status_success,
                    Shaderc.shaderc_result_get_compilation_status(result),
                    "vulkan: " + Shaderc.shaderc_result_get_error_message(result));
            ByteBuffer spirv = Shaderc.shaderc_result_get_bytes(result);
            assertTrue(spirv.remaining() >= Integer.BYTES, "SPIR-V must be non-empty");
            ByteBuffer copy = ByteBuffer.allocateDirect(spirv.remaining()).order(ByteOrder.nativeOrder());
            copy.put(spirv.duplicate()).flip();
            return copy;
        } finally {
            if (result != 0) Shaderc.shaderc_result_release(result);
            Shaderc.shaderc_compile_options_release(options);
            Shaderc.shaderc_compiler_release(compiler);
        }
    }

    private static void compileOpenGl(ByteBuffer spirv) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var pointer = stack.callocPointer(1);
            assertSuccess(Spvc.spvc_context_create(pointer));
            long context = pointer.get(0);
            try {
                var words = spirv.asIntBuffer();
                assertSuccess(Spvc.spvc_context_parse_spirv(context, words, words.remaining(), pointer));
                long ir = pointer.get(0);
                assertSuccess(Spvc.spvc_context_create_compiler(context, Spvc.SPVC_BACKEND_GLSL, ir,
                        Spvc.SPVC_CAPTURE_MODE_TAKE_OWNERSHIP, pointer));
                long compiler = pointer.get(0);
                assertSuccess(Spvc.spvc_compiler_create_compiler_options(compiler, pointer));
                long options = pointer.get(0);
                Spvc.spvc_compiler_options_set_uint(options, Spvc.SPVC_COMPILER_OPTION_GLSL_VERSION, 330);
                Spvc.spvc_compiler_options_set_bool(options, Spvc.SPVC_COMPILER_OPTION_GLSL_ES, false);
                assertSuccess(Spvc.spvc_compiler_install_compiler_options(compiler, options));
                // RenderPearl's GlPipelineRecompiler renames the reflected push-constant block to
                // _push_constants before SPIRV-Cross emits GLSL; GlProgram binds it by that name.
                assertSuccess(Spvc.spvc_compiler_create_shader_resources(compiler, pointer));
                long resources = pointer.get(0);
                var count = stack.callocPointer(1);
                assertSuccess(Spvc.spvc_resources_get_resource_list_for_type(resources,
                        Spvc.SPVC_RESOURCE_TYPE_PUSH_CONSTANT, pointer, count));
                var pushConstants = SpvcReflectedResource.create(pointer.get(0),
                        Math.toIntExact(count.get(0)));
                assertTrue(pushConstants.remaining() == 1, "shader must expose exactly one push_constant block");
                Spvc.spvc_compiler_set_name(compiler, pushConstants.get(0).base_type_id(), "_push_constants");
                Spvc.spvc_compiler_set_entry_point(compiler, "main", 0);
                assertSuccess(Spvc.spvc_compiler_compile(compiler, pointer));
                long address = pointer.get(0);
                assertTrue(address != 0L, "OpenGL GLSL output must be present");
                String glsl = MemoryUtil.memASCII(address);
                assertTrue(glsl.contains("_push_constants"), "push constants must lower to GL _push_constants:\n" + glsl);
                assertTrue(glsl.contains("samplerBuffer") || glsl.contains("texelFetch"),
                        "OpenGL output must retain the texel-buffer read:\n" + glsl);
            } finally {
                Spvc.spvc_context_destroy(context);
            }
        }
    }

    private static void assertSuccess(int result) {
        assertEquals(Spvc.SPVC_SUCCESS, result, "SPIRV-Cross call failed: " + result);
    }

    private static String expand(String path) throws IOException {
        String text;
        try (var input = Blaze3DBoneTexelStorageTest.class.getClassLoader().getResourceAsStream(path)) {
            if (input == null) throw new IOException("Missing shader resource: " + path);
            text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        var matcher = Pattern.compile("(?m)^\\s*#(?:moj_import|include)\\s+<([^>]+)>.*$").matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            String[] id = name.contains(":") ? name.split(":", 2) : new String[]{"minecraft", name};
            matcher.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(
                    expand("assets/" + id[0] + "/shaders/include/" + id[1])
                            .replaceAll("(?m)^\\s*#version[^\\r\\n]*", "")));
        }
        return matcher.appendTail(out).toString();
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
}
