package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.RenderContext;
import com.micaftic.morpher.client.renderer.gltf.GltfMaterialResolver;
import com.micaftic.morpher.client.renderer.gltf.GltfRenderTypes;
import com.micaftic.morpher.core.compat.oculus.OculusCompat;
import com.micaftic.morpher.resource.gltf.GltfModel;
import com.micaftic.morpher.resource.gltf.GltfSceneEvaluator;
import com.micaftic.morpher.util.ResourceLifecycleStats;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.CommandEncoder;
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
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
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
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Blaze3D 26.1.2 OpenGL GPU weighted skinning path for glTF models.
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
            PoseStack poseStack,
            Function<GltfModel.Material, GltfMaterialResolver.ResolvedMaterial<Identifier>> materialResolver,
            int packedLight,
            int packedOverlay,
            float r, float g, float b, float a) {
        if (DISABLED || collector == null || model == null || pose == null || poseStack == null || materialResolver == null) {
            return false;
        }
        if (pose.hasCoreMorphVertices() || !Blaze3DRenderPath.isEnabled()) {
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
            OverlayTexture overlayTexture = mc.gameRenderer.overlayTexture();
            GpuTextureView overlayView = overlayTexture == null ? null : overlayTexture.getTextureView();
            GpuTextureView lightmap = mc.gameRenderer.lightmap();
            GpuSampler clamp = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            if (overlayView == null || lightmap == null || clamp == null) {
                return false;
            }
            GltfGpuMesh mesh = getOrBuildMesh(model, sceneIndex, device);
            if (mesh == null) {
                return false;
            }
            if (mesh.vertexBuffer.isClosed() || mesh.indexBuffer.isClosed()) {
                disposeModel(model);
                mesh = getOrBuildMesh(model, sceneIndex, device);
                if (mesh == null) {
                    return false;
                }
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
                GpuTextureView texView = tex == null ? null : tex.getTextureView();
                GpuSampler texSampler = tex == null ? null : tex.getSampler();
                if (texSampler == null) {
                    texSampler = RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST);
                }
                if (texView == null || texSampler == null) {
                    return false;
                }
                RenderType submitType = GltfRenderTypes.get(
                        resolvedMat.texture(), resolvedMat.alphaMode(), resolvedMat.doubleSided());
                resolvedDraws[i] = new ResolvedGroupDraw(group, texView, texSampler, submitType);
            }

            PoseStack.Pose rootPose = poseStack.last();
            if (!Blaze3DGltfMeshData.writeBoneMatrices(
                    pose, rootPose.pose(), rootPose.normal(), packedLight, mesh.data, mesh.perFrameBoneBuffer)) {
                return false;
            }
            int byteLen = mesh.data.boneCount() * Blaze3DGltfMeshData.BONE_BYTES;
            ByteBuffer src = mesh.perFrameBoneBuffer.duplicate();
            src.position(0).limit(byteLen);
            GpuBufferSlice boneSlice = mesh.acquireGlBoneBuffer(device, src, byteLen).slice();
            Blaze3DWeightedSkinPipeline.precompile(device);

            final GltfGpuMesh finalMesh = mesh;
            for (ResolvedGroupDraw resolved : resolvedDraws) {
                int order = resolved.group().translucent() ? 1 : 0;
                collector.order(order).submitCustomGeometry(poseStack, resolved.submitType(), (submittedPose, ignored) -> {
                    ScissorState scissor = RenderSystem.getScissorStateForRenderTypeDraws();
                    Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix());
                    GpuBufferSlice dynamicTransform = RenderSystem.getDynamicUniforms().writeTransform(
                            modelView,
                            new Vector4f(r, g, b, a),
                            new Vector3f(packedOverlay, resolved.group().alphaCutoff(), 0.0f),
                            IDENTITY_MATRIX);
                    Blaze3DRenderPath.enqueueDraw(
                            resolved.group().translucent(),
                            new PreparedGltfDraw(
                                    finalMesh,
                                    boneSlice,
                                    resolved.group(),
                                    dynamicTransform,
                                    resolved.textureView(),
                                    resolved.sampler(),
                                    overlayView,
                                    lightmap,
                                    clamp,
                                    scissor != null && scissor.enabled(),
                                    scissor == null ? 0 : scissor.x(),
                                    scissor == null ? 0 : scissor.y(),
                                    scissor == null ? 0 : scissor.width(),
                                    scissor == null ? 0 : scissor.height()));
                });
            }
            if (REPORTED_WEIGHTED_DRAW.compareAndSet(false, true)) {
                com.micaftic.morpher.YesSteveModel.LOGGER.info(
                        "[SM-GLTF-GPU] 26.1.2 weighted Blaze3D skinning active bones={} groups={} vertices={}",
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
        private final GpuBufferSlice dynamicTransform;
        private final GpuTextureView texture, overlay, lightmap;
        private final GpuSampler sampler, clamp;
        private final boolean scissorEnabled;
        private final int scissorX, scissorY, scissorWidth, scissorHeight;

        PreparedGltfDraw(
                GltfGpuMesh mesh,
                GpuBufferSlice boneSlice,
                Blaze3DGltfMeshData.DrawGroup group,
                GpuBufferSlice dynamicTransform,
                GpuTextureView texture,
                GpuSampler sampler,
                GpuTextureView overlay,
                GpuTextureView lightmap,
                GpuSampler clamp,
                boolean scissorEnabled,
                int scissorX, int scissorY, int scissorWidth, int scissorHeight) {
            this.mesh = mesh;
            this.boneSlice = boneSlice;
            this.group = group;
            this.dynamicTransform = dynamicTransform;
            this.texture = texture;
            this.sampler = sampler;
            this.overlay = overlay;
            this.lightmap = lightmap;
            this.clamp = clamp;
            this.scissorEnabled = scissorEnabled;
            this.scissorX = scissorX;
            this.scissorY = scissorY;
            this.scissorWidth = scissorWidth;
            this.scissorHeight = scissorHeight;
        }

        @Override
        public boolean drawInto(RenderPass pass) {
            if (group.indexCount() <= 0 || mesh.vertexBuffer.isClosed() || mesh.indexBuffer.isClosed()) {
                return false;
            }
            RenderPipeline pipeline = Blaze3DWeightedSkinPipeline.pipeline(group.translucent(), group.doubleSided());
            pass.setPipeline(pipeline);
            if (scissorEnabled && scissorWidth > 0 && scissorHeight > 0) {
                pass.enableScissor(scissorX, scissorY, scissorWidth, scissorHeight);
            } else {
                pass.disableScissor();
            }
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", dynamicTransform);
            pass.bindTexture("Sampler0", texture, sampler);
            pass.bindTexture("Sampler1", overlay, clamp);
            pass.bindTexture("Sampler2", lightmap, clamp);
            pass.setUniform(Blaze3DBoneStorage.NAME, boneSlice);
            pass.setVertexBuffer(0, mesh.vertexBuffer);
            pass.setIndexBuffer(mesh.indexBuffer, VertexFormat.IndexType.INT);
            pass.drawIndexed(0, group.firstIndex(), group.indexCount(), 1);
            return true;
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
            if (existing == null || existing.isClosed()) {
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
