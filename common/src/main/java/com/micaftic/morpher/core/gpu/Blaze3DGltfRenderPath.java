package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.RenderContext;
import com.micaftic.morpher.client.renderer.gltf.GltfMaterialResolver;
import com.micaftic.morpher.client.renderer.gltf.GltfRenderTypes;
import com.micaftic.morpher.core.compat.oculus.OculusCompat;
import com.micaftic.morpher.core.render.SmGraphicsBackend;
import com.micaftic.morpher.core.render.SmGraphicsBackendDetector;
import com.micaftic.morpher.resource.gltf.GltfModel;
import com.micaftic.morpher.resource.gltf.GltfSceneEvaluator;
import com.micaftic.morpher.util.ResourceLifecycleStats;
import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Official Blaze3D GPU weighted skinning path for glTF models (MC 26.2 OpenGL + Vulkan).
 */
public final class Blaze3DGltfRenderPath {
    private static final Matrix4f IDENTITY_MATRIX = new Matrix4f();
    private static final Map<GltfModel, GltfGpuMesh> MESH_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final AtomicBoolean REPORTED_WEIGHTED_DRAW = new AtomicBoolean(false);
    private static final AtomicBoolean WARNED_FAILURE = new AtomicBoolean(false);
    private static final boolean DISABLED = "false".equalsIgnoreCase(System.getProperty("sm.gltf.gpuSkinning", "true"));

    private Blaze3DGltfRenderPath() {
    }

    public static boolean trySubmit(
            SubmitNodeCollector collector,
            GltfModel model,
            GltfSceneEvaluator.Pose pose,
            int sceneIndex,
            PoseStack.Pose rootPose,
            Function<GltfModel.Material, GltfMaterialResolver.ResolvedMaterial<Identifier>> materialResolver,
            int packedLight,
            int packedOverlay,
            float r, float g, float b, float a) {
        if (DISABLED || collector == null || model == null || pose == null || rootPose == null || materialResolver == null) {
            return false;
        }
        if (pose.hasCoreMorphVertices() || !Blaze3DRenderPath.isEnabled() || !Blaze3DRenderPath.hasStableGraphicsApi()) {
            return false;
        }
        boolean shaderPackInUse = OculusCompat.isShaderPackInUse() && !RenderContext.isAnyPreview();
        if (shaderPackInUse) {
            return false;
        }
        try {
            RenderSystem.assertOnRenderThread();
            GpuDevice device = RenderSystem.getDevice();
            Minecraft mc = Minecraft.getInstance();
            if (device == null || mc == null) {
                return false;
            }
            var overlayTexture = mc.gameRenderer.overlayTexture();
            var lightmap = mc.gameRenderer.lightmap();
            if (overlayTexture == null || overlayTexture.getTextureView() == null || lightmap == null) {
                return false;
            }
            GltfGpuMesh mesh = getOrBuildMesh(model, sceneIndex, device);
            if (mesh == null) {
                return false;
            }

            List<Blaze3DGltfMeshData.DrawGroup> groups = mesh.data.drawGroups;
            ResolvedGroupDraw[] resolvedDraws = new ResolvedGroupDraw[groups.size()];
            List<GltfModel.Material> materials = model.materials();
            for (int i = 0; i < groups.size(); i++) {
                Blaze3DGltfMeshData.DrawGroup group = groups.get(i);
                GltfModel.Material mat = group.materialIndex() >= 0 && group.materialIndex() < materials.size()
                        ? materials.get(group.materialIndex()) : null;
                GltfMaterialResolver.ResolvedMaterial<Identifier> resolvedMat = materialResolver.apply(mat);
                if (resolvedMat == null) {
                    return false;
                }
                AbstractTexture tex = mc.getTextureManager().getTexture(resolvedMat.texture());
                if (tex == null || tex.getTextureView() == null || tex.getSampler() == null) {
                    return false;
                }
                RenderType submitType = GltfRenderTypes.get(
                        resolvedMat.texture(), resolvedMat.alphaMode(), resolvedMat.doubleSided());
                resolvedDraws[i] = new ResolvedGroupDraw(
                        group, tex.getTextureView(), tex.getSampler(), submitType);
            }

            if (!Blaze3DGltfMeshData.writeBoneMatrices(
                    pose, rootPose.pose(), rootPose.normal(), packedLight, mesh.data, mesh.perFrameBoneBuffer)) {
                return false;
            }
            GpuBufferSlice boneSlice = uploadBones(mesh, device);
            if (boneSlice == null) {
                return false;
            }

            Blaze3DWeightedSkinPipeline.precompile(device);
            Vector4f color = new Vector4f(r, g, b, a);
            var scissor = RenderSystem.getScissorStateForRenderTypeDraws();
            for (ResolvedGroupDraw resolved : resolvedDraws) {
                PreparedGltfDraw draw = new PreparedGltfDraw(
                        mesh,
                        boneSlice,
                        resolved.group(),
                        color,
                        packedOverlay,
                        resolved.textureView(),
                        resolved.sampler(),
                        overlayTexture.getTextureView(),
                        lightmap,
                        scissor);
                if (!VulkanModelFeatureRenderer.trySubmitCustom(collector, resolved.submitType(), draw)) {
                    return false;
                }
            }
            if (REPORTED_WEIGHTED_DRAW.compareAndSet(false, true)) {
                com.micaftic.morpher.YesSteveModel.LOGGER.info(
                        "[SM-GLTF-GPU] weighted Blaze3D skinning active bones={} groups={} vertices={}",
                        mesh.data.boneCount(), groups.size(), mesh.data.vertexCount);
            }
            return true;
        } catch (Throwable failure) {
            if (WARNED_FAILURE.compareAndSet(false, true)) {
                GpuDebugLog.warn("glTF GPU weighted skinning fallback: {}: {}",
                        failure.getClass().getSimpleName(), String.valueOf(failure.getMessage()));
            }
            return false;
        }
    }

