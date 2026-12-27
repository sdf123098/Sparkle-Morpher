package com.micaftic.morpher.client.render;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.renderer.ModelPreviewRenderer;
import com.micaftic.morpher.config.GeneralConfig;
import com.micaftic.morpher.core.acceleration.AccelerationCapability;
import com.micaftic.morpher.core.compat.oculus.OculusCompat;
import com.micaftic.morpher.core.compat.optifine.OptiFineDetector;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.core.gpu.GpuCapability;
import com.micaftic.morpher.core.render.RenderBackend;
import com.micaftic.morpher.core.vector.JdkVectorModelMath;
import com.micaftic.morpher.core.vector.VectorApiCapability;
import com.micaftic.morpher.util.log.ChatLogger;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.spm.core.acceleration.CpuComputeProvider;
import dev.spm.core.api.BoneMatrices;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.VertexBatch;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates model rendering across OpenGL GPU, {@code spm-core} Rust SIMD, and pure-Java backends.
 */
public class ModelRendererBridge {
    private static final int FULL_BRIGHT_LIGHT = 0xF000F0;
    private static final boolean FORCE_CORE_NATIVE_RIGID = Boolean.getBoolean("spm.force.core.native.rigid");
    private static final AtomicBoolean LOGGED_NATIVE_RIGID_BYPASS = new AtomicBoolean(false);

    public enum BoneRenderPass {
        ALL,
        NON_GLOW,
        GLOW
    }

    private static final Matrix4f projectionModelViewMatrix = new Matrix4f();
    private static final ThreadLocal<RenderScratch> FALLBACK_SCRATCH = ThreadLocal.withInitial(RenderScratch::new);
    private static final ThreadLocal<int[]> PREVIEW_BACKEND_COUNTS = ThreadLocal.withInitial(() -> new int[2]);
    private static final AtomicBoolean SIMD_PREVIEW_FALLBACK_LOGGED = new AtomicBoolean(false);
    private static final AtomicBoolean NATIVE_CACHE_FAIL_LOGGED = new AtomicBoolean(false);
    private static final AtomicBoolean GPU_UNAVAILABLE_LOGGED = new AtomicBoolean(false);

    public static void beginPreviewFrame() {
        int[] counts = PREVIEW_BACKEND_COUNTS.get();
        counts[0] = 0;
        counts[1] = 0;
    }

    public static boolean wasPreviewGpuRendered() {
        int[] counts = PREVIEW_BACKEND_COUNTS.get();
        return counts[0] > 0 && counts[1] == 0;
    }

    public static int getPreviewGpuPassCount() {
        return PREVIEW_BACKEND_COUNTS.get()[0];
    }

    public static int getPreviewFallbackPassCount() {
        return PREVIEW_BACKEND_COUNTS.get()[1];
    }

    private static boolean canUsePreviewGpu(BoneRenderPass boneRenderPass,
                                             net.minecraft.resources.ResourceLocation textureLocation) {
        return boneRenderPass == BoneRenderPass.ALL
                && textureLocation != null
                && AccelerationCapability.canBuildGpuMesh()
                && !ConfigPolicies.render().useCompatibilityRenderer()
                && ConfigPolicies.render().useGpuRenderer()
                && !OculusCompat.isShaderPackInUse()
                && GpuCapability.isAvailable();
    }

    public static void renderMesh(VertexConsumer buffer, PoseStack.Pose pose, BuiltModel model, float[] boneParams, float[] stateBuffer, int textureIndex, int renderPartMask, int packedLight, int packedOverlay, float red, float green, float blue, float alpha) {
        renderMesh(buffer, pose, model, boneParams, stateBuffer, textureIndex, renderPartMask, packedLight, packedOverlay, red, green, blue, alpha, null);
    }

    public static void renderMesh(VertexConsumer buffer, PoseStack.Pose pose, BuiltModel model, float[] boneParams, float[] stateBuffer, int textureIndex, int renderPartMask, int packedLight, int packedOverlay, float red, float green, float blue, float alpha, net.minecraft.resources.ResourceLocation textureLocation) {
        renderMeshPass(buffer, pose, model, boneParams, stateBuffer, textureIndex, renderPartMask,
                packedLight, packedOverlay, red, green, blue, alpha, textureLocation, BoneRenderPass.ALL);
    }

