package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.core.render.SmGraphicsBackend;
import com.micaftic.morpher.core.render.SmGraphicsBackendDetector;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.ScissorState;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 26.1.2 的 Blaze3D/OpenGL 模型渲染路径。
 *
 * <h2>为什么 26.1.2 需要单独写一份</h2>
 * 26.1.2 没有 26.2/26.3 的 {@code FeatureRenderer} 扩展点：{@code FeatureRenderDispatcher} 里的
 * 各 feature 渲染器是写死的类，submit 阶段收集的几何由 {@code CustomFeatureRenderer} 在
 * {@code renderSolid}/{@code renderTranslucent} 里自己开 {@code RenderPass} 画掉。
 * 因此这份实现把「准备 draw」挂在 submit 回调里（顺序、深度、目标都对），
 * 真正的 GPU draw 由 {@code FeatureRenderDispatcherMixin} 在 solid / translucent 阶段的
 * RETURN 处用一条自己的 {@code RenderPass} 补上——此时 vanilla 的批次已经 flush 完、深度已就位。
 *
 * <h2>与 26.2/26.3 相同的地方</h2>
 * 骨骼记录布局、顶点布局、partMask 分段、发光语义（meta 尾标记 → 片元阶段钳全亮）全部一致，
 * 因此三个版本的着色器与网格装配可以共用同一套字节契约。
 */
public final class Blaze3DRenderPath {
    /**
     * 逃生开关：默认启用。只有排查时才用 {@code -Dsm.blaze3d.gl=false} 临时关掉整条 Blaze3D 路径，
     * 让 26.1.2 回到纯 CPU 蒙皮（此时不再有 GPU 皮肤，仅用于隔离问题）。
     */
    private static final String ENABLE_PROPERTY = "sm.blaze3d.gl";
    /** 单帧排队上限：超过说明某一帧的 flush 没跑到，丢弃而不是继续堆。 */
    private static final int MAX_QUEUED_DRAWS = 4096;

    /**
     * 网格缓存：**弱键 + 可枚举**。
     *
     * <p>原来用 {@code WeakHashMap}，键被 GC 后条目虽会被自动清掉，但**无法枚举**「键已死」的条目，
     * 于是那些 mesh 的 {@code GpuBuffer} 永远不会被 close（它们不在任何释放路径上）。
     * 这里换成显式弱引用键，{@link #sweepOrphanedMeshes(String)} 可以真正把孤儿网格关掉。</p>
     */
    private static final Map<ModelKey, Blaze3DModelMesh> meshCache = new HashMap<>();

    /** 以 identity 语义比较的弱引用键（BuiltModel 是可变对象，不能用 equals/hashCode）。 */
    private static final class ModelKey extends java.lang.ref.WeakReference<BuiltModel> {
        private final int hash;