    public static void disposeModel(GltfModel model) {
        if (model == null) {
            return;
        }
        GltfGpuMesh removed = MESH_CACHE.remove(model);
        if (removed != null) {
            removed.close();
        }
    }

    private static GltfGpuMesh getOrBuildMesh(GltfModel model, int sceneIndex, GpuDevice device) {
        GltfGpuMesh existing = MESH_CACHE.get(model);
        if (existing != null) {
            return existing.sceneIndex == sceneIndex ? existing : null;
        }
        Blaze3DGltfMeshData data = Blaze3DGltfMeshData.build(model, sceneIndex, Blaze3DBonePages.MAX_BONES_PER_PAGE);
        if (data == null) {
            return null;
        }
        GpuBuffer vertexBuffer = null;
        GpuBuffer indexBuffer = null;
        try {
            vertexBuffer = device.createBuffer(
                    () -> "sparkle_morpher_gltf_vertices",
                    GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST,
                    data.vertices);
            indexBuffer = device.createBuffer(
                    () -> "sparkle_morpher_gltf_indices",
                    GpuBuffer.USAGE_INDEX | GpuBuffer.USAGE_COPY_DST,
                    data.indices);
            GltfGpuMesh built = new GltfGpuMesh(sceneIndex, data, vertexBuffer, indexBuffer);
            MESH_CACHE.put(model, built);
            return built;
        } catch (Throwable failure) {
            if (vertexBuffer != null) vertexBuffer.close();
            if (indexBuffer != null) indexBuffer.close();
            data.release();
            return null;
        }
    }

    private static GpuBufferSlice uploadBones(GltfGpuMesh mesh, GpuDevice device) {
        int byteLen = mesh.data.boneCount() * Blaze3DGltfMeshData.BONE_BYTES;
        ByteBuffer src = mesh.perFrameBoneBuffer.duplicate();
        src.position(0).limit(byteLen);
        if (SmGraphicsBackendDetector.currentBackend() == SmGraphicsBackend.VULKAN) {
            long offset = VulkanBoneArena.allocate(byteLen);
            if (offset < 0L) {
                return null;
            }
            VulkanBoneArena.upload(offset, src);
            return VulkanBoneArena.slice(offset, byteLen);
        }
        return mesh.acquireGlBoneBuffer(device, src, byteLen).slice();
    }

    private record ResolvedGroupDraw(
            Blaze3DGltfMeshData.DrawGroup group,
            GpuTextureView textureView,
            GpuSampler sampler,
            RenderType submitType) {
    }

    private static final class PreparedGltfDraw implements Blaze3DGpuDraw {
        private final GltfGpuMesh mesh;
        private final GpuBufferSlice boneSlice;
        private final Blaze3DGltfMeshData.DrawGroup group;
        private final Vector4f color;
        private final int packedOverlay;
        private final Vector3f modelOffset = new Vector3f();
        private final GpuTextureView texture, overlay, lightmap;
        private final GpuSampler sampler;
        private final com.mojang.blaze3d.systems.ScissorState scissor;