    public static void renderMeshPass(VertexConsumer buffer, PoseStack.Pose pose, BuiltModel model,
            float[] boneParams, float[] stateBuffer, int textureIndex, int renderPartMask,
            int packedLight, int packedOverlay, float red, float green, float blue, float alpha,
            net.minecraft.resources.ResourceLocation textureLocation, BoneRenderPass boneRenderPass) {
        OculusCompat.updatePBRState();
        RenderSystem.getProjectionMatrix().mul(RenderSystem.getModelViewMatrix(), projectionModelViewMatrix);
        boolean isPreview = ModelPreviewRenderer.isPreview() || RenderContext.isGuiPreview();

        if (isPreview) {
            RenderBackend.RenderRequest previewRequest = new RenderBackend.RenderRequest(
                    buffer, pose, projectionModelViewMatrix, model, boneParams, stateBuffer,
                    textureIndex, renderPartMask, FULL_BRIGHT_LIGHT, packedOverlay,
                    red, green, blue, alpha, textureLocation, model.isTranslucentTexture(textureIndex),
                    true, true, boneRenderPass);
            if (canUsePreviewGpu(boneRenderPass, textureLocation)
                    && RenderBackends.gpu().tryRender(previewRequest)) {
                PREVIEW_BACKEND_COUNTS.get()[0]++;
                return;
            }
            PREVIEW_BACKEND_COUNTS.get()[1]++;
            com.micaftic.morpher.core.render.NativeSimdPolicy previewNativePolicy = ConfigPolicies.graphics().nativeSimdPolicy();
            if (boneRenderPass == BoneRenderPass.ALL
                    && previewNativePolicy == com.micaftic.morpher.core.render.NativeSimdPolicy.AGGRESSIVE
                    && AccelerationCapability.canRenderSimd()
                    && !ConfigPolicies.render().useCompatibilityRenderer()) {
                if (RenderBackends.simd().tryRender(previewRequest)) {
                    return;
                }
                logPreviewSimdFallbackOnce();
            }
            renderModel(
                    buffer, pose, projectionModelViewMatrix, OptiFineDetector.isOptifinePresent(),
                    model, boneParams, stateBuffer, textureIndex, renderPartMask,
                    FULL_BRIGHT_LIGHT, packedOverlay, red, green, blue, alpha, true, boneRenderPass
            );
            return;
        }

        boolean useGpuRenderer = !isPreview
                && boneRenderPass == BoneRenderPass.ALL
                && textureLocation != null
                && AccelerationCapability.canBuildGpuMesh()
                && !ConfigPolicies.render().useCompatibilityRenderer()
                && ConfigPolicies.render().useGpuRenderer()
                && !OculusCompat.isShaderPackInUse();

        RenderBackend.RenderRequest request = new RenderBackend.RenderRequest(
                buffer, pose, projectionModelViewMatrix, model, boneParams, stateBuffer,
                textureIndex, renderPartMask, packedLight, packedOverlay,
                red, green, blue, alpha, textureLocation, model.isTranslucentTexture(textureIndex),
                isPreview, OptiFineDetector.isOptifinePresent(), boneRenderPass);
        if (useGpuRenderer) {
            if (!GpuCapability.isAvailable()) {
                if (GPU_UNAVAILABLE_LOGGED.compareAndSet(false, true)) {
                    ChatLogger.INSTANCE.logFormatted("Disabled GPU renderer for: " + GpuCapability.getReason());
                }
                try {
                    if (GeneralConfig.USE_GPU_RENDERER != null) {
                        GeneralConfig.USE_GPU_RENDERER.set(false);
                    }
                } catch (Exception ignored) {
                }
            } else if (RenderBackends.gpu().tryRender(request)) {
                return;
            }
        }
        com.micaftic.morpher.core.render.NativeSimdPolicy nativePolicy = ConfigPolicies.graphics().nativeSimdPolicy();
        if (nativePolicy != com.micaftic.morpher.core.render.NativeSimdPolicy.OFF
                && boneRenderPass == BoneRenderPass.ALL
                && AccelerationCapability.canRenderSimd() && !ConfigPolicies.render().useCompatibilityRenderer()) {
            if (RenderBackends.simd().tryRender(request)) {
                return;
            }
        }
        RenderBackends.java().tryRender(request);
    }

