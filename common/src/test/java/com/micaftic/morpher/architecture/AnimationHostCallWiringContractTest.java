package com.micaftic.morpher.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 莉奈娅「解码成功但停在绑定姿态」四条修复的接线契约测试。
 *
 * <p>行为测试（{@code HostAnimationBindingFixesTest}）证明每条语义都对；这里只钉住「修复真的接在
 * 生产路径上」，因为这三处接线一旦被删掉，编译与既有测试都仍然全绿：
 * {@code resolveCall} 的分派、装配期预扫描的调用点、以及重试上限。</p>
 */
class AnimationHostCallWiringContractTest {

    @Test
    void resolveCallDispatchesNamespacedPhysicsQueries() throws IOException {
        String bindings = RepoSourceLookup.readSource("com/micaftic/morpher/client/core/HostMolangBindings.java");
        assertTrue(bindings.contains("case \"query.mod.ysm.first_order\" ->"),
                "query.mod.ysm.first_order must be bound in resolveCall; 莉奈娅 reaches the same filter "
                        + "through the Bedrock namespace spelling and a miss silently pins the eye bones at zero");
        assertTrue(bindings.contains("case \"query.mod.ysm.second_order\" ->"),
                "query.mod.ysm.second_order must be bound in resolveCall");
        assertTrue(bindings.contains("manager.sampleSecond(") && bindings.contains("manager.sampleFirst("),
                "the namespaced spellings must delegate to PhysicsManager, not re-implement the filters");
        assertTrue(bindings.contains("aliasNamespacedYsmValues(values)"),
                "ysm.* host values must also answer to query.mod.ysm.* — the pack mixes both spellings in one clip");
        assertTrue(bindings.contains("molangBindings(values, sampledCalls, dynamicHostCalls(event))"),
                "buildInputs must route through the binding-budget guard; constructing MolangBindings "
                        + "directly throws IllegalArgumentException once the three tables exceed 4096");
    }

    @Test
    void processorPrefetchesCallsAtAssemblyAndBoundsFrameRetries() throws IOException {
        String processor = RepoSourceLookup.readSource("com/micaftic/morpher/client/core/HostAnimationProcessor.java");
        assertTrue(processor.contains("prefetchKnownCalls();"),
                "initModel must prefetch host calls after rebuildRuntimeControllers()");
        assertTrue(processor.contains("addPrefetchedCalls(AnimationProgramAnalyzer.literalCalls("),
                "prefetch must fill knownCallRequests through the shared AST scan, not a new regex pass");
        assertTrue(processor.contains("KNOWN_CALL_LIMIT = 3000"),
                "the cross-frame call table must stay well under MolangBindings' 4096 cap, which counts "
                        + "values + calls + dynamicCalls together; 4096 here crashed every world join on 26.2");
        assertTrue(processor.contains("registerKnownCall(req)"),
                "runtime-discovered call sites must go through the bounded registrar");
        assertTrue(processor.contains("HostMolangBindings.isDynamicHostCall(request.name())"),
                "provider-backed host calls (ysm.bone_pivot_abs and friends) must never take a "
                        + "cross-frame slot: their key includes the per-slot scope, so 26 controller slots "
                        + "already overflow the table and every frame ends in 8 wasted re-evaluations");
        assertFalse(processor.contains("this.knownCallRequests.add(req)"),
                "an unbounded add() of a per-frame-unique Call key is exactly what overflowed the binding table");
        assertTrue(processor.contains("MAX_FRAME_CALL_ATTEMPTS = 8"),
                "the per-frame call-discovery budget must be 8 full re-evaluations, not 128");
        assertFalse(processor.contains("attempt < 128"),
                "a 128-attempt frame loop turned one 莉奈娅 frame into 93 whole-frame evaluations");
        assertTrue(processor.contains("reportUnresolvedCalls(unresolved)"),
                "exhausting the retry budget must WARN with the unresolved call names");
        assertTrue(processor.contains("callCache.bindPhysics(this.hostPhysics)")
                        && processor.contains("this.hostPhysics.update(seekTime)"),
                "the physics domain must be advanced once per frame and handed to the call cache");
    }

    /**
     * 止血契约：MC 26.x OpenGL 后端的 GUI/PIP 直绘默认关闭。
     *
     * <p>该通道在 PIP 里自建 FBO 并裸改全局 GL 状态，卡片与 HUD 会整块变黑；世界路径不受影响。
     * 等 Blaze3D 的 texel-buffer 骨骼通道接管预览后再删掉这个开关。</p>
     */
    @Test
    void openGlPreviewDirectDrawIsOptIn() throws IOException {
        String renderer = RepoSourceLookup.readSource("com/micaftic/morpher/core/gpu/OpenGlModelFeatureRenderer.java");
        assertTrue(renderer.contains("PREVIEW_GPU_DIRECT_ENABLED = Boolean.getBoolean(\"sm.preview.gpu\")"),
                "the raw-GL preview path must be opt-in: it painted whole cards black on the OpenGL backend");
        assertTrue(renderer.contains("if (!PREVIEW_GPU_DIRECT_ENABLED) {"),
                "trySubmit must return false before touching the PIP framebuffer");
    }


    @Test
    void clipCompileReportsChannelsOnMissingBones() throws IOException {
        String assets = RepoSourceLookup.readSource("com/micaftic/morpher/client/core/HostAnimationAssets.java");
        assertTrue(assets.contains("reportMissingBoneChannels(identity, clipsByKey, skeleton);"),
                "compileLibrary must diff authored channels against the compiled skeleton");
        assertTrue(assets.contains("animation channels target bones missing from the skeleton"),
                "the report must name the symptom in one line per model (visibility, not compensation)");
    }

    @Test
    void controllerMappingSkipsBlankClipNames() throws IOException {
        String mapper = RepoSourceLookup.readSource("com/micaftic/morpher/resource/bundle/AnimationMapper.java");
        assertTrue(mapper.contains("e.getKey() == null || e.getKey().isBlank()"),
                "a controller state entry with a blank clip name can only resolve to the empty pose");
        assertTrue(mapper.contains("blankEntries.add("),
                "skipped blank entries must be counted once per model");
    }
}