        PreparedGltfDraw(
                GltfGpuMesh mesh,
                GpuBufferSlice boneSlice,
                Blaze3DGltfMeshData.DrawGroup group,
                Vector4f color,
                int packedOverlay,
                GpuTextureView texture,
                GpuSampler sampler,
                GpuTextureView overlay,
                GpuTextureView lightmap,
                com.mojang.blaze3d.systems.ScissorState scissor) {
            this.mesh = mesh;
            this.boneSlice = boneSlice;
            this.group = group;
            this.color = color;
            this.packedOverlay = packedOverlay;
            this.texture = texture;
            this.sampler = sampler;
            this.overlay = overlay;
            this.lightmap = lightmap;
            this.scissor = scissor;
        }

        @Override
        public void prepareView() {
        }

        @Override
        public void draw(RenderTarget target) {
            GpuTextureView colorView = RenderSystem.outputColorTextureOverride != null
                    ? RenderSystem.outputColorTextureOverride : target.getColorTextureView();
            GpuTextureView depthView = !target.useDepth ? null : RenderSystem.outputDepthTextureOverride != null
                    ? RenderSystem.outputDepthTextureOverride : target.getDepthTextureView();
            try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                    () -> "sparkle_morpher_blaze3d_gltf_weighted", colorView, Optional.empty(),
                    depthView, OptionalDouble.empty())) {
                drawInto(pass);
            }
        }

        @Override
        public void drawInto(RenderPass pass) {
            RenderPipeline pipeline = Blaze3DWeightedSkinPipeline.pipeline(group.translucent(), group.doubleSided());
            pass.setPipeline(pipeline);
            if (scissor.enabled()) {
                pass.enableScissor(scissor.x(), scissor.y(), scissor.width(), scissor.height());
            } else {
                pass.disableScissor();
            }
            RenderSystem.bindDefaultUniforms(pass);
            modelOffset.set(packedOverlay, group.alphaCutoff(), 0.0f);
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(
                    RenderSystem.getModelViewMatrixCopy(), color, modelOffset, IDENTITY_MATRIX));
            var clamp = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            pass.bindTexture("Sampler0", texture, sampler);
            pass.bindTexture("Sampler1", overlay, clamp);
            pass.bindTexture("Sampler2", lightmap, clamp);
            pass.setUniform(Blaze3DBoneStorage.NAME, boneSlice);
            pass.setVertexBuffer(0, mesh.vertexBuffer.slice());
            pass.setIndexBuffer(mesh.indexBuffer, IndexType.INT);
            pass.drawIndexed(group.indexCount(), 1, group.firstIndex(), 0, 0);
        }

        @Override
        public void close() {
        }
    }

    private static final class GltfGpuMesh implements AutoCloseable {
        final int sceneIndex;
        final Blaze3DGltfMeshData data;
        final GpuBuffer vertexBuffer;
        final GpuBuffer indexBuffer;
        final ByteBuffer perFrameBoneBuffer;
        private final GpuBuffer[] glBoneRing = new GpuBuffer[Blaze3DModelMesh.GL_BONE_RING];
        private int glCursor;
        private boolean closed;

        GltfGpuMesh(int sceneIndex, Blaze3DGltfMeshData data, GpuBuffer vertexBuffer, GpuBuffer indexBuffer) {
            this.sceneIndex = sceneIndex;
            this.data = data;
            this.vertexBuffer = vertexBuffer;
            this.indexBuffer = indexBuffer;
            int boneBytes = Math.multiplyExact(data.boneCount(), Blaze3DGltfMeshData.BONE_BYTES);
            this.perFrameBoneBuffer = MemoryUtil.memAlloc(boneBytes).order(ByteOrder.nativeOrder());
            ResourceLifecycleStats.onDirectBufferAllocated(null, boneBytes);
        }

        GpuBuffer acquireGlBoneBuffer(GpuDevice device, ByteBuffer boneBytes, int byteLen) {
            int slot = glCursor;
            glCursor = (glCursor + 1) % glBoneRing.length;
            GpuBuffer existing = glBoneRing[slot];
            if (existing == null) {
                existing = device.createBuffer(() -> "spm-gltf-bone-gl", Blaze3DBoneStorage.bufferUsage(), boneBytes);
                glBoneRing[slot] = existing;
            } else {
                CommandEncoder encoder = device.createCommandEncoder();
                encoder.writeToBuffer(existing.slice(0, byteLen), boneBytes);
            }
            return existing;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            data.release();
            vertexBuffer.close();
            indexBuffer.close();
            ResourceLifecycleStats.onDirectBufferFreed(null, perFrameBoneBuffer.capacity());
            MemoryUtil.memFree(perFrameBoneBuffer);
            for (int i = 0; i < glBoneRing.length; i++) {
                if (glBoneRing[i] != null) {
                    glBoneRing[i].close();
                    glBoneRing[i] = null;
                }
            }
        }
    }
}