    public static void renderModel(
            VertexConsumer vertexConsumer, PoseStack.Pose pose, Matrix4f projectionModelViewMatrix,
            boolean isCompatMode, BuiltModel mesh, float[] boneParams, float[] stateBuffer,
            int textureIndex, int renderPartMask, int packedLight, int packedOverlay,
            float r, float g, float b, float a, boolean isPreview) {
        renderModel(vertexConsumer, pose, projectionModelViewMatrix, isCompatMode, mesh,
                boneParams, stateBuffer, textureIndex, renderPartMask, packedLight, packedOverlay,
                r, g, b, a, isPreview, BoneRenderPass.ALL);
    }

    public static void renderModel(
            VertexConsumer vertexConsumer, PoseStack.Pose pose, Matrix4f projectionModelViewMatrix,
            boolean isCompatMode, BuiltModel mesh, float[] boneParams, float[] stateBuffer,
            int textureIndex, int renderPartMask, int packedLight, int packedOverlay,
            float r, float g, float b, float a, boolean isPreview, BoneRenderPass boneRenderPass) {

        if (mesh.bakedBones == null || mesh.bakedBones.isEmpty()) return;
        int boneCount = mesh.bakedBones.size();
        RenderScratch scratch = FALLBACK_SCRATCH.get();
        boolean javaVectorRequested = ConfigPolicies.isExperimentalJavaVectorRenderer();
        VectorApiCapability.warnIfRequested(javaVectorRequested);
        boolean useJavaVector = javaVectorRequested && VectorApiCapability.isAvailable();

        com.micaftic.morpher.core.gpu.SpmCoreBoneMatrixWriter.EvaluatedBones evaluated =
                com.micaftic.morpher.core.gpu.SpmCoreBoneMatrixWriter.evaluateForCpuRender(
                        mesh, boneParams, stateBuffer);
        if (evaluated == null) {
            return;
        }
        float[] transforms = evaluated.transforms;
        float[] normals = evaluated.normals;
        boolean[] boneVisible = evaluated.visible;

        int[] renderBoneOrder = mesh.getPartMaskBoneRenderOrder(renderPartMask);
        if (renderBoneOrder == null || renderBoneOrder.length == 0) {
            renderBoneOrder = scratch.fallbackRenderOrder(boneCount);
        }

        Matrix4f rootPoseMat = pose.pose();
        Matrix3f rootNormalMC = pose.normal();
        float r00 = rootPoseMat.m00(), r01 = rootPoseMat.m01(), r02 = rootPoseMat.m02(), r03 = rootPoseMat.m03();
        float r10 = rootPoseMat.m10(), r11 = rootPoseMat.m11(), r12 = rootPoseMat.m12(), r13 = rootPoseMat.m13();
        float r20 = rootPoseMat.m20(), r21 = rootPoseMat.m21(), r22 = rootPoseMat.m22(), r23 = rootPoseMat.m23();
        float r30 = rootPoseMat.m30(), r31 = rootPoseMat.m31(), r32 = rootPoseMat.m32(), r33 = rootPoseMat.m33();
        boolean affineRoot = r03 == 0.0f && r13 == 0.0f && r23 == 0.0f && r33 == 1.0f;

        float rn00 = rootNormalMC.m00(), rn01 = rootNormalMC.m01(), rn02 = rootNormalMC.m02();
        float rn10 = rootNormalMC.m10(), rn11 = rootNormalMC.m11(), rn12 = rootNormalMC.m12();
        float rn20 = rootNormalMC.m20(), rn21 = rootNormalMC.m21(), rn22 = rootNormalMC.m22();

        float[] vectorX = scratch.vectorX;
        float[] vectorY = scratch.vectorY;
        float[] vectorZ = scratch.vectorZ;
        boolean allowBackfaceCull = !ConfigPolicies.disableModelFaceCulling();
        int packedColor = packArgb(a, r, g, b);
        boolean allowEmissiveNormalOverride = isPreview || !OculusCompat.isShaderPackInUse();
        float emissiveNx = isPreview ? 0.0f : 0.1617f;
        float emissiveNy = isPreview ? -1.0f : 0.8085f;
        float emissiveNz = isPreview ? 0.0f : -0.5659f;

        for (int orderIndex = 0; orderIndex < renderBoneOrder.length; orderIndex++) {
            int i = renderBoneOrder[orderIndex];
            if (i < 0 || i >= boneCount || !boneVisible[i]) {
                continue;
            }
            BuiltModel.BakedBone bone = mesh.bakedBones.get(i);
            boolean boneGlow = com.micaftic.morpher.core.gpu.SpmCoreBoneMatrixWriter.isBoneGlowing(bone, i, stateBuffer);
            if (boneRenderPass == BoneRenderPass.GLOW && !boneGlow
                    || boneRenderPass == BoneRenderPass.NON_GLOW && boneGlow) {
                continue;
            }
            if (renderPartMask != 0 && bone.partMask != renderPartMask && bone.partMask != 3) {
                continue;
            }
            if (bone.cubes.isEmpty()) {
                continue;
            }

            int mOff = i * 16;
            float l00 = transforms[mOff],     l01 = transforms[mOff + 1],  l02 = transforms[mOff + 2];
            float l10 = transforms[mOff + 4], l11 = transforms[mOff + 5],  l12 = transforms[mOff + 6];
            float l20 = transforms[mOff + 8], l21 = transforms[mOff + 9],  l22 = transforms[mOff + 10];
            float l30 = transforms[mOff + 12], l31 = transforms[mOff + 13], l32 = transforms[mOff + 14];

            float m00 = r00 * l00 + r10 * l01 + r20 * l02;
            float m01 = r01 * l00 + r11 * l01 + r21 * l02;
            float m02 = r02 * l00 + r12 * l01 + r22 * l02;

            float m10 = r00 * l10 + r10 * l11 + r20 * l12;
            float m11 = r01 * l10 + r11 * l11 + r21 * l12;
            float m12 = r02 * l10 + r12 * l11 + r22 * l12;

            float m20 = r00 * l20 + r10 * l21 + r20 * l22;
            float m21 = r01 * l20 + r11 * l21 + r21 * l22;
            float m22 = r02 * l20 + r12 * l21 + r22 * l22;

            float m30 = r00 * l30 + r10 * l31 + r20 * l32 + r30;
            float m31 = r01 * l30 + r11 * l31 + r21 * l32 + r31;
            float m32 = r02 * l30 + r12 * l31 + r22 * l32 + r32;

            int nOff = i * 9;
            float ln00 = normals[nOff],     ln01 = normals[nOff + 1], ln02 = normals[nOff + 2];
            float ln10 = normals[nOff + 3], ln11 = normals[nOff + 4], ln12 = normals[nOff + 5];
            float ln20 = normals[nOff + 6], ln21 = normals[nOff + 7], ln22 = normals[nOff + 8];

            float n00 = rn00 * ln00 + rn10 * ln01 + rn20 * ln02;
            float n01 = rn01 * ln00 + rn11 * ln01 + rn21 * ln02;
            float n02 = rn02 * ln00 + rn12 * ln01 + rn22 * ln02;

            float n10 = rn00 * ln10 + rn10 * ln11 + rn20 * ln12;
            float n11 = rn01 * ln10 + rn11 * ln11 + rn21 * ln12;
            float n12 = rn02 * ln10 + rn12 * ln11 + rn22 * ln12;

            float n20 = rn00 * ln20 + rn10 * ln21 + rn20 * ln22;
            float n21 = rn01 * ln20 + rn11 * ln21 + rn21 * ln22;
            float n22 = rn02 * ln20 + rn12 * ln21 + rn22 * ln22;

            int currentPackedLight = isPreview ? FULL_BRIGHT_LIGHT
                    : com.micaftic.morpher.core.gpu.SpmCoreBoneMatrixWriter.resolveBonePackedLight(
                            bone, i, stateBuffer, packedLight, false);
            boolean neutralizeNormal = boneGlow && allowEmissiveNormalOverride;

            boolean orthonormalNormals = neutralizeNormal
                    || (Math.abs((n00 * n00 + n01 * n01 + n02 * n02) - 1.0f) < 1.0e-3f
                    && Math.abs((n10 * n10 + n11 * n11 + n12 * n12) - 1.0f) < 1.0e-3f
                    && Math.abs((n20 * n20 + n21 * n21 + n22 * n22) - 1.0f) < 1.0e-3f
                    && Math.abs(n00 * n10 + n01 * n11 + n02 * n12) < 1.0e-3f
                    && Math.abs(n00 * n20 + n01 * n21 + n02 * n22) < 1.0e-3f
                    && Math.abs(n10 * n20 + n11 * n21 + n12 * n22) < 1.0e-3f);

            if (allowBackfaceCull && hasCullableCube(bone)) {
                float det = m00 * (m11 * m22 - m12 * m21)
                        - m10 * (m01 * m22 - m02 * m21)
                        + m20 * (m01 * m12 - m02 * m11);
                float detSign = det < 0.0f ? -1.0f : 1.0f;
                for (int c = 0, cn = bone.cubes.size(); c < cn; c++) {
                    BuiltModel.BakedCube cube = bone.cubes.get(c);
                    boolean cullCube = cube.cullable;
                    java.util.List<BuiltModel.BakedQuad> quads = cube.quads;
                    for (int q = 0, qn = quads.size(); q < qn; q++) {
                        BuiltModel.BakedQuad quad = quads.get(q);
                        float[] pos = quad.packedPositions;
                        float qx0 = pos[0], qy0 = pos[1], qz0 = pos[2];
                        float vx0 = m00 * qx0 + m10 * qy0 + m20 * qz0 + m30;
                        float vy0 = m01 * qx0 + m11 * qy0 + m21 * qz0 + m31;
                        float vz0 = m02 * qx0 + m12 * qy0 + m22 * qz0 + m32;
                        float qx1 = pos[3], qy1 = pos[4], qz1 = pos[5];
                        float vx1 = m00 * qx1 + m10 * qy1 + m20 * qz1 + m30;
                        float vy1 = m01 * qx1 + m11 * qy1 + m21 * qz1 + m31;
                        float vz1 = m02 * qx1 + m12 * qy1 + m22 * qz1 + m32;
                        float qx2 = pos[6], qy2 = pos[7], qz2 = pos[8];
                        float vx2 = m00 * qx2 + m10 * qy2 + m20 * qz2 + m30;
                        float vy2 = m01 * qx2 + m11 * qy2 + m21 * qz2 + m31;
                        float vz2 = m02 * qx2 + m12 * qy2 + m22 * qz2 + m32;
                        if (cullCube && !quad.translucent && isBackfaceCulled(
                                vx0, vy0, vz0, vx1, vy1, vz1, vx2, vy2, vz2, detSign, isPreview)) {
                            continue;
                        }
                        float nx, ny, nz;
                        if (neutralizeNormal) {
                            nx = emissiveNx;
                            ny = emissiveNy;
                            nz = emissiveNz;
                        } else {
                            float qnx = quad.normalX, qny = quad.normalY, qnz = quad.normalZ;
                            nx = n00 * qnx + n10 * qny + n20 * qnz;
                            ny = n01 * qnx + n11 * qny + n21 * qnz;
                            nz = n02 * qnx + n12 * qny + n22 * qnz;
                            if (!orthonormalNormals) {
                                float lenSq = nx * nx + ny * ny + nz * nz;
                                if (lenSq > 0.0f) {
                                    float invLen = org.joml.Math.invsqrt(lenSq);
                                    nx *= invLen;
                                    ny *= invLen;
                                    nz *= invLen;
                                }
                            }
                        }
                        float[] uvs = quad.packedUvs;
                        float qx3 = pos[9], qy3 = pos[10], qz3 = pos[11];
                        emitVertex(vertexConsumer, vx0, vy0, vz0, packedColor, uvs[0], uvs[1], packedOverlay, currentPackedLight, nx, ny, nz);
                        emitVertex(vertexConsumer, vx1, vy1, vz1, packedColor, uvs[2], uvs[3], packedOverlay, currentPackedLight, nx, ny, nz);
                        emitVertex(vertexConsumer, vx2, vy2, vz2, packedColor, uvs[4], uvs[5], packedOverlay, currentPackedLight, nx, ny, nz);
                        emitVertex(vertexConsumer,
                                m00 * qx3 + m10 * qy3 + m20 * qz3 + m30,
                                m01 * qx3 + m11 * qy3 + m21 * qz3 + m31,
                                m02 * qx3 + m12 * qy3 + m22 * qz3 + m32,
                                packedColor, uvs[6], uvs[7], packedOverlay, currentPackedLight, nx, ny, nz);
                    }
                }
                continue;
            }

            BuiltModel.BakedQuad[] flatQuads = bone.getOrBuildFlatQuads();
            int quadCount = flatQuads.length;
            if (useJavaVector && affineRoot) {
                for (int q = 0; q < quadCount; q++) {
                    BuiltModel.BakedQuad quad = flatQuads[q];
                    float nx, ny, nz;
                    if (neutralizeNormal) {
                        nx = emissiveNx;
                        ny = emissiveNy;
                        nz = emissiveNz;
                    } else {
                        float qnx = quad.normalX, qny = quad.normalY, qnz = quad.normalZ;
                        nx = n00 * qnx + n10 * qny + n20 * qnz;
                        ny = n01 * qnx + n11 * qny + n21 * qnz;
                        nz = n02 * qnx + n12 * qny + n22 * qnz;
                        if (!orthonormalNormals) {
                            float lenSq = nx * nx + ny * ny + nz * nz;
                            if (lenSq > 0.0f) {
                                float invLen = org.joml.Math.invsqrt(lenSq);
                                nx *= invLen;
                                ny *= invLen;
                                nz *= invLen;
                            }
                        }
                    }
                    float[] uvs = quad.packedUvs;
                    JdkVectorModelMath.transformQuadPositions(
                            quad,
                            m00, m10, m20, m30,
                            m01, m11, m21, m31,
                            m02, m12, m22, m32,
                            vectorX, vectorY, vectorZ);
                    emitVertex(vertexConsumer, vectorX[0], vectorY[0], vectorZ[0], packedColor, uvs[0], uvs[1], packedOverlay, currentPackedLight, nx, ny, nz);
                    emitVertex(vertexConsumer, vectorX[1], vectorY[1], vectorZ[1], packedColor, uvs[2], uvs[3], packedOverlay, currentPackedLight, nx, ny, nz);
                    emitVertex(vertexConsumer, vectorX[2], vectorY[2], vectorZ[2], packedColor, uvs[4], uvs[5], packedOverlay, currentPackedLight, nx, ny, nz);
                    emitVertex(vertexConsumer, vectorX[3], vectorY[3], vectorZ[3], packedColor, uvs[6], uvs[7], packedOverlay, currentPackedLight, nx, ny, nz);
                }
            } else {
                for (int q = 0; q < quadCount; q++) {
                    BuiltModel.BakedQuad quad = flatQuads[q];
                    float nx, ny, nz;
                    if (neutralizeNormal) {
                        nx = emissiveNx;
                        ny = emissiveNy;
                        nz = emissiveNz;
                    } else {
                        float qnx = quad.normalX, qny = quad.normalY, qnz = quad.normalZ;
                        nx = n00 * qnx + n10 * qny + n20 * qnz;
                        ny = n01 * qnx + n11 * qny + n21 * qnz;
                        nz = n02 * qnx + n12 * qny + n22 * qnz;
                        if (!orthonormalNormals) {
                            float lenSq = nx * nx + ny * ny + nz * nz;
                            if (lenSq > 0.0f) {
                                float invLen = org.joml.Math.invsqrt(lenSq);
                                nx *= invLen;
                                ny *= invLen;
                                nz *= invLen;
                            }
                        }
                    }
                    float[] uvs = quad.packedUvs;
                    float[] pos = quad.packedPositions;
                    float qx0 = pos[0], qy0 = pos[1], qz0 = pos[2];
                    emitVertex(vertexConsumer,
                            m00 * qx0 + m10 * qy0 + m20 * qz0 + m30,
                            m01 * qx0 + m11 * qy0 + m21 * qz0 + m31,
                            m02 * qx0 + m12 * qy0 + m22 * qz0 + m32,
                            packedColor, uvs[0], uvs[1], packedOverlay, currentPackedLight, nx, ny, nz);
                    float qx1 = pos[3], qy1 = pos[4], qz1 = pos[5];
                    emitVertex(vertexConsumer,
                            m00 * qx1 + m10 * qy1 + m20 * qz1 + m30,
                            m01 * qx1 + m11 * qy1 + m21 * qz1 + m31,
                            m02 * qx1 + m12 * qy1 + m22 * qz1 + m32,
                            packedColor, uvs[2], uvs[3], packedOverlay, currentPackedLight, nx, ny, nz);
                    float qx2 = pos[6], qy2 = pos[7], qz2 = pos[8];
                    emitVertex(vertexConsumer,
                            m00 * qx2 + m10 * qy2 + m20 * qz2 + m30,
                            m01 * qx2 + m11 * qy2 + m21 * qz2 + m31,
                            m02 * qx2 + m12 * qy2 + m22 * qz2 + m32,
                            packedColor, uvs[4], uvs[5], packedOverlay, currentPackedLight, nx, ny, nz);
                    float qx3 = pos[9], qy3 = pos[10], qz3 = pos[11];
                    emitVertex(vertexConsumer,
                            m00 * qx3 + m10 * qy3 + m20 * qz3 + m30,
                            m01 * qx3 + m11 * qy3 + m21 * qz3 + m31,
                            m02 * qx3 + m12 * qy3 + m22 * qz3 + m32,
                            packedColor, uvs[6], uvs[7], packedOverlay, currentPackedLight, nx, ny, nz);
                }
            }
        }
    }