        ModelKey(BuiltModel model) {
            super(model);
            this.hash = System.identityHashCode(model);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof ModelKey key)) {
                return false;
            }
            BuiltModel mine = get();
            return mine != null && mine == key.get();
        }
    }
    private static final Matrix4f IDENTITY_MATRIX = new Matrix4f();
    private static final List<PreparedDraw> SOLID_DRAWS = new ArrayList<>();
    private static final List<PreparedDraw> TRANSLUCENT_DRAWS = new ArrayList<>();
    private static final AtomicBoolean warnedUnavailable = new AtomicBoolean(false);
    private static final AtomicBoolean warnedRuntimeFailure = new AtomicBoolean(false);
    private static final AtomicBoolean warnedPrepareFailure = new AtomicBoolean(false);
    private static final AtomicBoolean warnedStaleTransform = new AtomicBoolean(false);
    /** 一次性日志用的 key 集合（避免同类问题每帧刷屏）。 */
    private static final java.util.Set<String> warnedKeys = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final AtomicBoolean firstFlushReported = new AtomicBoolean(false);
    /** 每个模型只打一条 census（identity 语义，避免 equals 误合并）。 */
    private static final java.util.Set<BuiltModel> census = java.util.Collections.synchronizedSet(
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
    private static volatile int maxTexelBufferSize = -1;
    private static final java.util.concurrent.atomic.AtomicLong reportedFlushes =
            new java.util.concurrent.atomic.AtomicLong();

    private Blaze3DRenderPath() {
    }

    public static boolean isEnabled() {
        // 默认启用；显式 -Dsm.blaze3d.gl=false 时关掉（仅为排查保留）。
        String override = System.getProperty(ENABLE_PROPERTY);
        if (override != null && override.equalsIgnoreCase("false")) {
            return false;
        }
        if (SmGraphicsBackendDetector.currentBackend() != SmGraphicsBackend.OPENGL) {
            return false;
        }
        var report = com.micaftic.morpher.core.render.Blaze3D26_1_2Capability.report();
        if (!report.stableGraphicsApiPresent()
                || !report.createBufferPresent()
                || !report.precompilePipelinePresent()
                || !report.createRenderPassPresent()
                || !report.drawIndexedPresent()) {
            if (warnedUnavailable.compareAndSet(false, true)) {
                GpuDebugLog.warn("Blaze3D render path unavailable on 26.1.2: {}", report.summary());
            }
            return false;
        }
        var render = com.micaftic.morpher.core.config.ConfigPolicies.render();
        return render.useGpuRenderer() && !render.useCompatibilityRenderer();
    }

    /**
     * submit 阶段准备一次 draw 并排进 solid / translucent 队列。
     *
     * <p>返回 false 表示本路径不接手（协调层回落到 native SIMD / Java）。</p>
     */
    public static boolean trySubmit(
            BuiltModel model,
            PoseStack.Pose pose,
            float[] boneParams,
            float[] stateBuffer,
            int renderPartMask,
            int packedLight,
            int packedOverlay,
            float r, float g, float b, float a,
            Identifier textureLocation,
            boolean translucentTexture,
            boolean outline
    ) {
        if (!isEnabled() || model == null || textureLocation == null) {
            return false;
        }
        // 描边走 OutlineBufferSource 的独立目标，交给 CPU 路径，避免画到错误附件上。
        if (outline) {
            return false;
        }
        try {
            RenderSystem.assertOnRenderThread();
            Blaze3DModelMesh mesh = getOrBuildMesh(model);
            if (mesh == null) {
                warnOnce("mesh", "Blaze3D prepare fallback: mesh unavailable for {}", textureLocation);
                return false;
            }
            // 网格缓冲被释放过（模型热重载 / 租约 revoke）却还在缓存里时，画出来是一个空对象且没有报错。
            if (mesh.vertexBuffer.isClosed() || mesh.indexBuffer.isClosed()) {
                warnOnce("closed", "Blaze3D prepare fallback: mesh buffers closed for {}, rebuilding", textureLocation);
                disposeOwner(model);
                mesh = getOrBuildMesh(model);
                if (mesh == null) {
                    return false;
                }
            }
            // 每骨 144 字节 = 36 个 RGBA8 texel；超过驱动的 texel buffer 上限时会静默画不出东西，
            // 这种模型直接交给 CPU（正确性优先）。
            long neededTexels = (long) mesh.boneCount * 36L;
            int maxTexels = maxTexelBufferSize();
            if (maxTexels > 0 && neededTexels > maxTexels) {
                warnOnce("texels", "Blaze3D prepare fallback: {} needs {} texels > GL_MAX_TEXTURE_BUFFER_SIZE {}",
                        textureLocation, neededTexels, maxTexels);
                return false;
            }
            if (census.add(model)) {
                GpuDebugLog.info("Blaze3D model census: texture={} bones={} verts={} indices={} "
                                + "pm1={}+{} pm2={}+{} pm3={}+{} translucent={} texels={}",
                        textureLocation, mesh.boneCount, mesh.vertexCount, mesh.indexCount,
                        mesh.partMask1Count, mesh.partMask1TransCount,
                        mesh.partMask2Count, mesh.partMask2TransCount,
                        mesh.partMask3Count, mesh.partMask3TransCount,
                        mesh.translucentCount, neededTexels);
            }
            int drawCount = mesh.indexDrawCount(renderPartMask);
            if (drawCount <= 0) {
                warnOnce("draws", "Blaze3D prepare fallback: drawCount={} partMask={} meshIndices={}",
                        drawCount, renderPartMask, mesh.indexCount);
                return false;
            }
            ByteBuffer bones = mesh.perFrameBoneBuffer;
            if (!SpmCoreBoneMatrixWriter.writeEvaluated(
                    model, pose.pose(), pose.normal(), boneParams, stateBuffer, packedLight, bones, true)) {
                warnOnce("bones", "Blaze3D prepare fallback: bone matrix update failed bones={} boneParamsLen={}",
                        model.bakedBones.size(), boneParams == null ? -1 : boneParams.length);
                return false;
            }
            Minecraft mc = Minecraft.getInstance();
            AbstractTexture modelTexture = mc.getTextureManager().getTexture(textureLocation);
            OverlayTexture overlayTexture = mc.gameRenderer.overlayTexture();
            GpuTextureView lightmap = mc.gameRenderer.lightmap();
            GpuSampler clamp = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            GpuTextureView modelTextureView = modelTexture == null ? null : modelTexture.getTextureView();
            // 26.1.2 的 AbstractTexture.getSampler() 对普通贴图可能返回 null（原版按 RenderType 现取采样器），
            // 所以缺采样器时退回「重复寻址 + 最近邻」，而不是整条路径放弃。
            GpuSampler modelSampler = modelTexture == null ? null : modelTexture.getSampler();
            if (modelSampler == null) {
                modelSampler = RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST);
                warnOnce("sampler", "Blaze3D prepare: texture {} has no sampler, falling back to repeat/nearest",
                        textureLocation);
            }
            GpuTextureView overlayView = overlayTexture == null ? null : overlayTexture.getTextureView();
            if (modelTextureView == null || modelSampler == null || overlayView == null
                    || lightmap == null || clamp == null) {
                warnOnce("views", "Blaze3D prepare fallback: missing views texture={} model={} sampler={} "
                                + "overlay={} lightmap={} clamp={}",
                        textureLocation, modelTextureView != null, modelSampler != null,
                        overlayView != null, lightmap != null, clamp != null);
                return false;
            }
            bones.position(0);
            final ByteBuffer boneSnapshot = bones;
            GpuBuffer glBone = mesh.rotateGlBoneBuffer(() -> RenderSystem.getDevice().createBuffer(
                    () -> "spm-bone-gl", Blaze3DBoneStorage.bufferUsage(), boneSnapshot));
            // 26.1.2 的 prepare 发生在 CustomFeatureRenderer 的**执行**期（submit 回调此刻才被调用），
            // 所以此刻的 ModelViewMat / scissor 就是这批几何真正该用的状态；整份拷下来，
            // 避免 flush 时（阶段末尾）被后续 pass 改过。
            ScissorState scissor = RenderSystem.getScissorStateForRenderTypeDraws();
            // 动态变换**必须在这里**算：26.1.2 的 DynamicUniforms.writeTransform 内部走
            // CommandEncoder.mapBuffer，而编码器要求「此时没有打开的 RenderPass」。
            // 我们在 flush 里已经开了自己的 pass，那时再写就会抛
            // IllegalStateException: Close the existing render pass before performing additional commands。
            // 原版也是这个次序：录制期写 uniform，再开 pass 画。
            Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix());
            com.mojang.blaze3d.buffers.GpuBufferSlice dynamicTransform =
                    RenderSystem.getDynamicUniforms().writeTransform(
                            modelView, new Vector4f(r, g, b, a), new Vector3f(packedOverlay, 0f, 0f),
                            IDENTITY_MATRIX);
            PreparedDraw draw = new PreparedDraw(
                    mesh, glBone, dynamicTransform, packedOverlay,
                    modelTextureView, modelSampler,
                    overlayView, lightmap, renderPartMask,
                    translatePipeline(translucentTexture), modelView,
                    scissor != null && scissor.enabled(),
                    scissor == null ? 0 : scissor.x(), scissor == null ? 0 : scissor.y(),
                    scissor == null ? 0 : scissor.width(), scissor == null ? 0 : scissor.height());

            List<PreparedDraw> queue = translucentTexture ? TRANSLUCENT_DRAWS : SOLID_DRAWS;
            // 兜底：某一帧的 flush 没跑到（异常/取消）时不要让队列无限增长并沿用过期骨缓冲。
            if (queue.size() >= MAX_QUEUED_DRAWS) {
                if (warnedStaleTransform.compareAndSet(false, true)) {
                    GpuDebugLog.warn("Blaze3D draw queue exceeded {} entries; dropping stale draws", MAX_QUEUED_DRAWS);
                }
                queue.clear();
            }
            queue.add(draw);
            return true;
        } catch (Throwable t) {
            // 与 flush 的告警分开：共用同一个 flag 会让后发生的那一类完全不打印，
            // 上一轮就是「prepare 每帧都在失败，日志里却只剩一条 flush 失败」。
            if (warnedPrepareFailure.compareAndSet(false, true)) {
                GpuDebugLog.error("Blaze3D prepare failed for texture=" + textureLocation + "; falling back", t);
            }
            return false;
        }
    }

    private static RenderPipeline translatePipeline(boolean translucent) {
        return translucent
                ? Blaze3DBoneSkinPipeline.TRANSLUCENT_PIPELINE
                : Blaze3DBoneSkinPipeline.PIPELINE;
    }

    /** solid 阶段末尾 flush（{@code FeatureRenderDispatcher.renderSolidFeatures} RETURN）。 */
    public static void flushSolid() {
        flush(SOLID_DRAWS, "solid");
    }

    /**
     * translucent 阶段末尾 flush。
     *
     * <p>顺带把 solid 队列的残留也画掉：custom geometry 回调在哪个阶段执行由 MC 的 RenderType 分类决定，
     * 半透明模型被排在 solid 阶段执行、或反过来，都会让队列跨帧滞留 —— 表现就是「模型时隐时现/干脆不出现」。
     * 这里保证一帧内两队列一定都被清空。</p>
     */
    public static void flushTranslucent() {
        flush(SOLID_DRAWS, "solid@translucent");
        flush(TRANSLUCENT_DRAWS, "translucent");
    }

    private static void flush(List<PreparedDraw> queue, String label) {
        if (queue.isEmpty()) {
            return;
        }
        int queued = queue.size();
        try {
            Minecraft mc = Minecraft.getInstance();
            GpuDevice device = RenderSystem.tryGetDevice();
            if (mc == null || device == null) {
                return;
            }
            RenderTarget target = mc.getMainRenderTarget();
            GpuTextureView color = RenderSystem.outputColorTextureOverride != null
                    ? RenderSystem.outputColorTextureOverride
                    : target.getColorTextureView();
            GpuTextureView depth = RenderSystem.outputDepthTextureOverride != null
                    ? RenderSystem.outputDepthTextureOverride
                    : target.getDepthTextureView();
            if (color == null || depth == null) {
                warnOnce("target", "Blaze3D flush skipped ({}): color={} depth={}", label, color, depth);
                return;
            }
            int drawn = 0;
            try (RenderPass pass = device.createCommandEncoder().createRenderPass(
                    () -> label, color, java.util.OptionalInt.empty(), depth, OptionalDouble.empty())) {
                for (PreparedDraw draw : queue) {
                    if (draw.drawInto(pass)) {
                        drawn++;
                    }
                }
            }
            reportedFlushes.incrementAndGet();
            // 每个队列各打一条「首次成功」，否则 solid 与 translucent 会互相顶掉，看不出是哪一个没画。
            if (warnedKeys.add("flush:" + label)) {
                GpuDebugLog.info("Blaze3D 26.1.2 flush active queue={} target={} flushes={} queued={} drawn={}",
                        label, RenderSystem.outputColorTextureOverride != null ? "override" : "main",
                        reportedFlushes.get(), queued, drawn);
            }
            if (drawn == 0 && warnedKeys.add("empty:" + label)) {
                GpuDebugLog.warn("Blaze3D flush produced zero draws queue={} queued={}", label, queued);
            }
        } catch (Throwable t) {
            if (warnedRuntimeFailure.compareAndSet(false, true)) {
                // 带栈：静默失败（一个模型都不画）正是上一轮 drawIndexed 参数顺序错的表现，
                // 没有栈就完全看不出原因。
                GpuDebugLog.error("Blaze3D flush failed (" + label + ") queued=" + queued, t);
            }
        } finally {
            queue.clear();
        }
    }

    private static void warnOnce(String key, String message, Object... args) {
        if (warnedKeys.add(key)) {
            GpuDebugLog.warn(message, args);
        }
    }

    /** GL_MAX_TEXTURE_BUFFER_SIZE；查不到时返回 -1（不做限制）。 */
    private static int maxTexelBufferSize() {
        if (maxTexelBufferSize == -1) {
            int size = -1;
            try {
                size = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL31.GL_MAX_TEXTURE_BUFFER_SIZE);
            } catch (Throwable ignored) {
                size = -1;
            }
            maxTexelBufferSize = size;
        }
        return maxTexelBufferSize;
    }

    private static Blaze3DModelMesh getOrBuildMesh(BuiltModel model) {
        Blaze3DModelMesh mesh = meshCache.get(new ModelKey(model));
        if (mesh != null) {
            return mesh;
        }
        mesh = Blaze3DModelMeshBuilder.build(model);
        if (mesh != null) {
            meshCache.put(new ModelKey(model), mesh);
        }
        return mesh;
    }

    /** 模型装配释放时 revoke 其 Blaze3D 网格资源。 */
    public static void disposeOwner(BuiltModel model) {
        if (model == null) {
            return;
        }
        Blaze3DModelMesh mesh = meshCache.remove(new ModelKey(model));
        if (mesh != null) {
            mesh.close();
        }
    }

    /** 全量释放（资源重载 / 客户端停止）。需渲染线程，不在渲染线程时自动切过去。 */
    public static void disposeAllMeshes(String reason) {
        if (!RenderSystem.isOnRenderThread()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                return;
            }
            ((java.util.concurrent.Executor) mc).execute(() -> disposeAllMeshes(reason));
            return;
        }
        int released = meshCache.size();
        synchronized (meshCache) {
            for (Blaze3DModelMesh mesh : meshCache.values()) {
                if (mesh != null) {
                    mesh.close();
                }
            }
            meshCache.clear();
        }
        census.clear();
        if (released > 0) {
            GpuDebugLog.info("Blaze3D released {} model mesh(es) reason={}", released, reason);
        }
    }

    /** GC 兜底：关闭 owner 已被回收的网格（正常路径由 disposeOwner/release 负责）。 */
    public static void sweepOrphanedMeshes(String reason) {
        if (!RenderSystem.isOnRenderThread()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                return;
            }
            ((java.util.concurrent.Executor) mc).execute(() -> sweepOrphanedMeshes(reason));
            return;
        }
        int released = 0;
        synchronized (meshCache) {
            var iterator = meshCache.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                if (entry.getKey().get() == null) {
                    iterator.remove();
                    Blaze3DModelMesh mesh = entry.getValue();
                    if (mesh != null) {
                        mesh.close();
                        released++;
                    }
                }
            }
        }
        if (released > 0) {
            GpuDebugLog.info("Blaze3D swept {} orphaned model mesh(es) reason={}", released, reason);
        }
    }

    /**
     * 预览是否已经指向一个可用的离屏目标（GUI 预览卡片）。
     *
     * <p>等价于原来 {@code GpuRenderPath.hasActivePreviewTarget()}：只有离屏 color/depth 都是
     * GL 视图且尺寸非零时才认为预览可用。raw GL 直绘移除后这个探测搬到本类，语义不变。</p>
     */
    public static boolean hasActivePreviewTarget() {
        var color = RenderSystem.outputColorTextureOverride;
        var depth = RenderSystem.outputDepthTextureOverride;
        return color instanceof com.mojang.blaze3d.opengl.GlTextureView
                && depth instanceof com.mojang.blaze3d.opengl.GlTextureView
                && color.getWidth(0) > 0 && color.getHeight(0) > 0;
    }

    /** 一帧内某个模型的一次 draw。 */
    private static final class PreparedDraw {
        private final Blaze3DModelMesh mesh;
        private final GpuBuffer bone;
        /** 录制期算好的 DynamicTransforms（见 prepare 里的注释：不能在 pass 打开后 mapBuffer）。 */
        private final com.mojang.blaze3d.buffers.GpuBufferSlice dynamicTransform;
        private final int packedOverlay;
        private final GpuTextureView texture;
        private final GpuSampler sampler;
        private final GpuTextureView overlay;
        private final GpuTextureView lightmap;
        private final int partMask;
        private final RenderPipeline pipeline;
        /** prepare（= 本批几何的执行期）时刻的 ModelViewMat 快照。 */
        private final Matrix4f modelView;
        private final boolean scissorEnabled;
        private final int scissorX, scissorY, scissorWidth, scissorHeight;

        PreparedDraw(Blaze3DModelMesh mesh, GpuBuffer bone,
                com.mojang.blaze3d.buffers.GpuBufferSlice dynamicTransform, int packedOverlay,
                GpuTextureView texture, GpuSampler sampler, GpuTextureView overlay,
                GpuTextureView lightmap, int partMask, RenderPipeline pipeline,
                Matrix4f modelView, boolean scissorEnabled,
                int scissorX, int scissorY, int scissorWidth, int scissorHeight) {
            this.mesh = mesh;
            this.bone = bone;
            this.dynamicTransform = dynamicTransform;
            this.packedOverlay = packedOverlay;
            this.texture = texture;
            this.sampler = sampler;
            this.overlay = overlay;
            this.lightmap = lightmap;
            this.partMask = partMask;
            this.pipeline = pipeline;
            this.modelView = modelView;
            this.scissorEnabled = scissorEnabled;
            this.scissorX = scissorX;
            this.scissorY = scissorY;
            this.scissorWidth = scissorWidth;
            this.scissorHeight = scissorHeight;
        }

        /** @return true 表示这一 draw 至少发出了一次 drawIndexed */
        boolean drawInto(RenderPass pass) {
            pass.setPipeline(pipeline);
            if (scissorEnabled && scissorWidth > 0 && scissorHeight > 0) {
                pass.enableScissor(scissorX, scissorY, scissorWidth, scissorHeight);
            } else {
                // 26.1.2 的 scissor 是「按 RenderType 批量」的残留状态：宽度/高度为 0 时打开 scissor
                // 会把所有片段裁掉（症状是模型完全不出现且没有日志），所以零面积一律当关闭处理。
                pass.disableScissor();
            }
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", dynamicTransform);
            GpuBufferSlice boneSlice = bone.slice();
            pass.setUniform(Blaze3DBoneStorage.NAME, boneSlice);
            pass.bindTexture("Sampler0", texture, sampler);
            pass.bindTexture("Sampler1", overlay, clampSampler());
            pass.bindTexture("Sampler2", lightmap, clampSampler());
            pass.setVertexBuffer(0, mesh.vertexBuffer);
            pass.setIndexBuffer(mesh.indexBuffer, VertexFormat.IndexType.INT);
            int issued = 0;
            if (pipeline == Blaze3DBoneSkinPipeline.TRANSLUCENT_PIPELINE) {
                // vanilla 的两遍约定：**cutout 管线**画全部四边形，再切到**半透明管线**只画带半透明
                // 纹素的四边形。两遍的 alpha 判据是互补的：
                //   半透明管线 discard a >= 0.99 / a < 0.004，cutout 管线 discard a < 0.99。
                // 第一遍若忘了切回 cutout 管线，沿用半透明管线画全量 —— a = 1.0 的纹素全被 discard，
                // 实体几乎整片消失（内置 default 贴图 99.8% 的纹素都是 a=0 或 a=255，正是这种现象）。
                issued += drawPass(pass, Blaze3DBoneSkinPipeline.PIPELINE, false);
                if (mesh.hasTranslucentIndices(partMask)) {
                    issued += drawPass(pass, Blaze3DBoneSkinPipeline.TRANSLUCENT_PIPELINE, true);
                }
            } else {
                issued += drawPass(pass, pipeline, false);
            }
            if (issued > 0 && warnedKeys.add("firstDraw")) {
                GpuDebugLog.info("Blaze3D 26.1.2 first draw: pipeline={} partMask={} issued={} "
                                + "indexCount={} translucentIndices={} partMask3={}",
                        pipeline == Blaze3DBoneSkinPipeline.TRANSLUCENT_PIPELINE ? "translucent" : "opaque",
                        partMask, issued, mesh.indexCount, mesh.translucentCount, mesh.partMask3Count);
            }
            return issued > 0;
        }

        private GpuSampler clampSampler() {
            GpuSampler clamp = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            if (clamp == null && warnedStaleTransform.compareAndSet(false, true)) {
                GpuDebugLog.warn("Blaze3D clamp sampler unavailable; overlay/lightmap binding skipped");
            }
            return clamp;
        }

        private int drawPass(RenderPass pass, RenderPipeline activePipeline, boolean translucentOnly) {
            pass.setPipeline(activePipeline);
            return drawParts(pass, translucentOnly);
        }

        private int drawParts(RenderPass pass, boolean translucentOnly) {
            int issued = 0;
            if (translucentOnly) {
                issued += drawPart(pass, mesh.translucentIndexStart(partMask), mesh.translucentIndexCount(partMask));
                if ((partMask == 1 || partMask == 2) && mesh.partMask3TransCount > 0) {
                    issued += drawPart(pass, mesh.partMask3TransStart, mesh.partMask3TransCount);
                }
                return issued;
            }
            if (partMask == 0) {
                return drawPart(pass, 0, mesh.indexCount);
            }
            if (partMask == 1) {
                issued += drawPart(pass, mesh.partMask1Start, mesh.partMask1Count);
                issued += drawPart(pass, mesh.partMask1TransStart, mesh.partMask1TransCount);
                issued += drawPart(pass, mesh.partMask3Start, mesh.partMask3Count);
                issued += drawPart(pass, mesh.partMask3TransStart, mesh.partMask3TransCount);
            } else if (partMask == 2) {
                issued += drawPart(pass, mesh.partMask2Start, mesh.partMask2Count);
                issued += drawPart(pass, mesh.partMask2TransStart, mesh.partMask2TransCount);
                issued += drawPart(pass, mesh.partMask3Start, mesh.partMask3Count);
                issued += drawPart(pass, mesh.partMask3TransStart, mesh.partMask3TransCount);
            } else if (partMask == 3) {
                issued += drawPart(pass, mesh.partMask3Start, mesh.partMask3Count);
                issued += drawPart(pass, mesh.partMask3TransStart, mesh.partMask3TransCount);
            }
            return issued;
        }

        /** @return 1 表示发出了 drawIndexed，0 表示这次没有索引可画 */
        private int drawPart(RenderPass pass, int firstIndex, int count) {
            if (count <= 0) {
                if (warnedKeys.add("zeroRange")) {
                    GpuDebugLog.warn("Blaze3D skipped empty index range: partMask={} firstIndex={} count={}",
                            partMask, firstIndex, count);
                }
                return 0;
            }
            // 26.1.2 的 RenderPass.drawIndexed 参数顺序是
            //   (baseVertex, firstIndex, indexCount, instanceCount)
            // —— 与 26.2/26.3 的 (indexCount, instanceCount, firstIndex, baseVertex[, baseInstance]) **相反**。
            // 依据（字节码）：GlRenderPass.drawIndexed → executeDraw → drawFromBuffers 里
            //   glDrawElementsInstancedBaseVertex(mode, iload4=indexCount, type,
            //       iload3 * IndexType.bytes = firstIndex 偏移, iload6 = instanceCount, iload2 = baseVertex)；
            // 且原版调用点（CloudRenderer / RenderType）都写成 drawIndexed(0, 0, indexCount, 1)。
            // 顺序传错时 instanceCount=0，GL 一个实例都不画 —— 症状正是「模型全都不渲染且无任何日志」。
            pass.drawIndexed(0, firstIndex, count, 1);
            return 1;
        }
    }
}
