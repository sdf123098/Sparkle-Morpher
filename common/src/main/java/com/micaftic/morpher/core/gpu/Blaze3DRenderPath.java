package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.core.render.Blaze3D26_2Capability;
import com.micaftic.morpher.core.render.SmGraphicsBackend;
import com.micaftic.morpher.core.render.SmGraphicsBackendDetector;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Official Blaze3D GPU model renderer shared by OpenGL and Vulkan.
 *
 * <p>Both backends bind the official {@code TEXEL_BUFFER} channel
 * ({@code RGBA32_FLOAT}, {@code USAGE_UNIFORM_TEXEL_BUFFER}) with the shared
 * {@code samplerBuffer}/{@code texelFetch} vertex shader. A model is split
 * statically into pages of at most {@link Blaze3DBonePages#MAX_BONES_PER_PAGE}
 * bones. Each page draw binds that page's texel buffer and passes its base
 * index through a 4-byte push constant; model size never selects the CPU path.</p>
 */
public final class Blaze3DRenderPath {
    private static final AtomicBoolean warnedIncompleteDrawPath = new AtomicBoolean(false);
    private static final AtomicBoolean warnedRuntimeFailure = new AtomicBoolean(false);
    private static final AtomicBoolean warnedLegacyStorage = new AtomicBoolean(false);
    private static final Map<BuiltModel, Blaze3DModelMesh> meshCache =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Matrix4f IDENTITY_MATRIX = new Matrix4f();
    private static final AtomicBoolean warnedStaleDynamicTransform = new AtomicBoolean(false);
    private static final AtomicBoolean reportedTexelDraw = new AtomicBoolean();
    private static final boolean RENDER_TRACE = Boolean.getBoolean("sm.render.trace");
    private static long tracePrepares;
    private static long traceOutlineReuses;
    private static long traceUploadBytes;
    private static long traceDraws;
    private static long traceFallbackIndices;
    private static long traceSubmittedIndices;
    /**
     * {@code DynamicTransforms.ModelOffset} carries the packed overlay coordinate; no shader here
     * reads it as a translation because every geometry transform comes from the bone records.
     */
    private static final ThreadLocal<ByteBuffer> PAGE_BASE_BUFFER =
            ThreadLocal.withInitial(() -> ByteBuffer.allocateDirect(Integer.BYTES).order(ByteOrder.nativeOrder()));

    private Blaze3DRenderPath() {
    }

    public static boolean isEnabled() {
        if (!Blaze3DBoneStorageMode.isTexelEnabled()) {
            if (warnedLegacyStorage.compareAndSet(false, true)) {
                GpuDebugLog.warn("Bone storage mode '{}' selects the explicit CPU rollback path; "
                                + "set -D{}=texel for GPU texel skinning",
                        Blaze3DBoneStorageMode.configuredValue(), Blaze3DBoneStorageMode.PROPERTY);
            }
            return false;
        }
        var render = ConfigPolicies.render();
        if (!render.useGpuRenderer() || render.useCompatibilityRenderer()) {
            return false;
        }
        var graphics = ConfigPolicies.graphics();
        return graphics.backendMode() != com.micaftic.morpher.core.render.SmRenderBackendMode.VANILLA_PIPELINE_ONLY
                && graphics.backendMode() != com.micaftic.morpher.core.render.SmRenderBackendMode.DISABLED_GPU_ACCELERATION;
    }

    /** Legacy alias kept for compatibility; Blaze3D GPU rendering is now official. */
    public static boolean isExperimentalEnabled() {
        return isEnabled();
    }

    public static boolean hasStableGraphicsApi() {
        return hasStableGraphicsApi(Blaze3D26_2Capability.report())
                && Blaze3DBoneStorage.supports(Blaze3DBoneStorage.DESCRIPTOR_TYPE,
                Blaze3DBoneStorage.FORMAT, Blaze3DBoneStorage.USAGE);
    }

    static boolean hasStableGraphicsApi(Blaze3D26_2Capability.Report report) {
        return report.stableGraphicsApiPresent()
                && report.createBufferPresent()
                && report.compilePipelinePresent()
                && report.createRenderPassPresent()
                && report.drawIndexedPresent();
    }

    private static boolean vulkanBackend() {
        return SmGraphicsBackendDetector.currentBackend() == SmGraphicsBackend.VULKAN;
    }

    /**
     * Prepare/upload a separate bone snapshot before Minecraft starts executing feature passes.
     * Vulkan uses frame-fenced arena slices; OpenGL rotates whole per-page buffers per draw.
     */
    public static PreparedDraw prepare(BuiltModel model, PoseStack.Pose pose, float[] boneParams,
            float[] stateBuffer, int renderPartMask, int packedLight, int packedOverlay,
            float r, float g, float b, float a, Identifier texture, boolean translucent,
            com.micaftic.morpher.client.render.ModelRendererBridge.BoneRenderPass bonePass, boolean outline) {
        if (!isEnabled() || model == null || texture == null || model.bakedBones == null || model.bakedBones.isEmpty()) return null;
        try {
            RenderSystem.assertOnRenderThread();
            if (!hasStableGraphicsApi()) return null;
            Blaze3DModelMesh mesh = getOrBuildMesh(model);
            if (mesh == null) return null;
            Minecraft mc = Minecraft.getInstance();
            AbstractTexture modelTexture = mc.getTextureManager().getTexture(texture);
            var overlayTexture = mc.gameRenderer.overlayTexture();
            var lightmap = mc.gameRenderer.lightmap();
            if (modelTexture == null || modelTexture.getTextureView() == null || modelTexture.getSampler() == null
                    || overlayTexture == null || overlayTexture.getTextureView() == null || lightmap == null) {
                return null;
            }
            int boneCount = model.bakedBones.size();
            if (!Blaze3DBoneMatrices.write(model, pose.pose(), pose.normal(), boneParams, stateBuffer,
                    packedLight, mesh.perFrameBoneBuffer, bonePass)) {
                return prepareCpuFallback(boneCount);
            }
            ByteBuffer bones = mesh.perFrameBoneBuffer;
            bones.position(0);
            boolean[] hiddenBones = mesh.inspectHiddenGeometryBones(bones);
            int requiredPages = mesh.requiredPageMask(renderPartMask);
            BoneBindings bindings = uploadBonePages(mesh, bones, boneCount, requiredPages);
            if (bindings == null) {
                return prepareCpuFallback(boneCount);
            }
            RenderPipeline pipeline = outline
                    ? Blaze3DBoneSkinPipeline.OUTLINE_PIPELINE
                    : translucent ? translucentPipeline() : opaquePipeline();
            recordTracePrepare(bindings.uploadedBytes, false);
            return new PreparedDraw(mesh, bindings, hiddenBones, new Vector4f(r, g, b, a), packedOverlay,
                    modelTexture.getTextureView(), modelTexture.getSampler(), overlayTexture.getTextureView(),
                    lightmap, renderPartMask, pipeline, RenderSystem.getScissorStateForRenderTypeDraws());
        } catch (Throwable failure) {
            com.micaftic.morpher.YesSteveModel.LOGGER.error(
                    "[SM-TEXEL-BONE] prepare failed; GPU skinning chain was not accepted", failure);
            return prepareCpuFallback(model.bakedBones.size());
        }
    }

    private static RenderPipeline opaquePipeline() {
        return Blaze3DBoneSkinPipeline.PIPELINE;
    }

    private static RenderPipeline translucentPipeline() {
        return Blaze3DBoneSkinPipeline.TRANSLUCENT_PIPELINE;
    }

    private static boolean isTranslucentPipeline(RenderPipeline pipeline) {
        return pipeline == Blaze3DBoneSkinPipeline.TRANSLUCENT_PIPELINE;
    }

    public static PreparedDraw prepareWithSharedBones(PreparedDraw source, float r, float g, float b, float a,
            Identifier texture, boolean translucent, boolean outline) {
        if (source == null || !isEnabled() || texture == null) {
            return null;
        }
        try {
            RenderSystem.assertOnRenderThread();
            Minecraft mc = Minecraft.getInstance();
            AbstractTexture modelTexture = mc.getTextureManager().getTexture(texture);
            var overlayTexture = mc.gameRenderer.overlayTexture();
            var lightmap = mc.gameRenderer.lightmap();
            if (modelTexture == null || modelTexture.getTextureView() == null || modelTexture.getSampler() == null
                    || overlayTexture == null || overlayTexture.getTextureView() == null || lightmap == null) {
                return null;
            }
            RenderPipeline pipeline = outline
                    ? Blaze3DBoneSkinPipeline.OUTLINE_PIPELINE
                    : translucent ? translucentPipeline() : opaquePipeline();
            recordTracePrepare(0L, true);
            return new PreparedDraw(source.mesh, source.bindings, source.hiddenBones, new Vector4f(r, g, b, a),
                    source.packedOverlay, modelTexture.getTextureView(), modelTexture.getSampler(),
                    overlayTexture.getTextureView(), lightmap, source.partMask, pipeline,
                    RenderSystem.getScissorStateForRenderTypeDraws());
        } catch (Throwable failure) {
            return null;
        }
    }

    private static final class BoneBindings {
        final GpuBufferSlice[] pages;
        final long uploadedBytes;

        BoneBindings(GpuBufferSlice[] pages, long uploadedBytes) {
            this.pages = pages;
            this.uploadedBytes = uploadedBytes;
        }
    }

    private static ByteBuffer pageSlice(ByteBuffer source, int byteOffset, int byteLength) {
        ByteBuffer duplicate = source.duplicate();
        duplicate.position(byteOffset);
        duplicate.limit(Math.addExact(byteOffset, byteLength));
        ByteBuffer slice = duplicate.slice();
        slice.order(source.order());
        return slice;
    }

    private static BoneBindings uploadBonePages(Blaze3DModelMesh mesh, ByteBuffer bones, int boneCount, int requiredPages) {
        int pages = Blaze3DBonePages.pageCount(boneCount);
        if (pages <= 0 || pages > mesh.pageCount || boneCount != mesh.boneCount) {
            return null;
        }
        GpuBufferSlice[] slices = new GpuBufferSlice[pages];
        long uploadedBytes = 0L;
        if (vulkanBackend()) {
            // Preserve VulkanBoneArena's triple-buffered frame slots and upload/fence lifecycle;
            // only the public binding type changes to an RGBA32F texel buffer slice per page.
            for (int page = 0; page < pages; page++) {
                if ((requiredPages & (1 << page)) == 0) {
                    continue;
                }
                int pageBytes = Blaze3DBonePages.pageBytes(boneCount, page);
                long offset = VulkanBoneArena.allocate(pageBytes);
                if (offset < 0L) {
                    GpuDebugLog.warn("Texel bone upload skipped: Vulkan arena could not serve page {}/{}",
                            page + 1, pages);
                    return null;
                }
                VulkanBoneArena.upload(offset, pageSlice(bones,
                        Blaze3DBonePages.pageByteOffset(boneCount, page), pageBytes));
                GpuBufferSlice slice = VulkanBoneArena.slice(offset, pageBytes);
                if (slice == null) {
                    return null;
                }
                slices[page] = slice;
                uploadedBytes += pageBytes;
            }
        } else {
            GpuDevice device = RenderSystem.getDevice();
            // RenderPearl's OpenGL backend binds the complete buffer via glTexBuffer and ignores a
            // slice offset, so each page stays a whole buffer while reusing pre-allocated ring slots.
            GpuBuffer[] created = mesh.acquireGlBoneBuffers(
                    device,
                    pages,
                    page -> Blaze3DBonePages.pageBytes(boneCount, page),
                    page -> {
                        int pageBytes = Blaze3DBonePages.pageBytes(boneCount, page);
                        return pageSlice(bones, Blaze3DBonePages.pageByteOffset(boneCount, page), pageBytes);
                    },
                    page -> {
                        int pageBytes = Blaze3DBonePages.pageBytes(boneCount, page);
                        ByteBuffer pageData = pageSlice(bones,
                                Blaze3DBonePages.pageByteOffset(boneCount, page), pageBytes);
                        String label = "spm-bone-texel-gl-p" + page;
                        return device.createBuffer(() -> label, Blaze3DBoneStorage.bufferUsage(), pageData);
                    });
            for (int page = 0; page < pages; page++) {
                slices[page] = created[page].slice();
                uploadedBytes += Blaze3DBonePages.pageBytes(boneCount, page);
            }
        }
        return new BoneBindings(slices, uploadedBytes);
    }

    public static final class PreparedDraw implements Blaze3DGpuDraw {
        private final Blaze3DModelMesh mesh;
        private final BoneBindings bindings;
        private final boolean[] hiddenBones;
        private final Matrix4f preparePhaseModelView = new Matrix4f();
        private final Vector4f color;
        private final int packedOverlay;
        private final Vector3f modelOffset = new Vector3f();
        private final GpuTextureView texture, overlay, lightmap;
        private final GpuSampler sampler;
        private final Blaze3DBoneTelemetry.DrawLedger ledger;
        private final int partMask;
        private final RenderPipeline pipeline;
        private final com.mojang.blaze3d.systems.ScissorState scissor;
        private boolean skippedAllHidden;

        private PreparedDraw(Blaze3DModelMesh mesh, BoneBindings bindings, boolean[] hiddenBones, Vector4f color,
                int packedOverlay, GpuTextureView texture, GpuSampler sampler, GpuTextureView overlay,
                GpuTextureView lightmap, int partMask, RenderPipeline pipeline,
                com.mojang.blaze3d.systems.ScissorState scissor) {
            this.mesh = mesh;
            this.bindings = bindings;
            this.hiddenBones = hiddenBones;
            this.color = color;
            this.packedOverlay = packedOverlay;
            this.texture = texture;
            this.sampler = sampler;
            this.overlay = overlay;
            this.lightmap = lightmap;
            this.partMask = partMask;
            this.ledger = new Blaze3DBoneTelemetry.DrawLedger(mesh.boneCount);
            this.pipeline = pipeline;
            this.scissor = scissor;
        }

        public void prepareView() {
            preparePhaseModelView.set(RenderSystem.getModelViewMatrixCopy());
        }

        public void drawInto(RenderPass pass, net.minecraft.client.renderer.oit.OitStage stage) {
            if (stage != null) {
                if (mesh.hasTranslucentIndices(partMask)) {
                    drawPass(pass, Blaze3DBoneSkinPipeline.OIT_PIPELINES.getPipeline(stage), stage, true);
                }
                return;
            }
            if (isTranslucentPipeline(pipeline)) {
                // Vanilla two-pass split: cutout draws all quads (opaque texels survive inside
                // partially translucent quads), then the blended program draws only translucent quads.
                drawPass(pass, opaquePipeline(), null, false);
                if (mesh.hasTranslucentIndices(partMask)) {
                    drawPass(pass, translucentPipeline(), null, true);
                }
            } else {
                drawPass(pass, pipeline, null, false);
            }
        }

        private void drawPass(RenderPass pass, RenderPipeline activePipeline,
                net.minecraft.client.renderer.oit.OitStage stage, boolean translucentOnly) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(activePipeline));
            ledger.beginPass();
            if (scissor.enabled()) pass.enableScissor(scissor.x(), scissor.y(), scissor.width(), scissor.height());
            else pass.disableScissor();
            RenderSystem.bindDefaultUniforms(pass);
            Matrix4f modelView = RenderSystem.getModelViewMatrixCopy();
            if (warnedStaleDynamicTransform.compareAndSet(false, true)
                    && !preparePhaseModelView.equals(modelView)) {
                GpuDebugLog.warn("Blaze3D dynamic transform captured at prepare time differed from the "
                        + "executing pass; drawing with the execute-time matrix (prepare={}, execute={})",
                        preparePhaseModelView, modelView);
            }
            modelOffset.set(packedOverlay, 0f, 0f);
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(
                    modelView, color, modelOffset, IDENTITY_MATRIX));
            var clamp = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            pass.setUniform("Sampler0", texture, sampler);
            pass.setUniform("Sampler1", overlay, clamp);
            pass.setUniform("Sampler2", lightmap, clamp);
            pass.setVertexBuffer(0, mesh.vertexSlice());
            pass.setIndexBuffer(mesh.indexBuffer, IndexType.INT);
            if (!drawMeshParts(pass, mesh, partMask, translucentOnly, hiddenBones, bindings, ledger)) {
                skippedAllHidden = true;
            }
        }

        @Override
        public void close() {
            Blaze3DBoneTelemetry.Completion result = ledger.finish();
            if (skippedAllHidden && result.drawCalls() == 0) {
                return;
            }
            Blaze3DBoneTelemetry.Submission submission = result.gpuSubmission(mesh.boneCount);
            if (submission == null) {
                cpuFallback(mesh.boneCount);
            } else {
                Blaze3DBoneTelemetry.recordGpuSubmission(submission);
                if (reportedTexelDraw.compareAndSet(false, true)) {
                    com.micaftic.morpher.YesSteveModel.LOGGER.info(
                            "[SM-TEXEL-BONE] official texel buffer GPU skinning draw submitted {}", submission.diagnosticLine());
                }
            }
        }
    }

    public static boolean tryRender(
            BuiltModel model,
            PoseStack.Pose pose,
            float[] boneParams,
            float[] stateBuffer,
            int renderPartMask,
            int packedLight,
            int packedOverlay,
            float r, float g, float b, float a,
            Identifier textureLocation,
            boolean translucentTexture
    ) {
        if (!isEnabled()) {
            return false;
        }
        if (!hasStableGraphicsApi()) {
            if (warnedIncompleteDrawPath.compareAndSet(false, true)) {
                GpuDebugLog.warn("Blaze3D render path unavailable: stable 26.2 graphics API probe failed");
            }
            return false;
        }

        int boneCount = model != null && model.bakedBones != null ? model.bakedBones.size() : 0;
        try {
            RenderSystem.assertOnRenderThread();
            Minecraft mc = Minecraft.getInstance();
            GpuDevice device = RenderSystem.getDevice();
            if (mc == null || device == null || boneCount == 0) {
                return false;
            }
            Blaze3DBoneSkinPipeline.precompile(device);
            Blaze3DModelMesh mesh = getOrBuildMesh(model);
            if (mesh == null) {
                return cpuFallback(boneCount);
            }
            int drawCount = mesh.indexDrawCount(renderPartMask);
            if (drawCount <= 0) {
                GpuDebugLog.warn("Blaze3D render path fallback: drawCount={} partMask={} meshIndices={}",
                        drawCount, renderPartMask, mesh.indexCount);
                return cpuFallback(boneCount);
            }

            AbstractTexture modelTexture = mc.getTextureManager().getTexture(textureLocation);
            OverlayTexture overlayTexture = mc.gameRenderer.overlayTexture();
            GpuTextureView overlayTextureView = overlayTexture == null ? null : overlayTexture.getTextureView();
            GpuTextureView lightmapTextureView = mc.gameRenderer.lightmap();
            GpuSampler clampSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            RenderTarget target = mc.gameRenderer.mainRenderTarget();
            if (modelTexture == null || modelTexture.getTextureView() == null || modelTexture.getSampler() == null
                    || overlayTextureView == null || lightmapTextureView == null || clampSampler == null
                    || target == null || target.getColorTextureView() == null || target.getDepthTextureView() == null) {
                return cpuFallback(boneCount);
            }

            ByteBuffer boneBuf = mesh.perFrameBoneBuffer;
            if (!Blaze3DBoneMatrices.write(model, pose.pose(), pose.normal(), boneParams, stateBuffer,
                    packedLight, boneBuf)) {
                GpuDebugLog.warn("Blaze3D render path fallback: bone matrix update failed bones={} boneParamsLen={}",
                        boneCount, boneParams == null ? -1 : boneParams.length);
                return cpuFallback(boneCount);
            }
            boneBuf.position(0);
            boolean[] hiddenBones = mesh.inspectHiddenGeometryBones(boneBuf);
            BoneBindings bindings = uploadBonePages(mesh, boneBuf, boneCount, mesh.requiredPageMask(renderPartMask));
            if (bindings == null) {
                return cpuFallback(boneCount);
            }
            recordTracePrepare(bindings.uploadedBytes, false);

            Blaze3DBoneSkinPipeline.precompile(device);
            CommandEncoder encoder = device.createCommandEncoder();
            Blaze3DBoneTelemetry.DrawLedger ledger = new Blaze3DBoneTelemetry.DrawLedger(boneCount);
            try (RenderPass pass = encoder.createRenderPass(
                    () -> translucentTexture
                            ? "sparkle_morpher_blaze3d_model_translucent"
                            : "sparkle_morpher_blaze3d_model",
                    target.getColorTextureView(),
                    Optional.empty(),
                    target.getDepthTextureView(),
                    OptionalDouble.empty())) {
                var dynamicUniform = RenderSystem.getDynamicUniforms().writeTransform(
                        RenderSystem.getModelViewMatrixCopy(),
                        new Vector4f(r, g, b, a),
                        new Vector3f(packedOverlay, 0f, 0f),
                        IDENTITY_MATRIX
                );
                pass.setPipeline(RenderSystem.getCompiledPipeline(opaquePipeline()));
                ledger.beginPass();
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", dynamicUniform);
                pass.setUniform("Sampler0", modelTexture.getTextureView(), modelTexture.getSampler());
                pass.setUniform("Sampler1", overlayTextureView, clampSampler);
                pass.setUniform("Sampler2", lightmapTextureView, clampSampler);
                pass.setVertexBuffer(0, mesh.vertexSlice());
                pass.setIndexBuffer(mesh.indexBuffer, IndexType.INT);
                boolean drew = drawMeshParts(pass, mesh, renderPartMask, false, hiddenBones, bindings, ledger);
                if (translucentTexture && mesh.hasTranslucentIndices(renderPartMask)) {
                    pass.setPipeline(RenderSystem.getCompiledPipeline(translucentPipeline()));
                    ledger.beginPass();
                    RenderSystem.bindDefaultUniforms(pass);
                    pass.setUniform("DynamicTransforms", dynamicUniform);
                    pass.setUniform("Sampler0", modelTexture.getTextureView(), modelTexture.getSampler());
                    pass.setUniform("Sampler1", overlayTextureView, clampSampler);
                    pass.setUniform("Sampler2", lightmapTextureView, clampSampler);
                    pass.setVertexBuffer(0, mesh.vertexSlice());
                    pass.setIndexBuffer(mesh.indexBuffer, IndexType.INT);
                    drew |= drawMeshParts(pass, mesh, renderPartMask, true, hiddenBones, bindings, ledger);
                }
                if (!drew) {
                    return true;
                }
            }

            Blaze3DBoneTelemetry.Submission submission = ledger.finish().gpuSubmission(boneCount);
            if (submission == null) return cpuFallback(boneCount);
            Blaze3DBoneTelemetry.recordGpuSubmission(submission);
            return true;
        } catch (Throwable t) {
            if (warnedRuntimeFailure.compareAndSet(false, true)) {
                GpuDebugLog.warn("Blaze3D render path failed for texture={}: {}: {}; falling back",
                        textureLocation, t.getClass().getSimpleName(), String.valueOf(t.getMessage()));
            }
            return cpuFallback(boneCount);
        }
    }

    private static <T> T prepareCpuFallback(int boneCount) {
        cpuFallback(boneCount);
        return null;
    }

    private static boolean cpuFallback(int boneCount) {
        if (boneCount > 0) {
            Blaze3DBoneTelemetry.recordCpuFallback(boneCount);
        }
        return false;
    }

    private static Blaze3DModelMesh getOrBuildMesh(BuiltModel model) {
        Blaze3DModelMesh mesh = meshCache.get(model);
        if (mesh != null) {
            return mesh;
        }
        mesh = Blaze3DModelMeshBuilder.build(model);
        if (mesh != null) {
            meshCache.put(model, mesh);
        }
        return mesh;
    }

    public static void disposeOwner(BuiltModel model) {
        if (model == null) {
            return;
        }
        Blaze3DModelMesh mesh = meshCache.remove(model);
        if (mesh != null) {
            mesh.close();
        }
    }

    private static boolean drawMeshParts(RenderPass pass, Blaze3DModelMesh mesh, int renderPartMask,
            boolean translucentOnly, boolean[] hiddenBones, BoneBindings bindings, Blaze3DBoneTelemetry.DrawLedger ledger) {
        List<Blaze3DDrawPlan.DrawCommand> fallback = mesh.drawCommands(renderPartMask, translucentOnly);
        List<Blaze3DDrawPlan.DrawCommand> commands = mesh.visibleDrawCommands(renderPartMask, translucentOnly, hiddenBones);
        if (RENDER_TRACE && !fallback.isEmpty()) {
            long fallbackIdx = 0L;
            for (Blaze3DDrawPlan.DrawCommand cmd : fallback) {
                fallbackIdx += cmd.indexCount();
            }
            long submittedIdx = 0L;
            for (Blaze3DDrawPlan.DrawCommand cmd : commands) {
                submittedIdx += cmd.indexCount();
            }
            traceFallbackIndices += fallbackIdx;
            traceSubmittedIndices += submittedIdx;
            traceDraws += commands.size();
        }
        if (commands.isEmpty()) {
            return false;
        }
        int boundPage = -1;
        for (Blaze3DDrawPlan.DrawCommand command : commands) {
            Blaze3DDrawPlan.submit(command, boundPage, new Blaze3DDrawPlan.PageDrawSink() {
                @Override public int bindPage(int page, int pageBase) {
                    pass.setUniform(Blaze3DBoneStorage.NAME, bindings.pages[page]);
                    ByteBuffer constants = PAGE_BASE_BUFFER.get();
                    constants.clear();
                    constants.putInt(pageBase);
                    constants.flip();
                    pass.pushConstants(constants);
                    return ledger == null ? page : ledger.bind(page, pageBase);
                }

                @Override public void drawIndexed(int firstIndex, int indexCount) {
                    pass.drawIndexed(indexCount, 1, firstIndex, 0, 0);
                    if (ledger != null) ledger.draw(firstIndex, indexCount);
                }
            });
            boundPage = command.page();
        }
        return true;
    }

    private static void recordTracePrepare(long uploadedBytes, boolean outlineReuse) {
        if (!RENDER_TRACE) {
            return;
        }
        tracePrepares++;
        if (outlineReuse) {
            traceOutlineReuses++;
        }
        traceUploadBytes += uploadedBytes;
        if (tracePrepares % 600L == 0L) {
            long skipped = Math.max(0L, traceFallbackIndices - traceSubmittedIndices);
            com.micaftic.morpher.YesSteveModel.LOGGER.info(
                    "[SM-RENDER-TRACE] prepares={} outlineReuses={} uploadBytes={} draws={} "
                            + "submittedIndices={} skippedHiddenIndices={}",
                    tracePrepares, traceOutlineReuses, traceUploadBytes, traceDraws,
                    traceSubmittedIndices, skipped);
            tracePrepares = 0L;
            traceOutlineReuses = 0L;
            traceUploadBytes = 0L;
            traceDraws = 0L;
            traceFallbackIndices = 0L;
            traceSubmittedIndices = 0L;
        }
    }
}