    private static boolean hasCullableCube(BuiltModel.BakedBone bone) {
        for (int c = 0, cn = bone.cubes.size(); c < cn; c++) {
            if (bone.cubes.get(c).cullable) {
                return true;
            }
        }
        return false;
    }

    /**
     * Backface-culling test matching the GPU shaders for CPU/Java fallback draws (including
     * previews and HUD dolls). Flipping by {@code detSign} (sign of the 3x3 determinant of
     * {@code rootPose * boneTransform}) keeps culling accurate under mirrored preview poses
     * (e.g. {@code scale(s, s, -s)}) and negative-scale bones so closed negative-size shells
     * remain culled identically across world, HUD, and preview paths.
     */
    static boolean isBackfaceCulled(float x0, float y0, float z0,
                                    float x1, float y1, float z1,
                                    float x2, float y2, float z2,
                                    float detSign, boolean isPreview) {
        float e1x = x1 - x0, e1y = y1 - y0, e1z = z1 - z0;
        float e2x = x2 - x0, e2y = y2 - y0, e2z = z2 - z0;
        float cz = e1x * e2y - e1y * e2x;
        if (isPreview) {
            return detSign * cz < 0.0f;
        }
        float cx = e1y * e2z - e1z * e2y;
        float cy = e1z * e2x - e1x * e2z;
        return detSign * (cx * x0 + cy * y0 + cz * z0) > 0.0f;
    }

    private static void emitVertex(VertexConsumer vc, float x, float y, float z, int argb, float u, float v, int overlay, int light, float nx, float ny, float nz) {
        vc.vertex(x, y, z,
                ((argb >>> 16) & 0xFF) / 255.0f,
                ((argb >>> 8) & 0xFF) / 255.0f,
                (argb & 0xFF) / 255.0f,
                ((argb >>> 24) & 0xFF) / 255.0f,
                u, v, overlay, light, nx, ny, nz);
    }

    public static boolean nativeRenderModel(
            VertexConsumer vertexConsumer, PoseStack.Pose pose, Matrix4f projectionModelViewMatrix,
            boolean isCompatMode, BuiltModel mesh, float[] boneParams, float[] stateBuffer,
            int textureIndex, int renderPartMask, int packedLight, int packedOverlay,
            float r, float g, float b, float a, boolean isPreview) {

        if (mesh == null || mesh.bakedBones == null || mesh.bakedBones.isEmpty()) {
            logNativeCacheFailOnce();
            return false;
        }
        // Route NATIVE_SIMD draws through zero-allocation host affine/vector renderer by default so
        // users with legacy SAFE/AGGRESSIVE configs avoid spm-core NativeRigidRenderer's ~39x slower staging.
        if (!FORCE_CORE_NATIVE_RIGID) {
            if (LOGGED_NATIVE_RIGID_BYPASS.compareAndSet(false, true)) {
                YesSteveModel.LOGGER.info("[SM-SIMD] NATIVE_SIMD policy routed through zero-allocation host affine/vector path (set -Dspm.force.core.native.rigid=true to force spm-core NativeRigidRenderer staging)");
            }
            renderModel(
                    vertexConsumer, pose, projectionModelViewMatrix, isCompatMode,
                    mesh, boneParams, stateBuffer, textureIndex, renderPartMask,
                    packedLight, packedOverlay, r, g, b, a, isPreview, BoneRenderPass.ALL);
            return true;
        }

        BuiltModel.ComputeCache cache = mesh.ensureComputeCache();
        if (cache == null) {
            logNativeCacheFailOnce();
            return false;
        }
        int[] renderOrder = mesh.getPartMaskBoneRenderOrder(renderPartMask);
        if (renderOrder == null || renderOrder.length == 0) {
            renderOrder = FALLBACK_SCRATCH.get().fallbackRenderOrder(mesh.bakedBones.size());
        }
        BuiltModel.PartBatch partBatch = cache.batchForMask(mesh.bakedBones, renderOrder, renderPartMask);
        if (partBatch == null || partBatch.vertices().vertexCount() == 0) {
            return true;
        }

        try {
            BonePose bonePose = com.micaftic.morpher.core.gpu.SpmCoreBoneMatrixWriter.toBonePose(mesh.bakedBones, boneParams, stateBuffer);
            CpuComputeProvider provider = AccelerationCapability.computeProvider();
            BoneMatrices matrices = provider.evaluateBones(cache.skeleton, bonePose);

            com.micaftic.morpher.core.gpu.SpmCoreBoneMatrixWriter.updateLocatorStateBuffer(
                    mesh.bakedBones, boneParams, matrices, stateBuffer);

            VertexBatch transformed = provider.renderVertices(partBatch.vertices(), matrices);
            int count = transformed.vertexCount();
            float[] pos = transformed.positions();
            float[] norm = transformed.normals();
            int[] origIds = transformed.colorsRgba();
            int[] glow = transformed.glow();
            float[] uvs = partBatch.uvs();

            Matrix4f rootPose = pose.pose();
            Matrix3f rootNormal = pose.normal();
            Vector4f tmpPos = FALLBACK_SCRATCH.get().tempPos;
            Vector3f tmpNorm = FALLBACK_SCRATCH.get().tempNorm;
            int packedColor = packArgb(a, r, g, b);

            boolean allowEmissiveNormalOverride = isPreview || !OculusCompat.isShaderPackInUse();
            float emissiveNx = isPreview ? 0.0f : 0.1617f;
            float emissiveNy = isPreview ? -1.0f : 0.8085f;
            float emissiveNz = isPreview ? 0.0f : -0.5659f;

            for (int i = 0; i < count; i++) {
                int vIdx = origIds[i];
                int p = i * 3;
                tmpPos.set(pos[p], pos[p + 1], pos[p + 2], 1.0f).mul(rootPose);
                boolean glowingVertex = glow[i] != 255;
                int light = (isPreview || glowingVertex) ? FULL_BRIGHT_LIGHT : packedLight;
                float nx, ny, nz;
                if (glowingVertex && allowEmissiveNormalOverride) {
                    nx = emissiveNx;
                    ny = emissiveNy;
                    nz = emissiveNz;
                } else {
                    tmpNorm.set(norm[p], norm[p + 1], norm[p + 2]).mul(rootNormal).normalize();
                    nx = tmpNorm.x();
                    ny = tmpNorm.y();
                    nz = tmpNorm.z();
                }
                emitVertex(vertexConsumer,
                        tmpPos.x(), tmpPos.y(), tmpPos.z(),
                        packedColor,
                        uvs[vIdx * 2], uvs[vIdx * 2 + 1],
                        packedOverlay, light,
                        nx, ny, nz
                );
            }
            return true;
        } catch (Throwable t) {
            YesSteveModel.LOGGER.error("spm-core SIMD vertex computation failed; using Java fallback", t);
            return false;
        }
    }

    private static int packArgb(float a, float r, float g, float b) {
        return ((int) (a * 255) << 24) | ((int) (r * 255) << 16) | ((int) (g * 255) << 8) | (int) (b * 255);
    }

    private static void logPreviewSimdFallbackOnce() {
        if (SIMD_PREVIEW_FALLBACK_LOGGED.compareAndSet(false, true)) {
            YesSteveModel.LOGGER.info("[SM] Preview/overlay SIMD render failed, falling back to Java renderModel");
        }
    }

    private static void logNativeCacheFailOnce() {
        if (NATIVE_CACHE_FAIL_LOGGED.compareAndSet(false, true)) {
            YesSteveModel.LOGGER.info("[SM] nativeRenderModel: compute cache unavailable (empty bakedBones)");
        }
    }

    private static final class RenderScratch {
        private final Vector4f tempPos = new Vector4f();
        private final Vector3f tempNorm = new Vector3f();
        private final float[] vectorX = new float[4];
        private final float[] vectorY = new float[4];
        private final float[] vectorZ = new float[4];
        private int[] allBoneRenderOrder = new int[0];

        private int[] fallbackRenderOrder(int boneCount) {
            if (allBoneRenderOrder.length != boneCount) {
                allBoneRenderOrder = new int[boneCount];
                for (int i = 0; i < boneCount; i++) {
                    allBoneRenderOrder[i] = i;
                }
            }
            return allBoneRenderOrder;
        }
    }
}
