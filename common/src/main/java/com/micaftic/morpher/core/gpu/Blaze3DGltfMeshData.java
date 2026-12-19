package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.resource.gltf.GltfModel;
import com.micaftic.morpher.resource.gltf.GltfSceneEvaluator;
import com.micaftic.morpher.util.ResourceLifecycleStats;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Pure-CPU weighted vertex/index layout and bone-matrix evaluator for GPU glTF skinning.
 *
 * <p>Vertex layout (60 bytes, 4-byte aligned for OpenGL + Vulkan):</p>
 * <ul>
 *   <li>{@code Position} (RGB32_FLOAT, 12B)</li>
 *   <li>{@code UV0} (RG32_FLOAT, 8B)</li>
 *   <li>{@code Color} (RGBA8_UNORM, 4B — primitive color * material.baseColorFactor)</li>
 *   <li>{@code Normal} (RGBA8_SNORM, 4B)</li>
 *   <li>{@code Joints0} (RGBA32_FLOAT, 16B — bone slot indices in SpmBoneStorage)</li>
 *   <li>{@code Weights0} (RGBA32_FLOAT, 16B — 4-influence skin weights)</li>
 * </ul>
 */
public final class Blaze3DGltfMeshData {
    public static final int VERTEX_STRIDE = 60;
    public static final int BONE_BYTES = 144;

    private static final float[] DEFAULT_BASE_COLOR = {1.0f, 1.0f, 1.0f, 1.0f};
    private static final ThreadLocal<MatrixScratch> MATRIX_SCRATCH = ThreadLocal.withInitial(MatrixScratch::new);

    public enum AlphaKind {
        OPAQUE,
        MASK,
        BLEND
    }

    public record DrawGroup(
            int materialIndex,
            AlphaKind alphaKind,
            float alphaCutoff,
            boolean doubleSided,
            int firstIndex,
            int indexCount
    ) {
        public boolean translucent() {
            return alphaKind == AlphaKind.BLEND;
        }
    }

    public record BoneSlot(int nodeIndex, float[] inverseBindMatrix16) {
        public boolean isSkinJoint() {
            return inverseBindMatrix16 != null;
        }
    }

    public final ByteBuffer vertices;
    public final ByteBuffer indices;
    public final int vertexCount;
    public final int indexCount;
    public final List<BoneSlot> boneSlots;
    public final List<DrawGroup> drawGroups;
    public final boolean hasTranslucentDraws;

    private Blaze3DGltfMeshData(
            ByteBuffer vertices,
            ByteBuffer indices,
            int vertexCount,
            int indexCount,
            List<BoneSlot> boneSlots,
            List<DrawGroup> drawGroups) {
        this.vertices = vertices;
        this.indices = indices;
        this.vertexCount = vertexCount;
        this.indexCount = indexCount;
        this.boneSlots = List.copyOf(boneSlots);
        this.drawGroups = List.copyOf(drawGroups);
        boolean anyTranslucent = false;
        for (DrawGroup group : this.drawGroups) {
            if (group.translucent()) {
                anyTranslucent = true;
                break;
            }
        }
        this.hasTranslucentDraws = anyTranslucent;
    }

    public int boneCount() {
        return boneSlots.size();
    }

    public void release() {
        ResourceLifecycleStats.onDirectBufferFreed(null, vertices.capacity());
        ResourceLifecycleStats.onDirectBufferFreed(null, indices.capacity());
        MemoryUtil.memFree(vertices);
        MemoryUtil.memFree(indices);
    }

    /**
     * Builds the unified static mesh and bone-slot plan for {@code sceneIndex},
     * or returns {@code null} when the model is empty, invalid, or exceeds {@code maxBonesPerPage}.
     */
    public static Blaze3DGltfMeshData build(GltfModel model, int sceneIndex, int maxBonesPerPage) {
        if (model == null || maxBonesPerPage <= 0
                || sceneIndex < 0 || sceneIndex >= model.scenes().size()) {
            return null;
        }
        List<GltfModel.Node> nodes = model.nodes();
        GltfModel.Scene scene = model.scenes().get(sceneIndex);
        if (scene.roots().isEmpty()) {
            return null;
        }

        List<PrimitivePlacement> placements = new ArrayList<>();
        collectPlacements(model, scene.roots(), placements, new boolean[nodes.size()]);
        if (placements.isEmpty()) {
            return null;
        }

        List<BoneSlot> boneSlots = new ArrayList<>();
        int[] skinBaseSlots = new int[model.skins().size()];
        Arrays.fill(skinBaseSlots, -1);
        int[] rigidNodeSlots = new int[nodes.size()];
        Arrays.fill(rigidNodeSlots, -1);

        long totalVerticesLong = 0L;
        long totalIndicesLong = 0L;
        for (PrimitivePlacement placement : placements) {
            GltfModel.Primitive prim = placement.primitive;
            int vCount = prim.vertexCount();
            int iCount = prim.indices().length;
            if (vCount <= 0 || iCount <= 0 || iCount % 3 != 0) {
                continue;
            }
            if (!validatePrimitiveData(prim)) {
                return null;
            }
            totalVerticesLong += vCount;
            totalIndicesLong += iCount;

            int skinIndex = placement.node.skinIndex();
            boolean skinned = skinIndex >= 0 && skinIndex < model.skins().size()
                    && prim.joints() != null && prim.weights() != null;
            if (skinned) {
                if (skinBaseSlots[skinIndex] < 0) {
                    GltfModel.Skin skin = model.skins().get(skinIndex);
                    if (skin.joints().isEmpty()) {
                        return null;
                    }
                    skinBaseSlots[skinIndex] = boneSlots.size();
                    float[] invBind = skin.inverseBindMatrices();
                    for (int j = 0; j < skin.joints().size(); j++) {
                        float[] m16 = new float[16];
                        System.arraycopy(invBind, j * 16, m16, 0, 16);
                        boneSlots.add(new BoneSlot(skin.joints().get(j), m16));
                    }
                }
                if (hasAnyZeroWeightVertex(prim) && rigidNodeSlots[placement.nodeIndex] < 0) {
                    rigidNodeSlots[placement.nodeIndex] = boneSlots.size();
                    boneSlots.add(new BoneSlot(placement.nodeIndex, null));
                }
            } else if (rigidNodeSlots[placement.nodeIndex] < 0) {
                rigidNodeSlots[placement.nodeIndex] = boneSlots.size();
                boneSlots.add(new BoneSlot(placement.nodeIndex, null));
            }
            if (boneSlots.size() > maxBonesPerPage) {
                return null;
            }
        }

        if (totalVerticesLong == 0L || totalIndicesLong == 0L || boneSlots.isEmpty()) {
            return null;
        }
        long vertexBytes = totalVerticesLong * VERTEX_STRIDE;
        long indexBytes = totalIndicesLong * Integer.BYTES;
        if (vertexBytes > Integer.MAX_VALUE || indexBytes > Integer.MAX_VALUE) {
            return null;
        }

        // Order opaque/cutout primitives before translucent blend primitives.
        List<PrimitivePlacement> opaqueOrder = new ArrayList<>(placements.size());
        List<PrimitivePlacement> blendOrder = new ArrayList<>();
        for (PrimitivePlacement placement : placements) {
            if (placement.primitive.indices().length == 0 || placement.primitive.vertexCount() == 0) {
                continue;
            }
            if (placement.alphaKind == AlphaKind.BLEND) {
                blendOrder.add(placement);
            } else {
                opaqueOrder.add(placement);
            }
        }
        List<PrimitivePlacement> ordered = new ArrayList<>(opaqueOrder.size() + blendOrder.size());
        ordered.addAll(opaqueOrder);
        ordered.addAll(blendOrder);

        ByteBuffer vertices = MemoryUtil.memAlloc((int) vertexBytes).order(ByteOrder.nativeOrder());
        ResourceLifecycleStats.onDirectBufferAllocated(null, vertexBytes);
        ByteBuffer indices = null;
        try {
            indices = MemoryUtil.memAlloc((int) indexBytes).order(ByteOrder.nativeOrder());
            ResourceLifecycleStats.onDirectBufferAllocated(null, indexBytes);

            List<DrawGroup> groups = new ArrayList<>();
            int baseVertex = 0;
            int currentFirstIndex = 0;
            int currentIndexCount = 0;
            PrimitivePlacement currentKey = null;

            for (PrimitivePlacement placement : ordered) {
                GltfModel.Primitive prim = placement.primitive;
                int vCount = prim.vertexCount();
                int[] primIndices = prim.indices();
                int skinIndex = placement.node.skinIndex();
                int skinBase = skinIndex >= 0 && skinIndex < skinBaseSlots.length ? skinBaseSlots[skinIndex] : -1;
                int skinJointCount = skinIndex >= 0 && skinIndex < model.skins().size()
                        ? model.skins().get(skinIndex).joints().size() : 0;
                int nodeSlot = rigidNodeSlots[placement.nodeIndex];

                writePrimitiveVertices(vertices, prim, placement.material, skinBase, skinJointCount, nodeSlot);
                for (int idx : primIndices) {
                    if (idx < 0 || idx >= vCount) {
                        throw new IllegalArgumentException("glTF index out of bounds: " + idx);
                    }
                    indices.putInt(baseVertex + idx);
                }

                if (currentKey != null && !sameDrawBucket(currentKey, placement)) {
                    groups.add(new DrawGroup(
                            currentKey.materialIndex,
                            currentKey.alphaKind,
                            currentKey.alphaCutoff,
                            currentKey.doubleSided,
                            currentFirstIndex,
                            currentIndexCount));
                    currentFirstIndex += currentIndexCount;
                    currentIndexCount = 0;
                }
                currentKey = placement;
                currentIndexCount += primIndices.length;
                baseVertex += vCount;
            }
            if (currentKey != null && currentIndexCount > 0) {
                groups.add(new DrawGroup(
                        currentKey.materialIndex,
                        currentKey.alphaKind,
                        currentKey.alphaCutoff,
                        currentKey.doubleSided,
                        currentFirstIndex,
                        currentIndexCount));
            }
            vertices.flip();
            indices.flip();
            return new Blaze3DGltfMeshData(
                    vertices, indices, (int) totalVerticesLong, (int) totalIndicesLong, boneSlots, groups);
        } catch (Throwable failure) {
            if (indices != null) {
                ResourceLifecycleStats.onDirectBufferFreed(null, indexBytes);
                MemoryUtil.memFree(indices);
            }
            ResourceLifecycleStats.onDirectBufferFreed(null, vertexBytes);
            MemoryUtil.memFree(vertices);
            throw failure;
        }
    }

    /**
     * Writes 144-byte {@code SpmBoneStorage} records (9 float4 texels per bone slot) into {@code out}.
     */
    public static boolean writeBoneMatrices(
            GltfSceneEvaluator.Pose pose,
            Matrix4f rootPose,
            Matrix3f rootNormal,
            int packedLight,
            Blaze3DGltfMeshData meshData,
            ByteBuffer out) {
        if (pose == null || rootPose == null || rootNormal == null || meshData == null || out == null) {
            return false;
        }
        int boneCount = meshData.boneCount();
        int requiredBytes = Math.multiplyExact(boneCount, BONE_BYTES);
        if (boneCount <= 0 || out.capacity() < requiredBytes) {
            return false;
        }
        if (!isFinite(rootPose) || !isFinite(rootNormal)) {
            return false;
        }
        MatrixScratch scratch = MATRIX_SCRATCH.get();
        out.clear();
        float lightScalar = (float) packedLight;
        for (int i = 0; i < boneCount; i++) {
            BoneSlot slot = meshData.boneSlots.get(i);
            Matrix4f nodeWorld = pose.borrowWorldMatrix(slot.nodeIndex());
            if (nodeWorld == null || !isFinite(nodeWorld)) {
                return false;
            }
            scratch.world.set(nodeWorld);
            if (slot.isSkinJoint()) {
                scratch.invBind.set(slot.inverseBindMatrix16());
                scratch.world.mul(scratch.invBind);
            }
            scratch.boneTransform.set(rootPose).mul(scratch.world);
            scratch.boneUpper.set(scratch.world);
            scratch.normal3.set(rootNormal).mul(scratch.boneUpper);
            if (!isFinite(scratch.boneTransform) || !isFinite(scratch.normal3)) {
                return false;
            }
            scratch.normalTransform.identity().set(scratch.normal3);

            int base = i * BONE_BYTES;
            scratch.boneTransform.get(base, out);
            scratch.normalTransform.get(base + 64, out);
            out.putFloat(base + 128, lightScalar);
            out.putFloat(base + 132, 0.0f);
            out.putFloat(base + 136, 0.0f);
            out.putFloat(base + 140, 0.0f);
        }
        out.limit(requiredBytes);
        return true;
    }

    private static void collectPlacements(
            GltfModel model,
            List<Integer> nodeIndices,
            List<PrimitivePlacement> out,
            boolean[] visited) {
        for (int nodeIndex : nodeIndices) {
            if (nodeIndex < 0 || nodeIndex >= visited.length || visited[nodeIndex]) {
                continue;
            }
            visited[nodeIndex] = true;
            GltfModel.Node node = model.nodes().get(nodeIndex);
            if (node.meshIndex() >= 0 && node.meshIndex() < model.meshes().size()) {
                GltfModel.Mesh mesh = model.meshes().get(node.meshIndex());
                for (GltfModel.Primitive prim : mesh.primitives()) {
                    int matIdx = prim.materialIndex();
                    GltfModel.Material mat = matIdx >= 0 && matIdx < model.materials().size()
                            ? model.materials().get(matIdx) : null;
                    AlphaKind alphaKind = resolveAlphaKind(mat);
                    float cutoff = alphaKind == AlphaKind.MASK
                            ? clamp01OrDefault(mat == null ? 0.5f : mat.alphaCutoff(), 0.5f)
                            : 0.0f;
                    boolean doubleSided = mat != null && mat.doubleSided();
                    out.add(new PrimitivePlacement(nodeIndex, node, prim, matIdx, mat, alphaKind, cutoff, doubleSided));
                }
            }
            if (!node.children().isEmpty()) {
                collectPlacements(model, node.children(), out, visited);
            }
        }
    }

    private static void writePrimitiveVertices(
            ByteBuffer vertices,
            GltfModel.Primitive prim,
            GltfModel.Material material,
            int skinBase,
            int skinJointCount,
            int rigidNodeSlot) {
        int vCount = prim.vertexCount();
        float[] positions = prim.positions();
        float[] normals = prim.normals();
        float[] texCoords = prim.texCoords();
        float[] colors = prim.colors();
        int[] joints = skinBase >= 0 ? prim.joints() : null;
        float[] weights = skinBase >= 0 ? prim.weights() : null;
        float[] factor = material == null ? DEFAULT_BASE_COLOR : material.baseColorFactor();

        for (int v = 0; v < vCount; v++) {
            int p = v * 3;
            vertices.putFloat(positions[p]);
            vertices.putFloat(positions[p + 1]);
            vertices.putFloat(positions[p + 2]);

            float u = texCoords == null ? 0.0f : texCoords[v * 2];
            float vCoord = texCoords == null ? 0.0f : texCoords[v * 2 + 1];
            vertices.putFloat(u);
            vertices.putFloat(vCoord);

            float r = factor[0] * (colors == null ? 1.0f : colors[v * 4]);
            float g = factor[1] * (colors == null ? 1.0f : colors[v * 4 + 1]);
            float b = factor[2] * (colors == null ? 1.0f : colors[v * 4 + 2]);
            float a = factor[3] * (colors == null ? 1.0f : colors[v * 4 + 3]);
            vertices.put((byte) clampByte(r));
            vertices.put((byte) clampByte(g));
            vertices.put((byte) clampByte(b));
            vertices.put((byte) clampByte(a));

            float nx = normals == null ? 0.0f : normals[p];
            float ny = normals == null ? 0.0f : normals[p + 1];
            float nz = normals == null ? 1.0f : normals[p + 2];
            vertices.put(packSnorm8(nx));
            vertices.put(packSnorm8(ny));
            vertices.put(packSnorm8(nz));
            vertices.put((byte) 0);

            if (joints != null && weights != null) {
                int off = v * 4;
                float w0 = weights[off];
                float w1 = weights[off + 1];
                float w2 = weights[off + 2];
                float w3 = weights[off + 3];
                float weightSum = w0 + w1 + w2 + w3;
                if (weightSum > 1e-6f) {
                    vertices.putFloat(mapJointSlot(joints[off], w0, skinBase, skinJointCount));
                    vertices.putFloat(mapJointSlot(joints[off + 1], w1, skinBase, skinJointCount));
                    vertices.putFloat(mapJointSlot(joints[off + 2], w2, skinBase, skinJointCount));
                    vertices.putFloat(mapJointSlot(joints[off + 3], w3, skinBase, skinJointCount));
                    vertices.putFloat(w0);
                    vertices.putFloat(w1);
                    vertices.putFloat(w2);
                    vertices.putFloat(w3);
                    continue;
                }
            }
            float slot = rigidNodeSlot >= 0 ? (float) rigidNodeSlot : 0.0f;
            vertices.putFloat(slot);
            vertices.putFloat(0.0f);
            vertices.putFloat(0.0f);
            vertices.putFloat(0.0f);
            vertices.putFloat(rigidNodeSlot >= 0 ? 1.0f : 0.0f);
            vertices.putFloat(0.0f);
            vertices.putFloat(0.0f);
            vertices.putFloat(0.0f);
        }
    }

    private static float mapJointSlot(int joint, float weight, int skinBase, int skinJointCount) {
        if (weight == 0.0f || joint < 0 || joint >= skinJointCount) {
            return -1.0f;
        }
        return (float) (skinBase + joint);
    }

    private static boolean hasAnyZeroWeightVertex(GltfModel.Primitive prim) {
        float[] weights = prim.weights();
        int vCount = prim.vertexCount();
        for (int v = 0; v < vCount; v++) {
            int off = v * 4;
            if (weights[off] + weights[off + 1] + weights[off + 2] + weights[off + 3] <= 1e-6f) {
                return true;
            }
        }
        return false;
    }

    private static boolean validatePrimitiveData(GltfModel.Primitive prim) {
        if (!allFinite(prim.positions())) return false;
        if (prim.normals() != null && !allFinite(prim.normals())) return false;
        if (prim.texCoords() != null && !allFinite(prim.texCoords())) return false;
        if (prim.colors() != null && !allFinite(prim.colors())) return false;
        return prim.weights() == null || allFinite(prim.weights());
    }

    private static boolean allFinite(float[] arr) {
        for (float v : arr) {
            if (!Float.isFinite(v)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isFinite(Matrix4f m) {
        return Float.isFinite(m.m00()) && Float.isFinite(m.m01()) && Float.isFinite(m.m02()) && Float.isFinite(m.m03())
                && Float.isFinite(m.m10()) && Float.isFinite(m.m11()) && Float.isFinite(m.m12()) && Float.isFinite(m.m13())
                && Float.isFinite(m.m20()) && Float.isFinite(m.m21()) && Float.isFinite(m.m22()) && Float.isFinite(m.m23())
                && Float.isFinite(m.m30()) && Float.isFinite(m.m31()) && Float.isFinite(m.m32()) && Float.isFinite(m.m33());
    }

    private static boolean isFinite(Matrix3f m) {
        return Float.isFinite(m.m00()) && Float.isFinite(m.m01()) && Float.isFinite(m.m02())
                && Float.isFinite(m.m10()) && Float.isFinite(m.m11()) && Float.isFinite(m.m12())
                && Float.isFinite(m.m20()) && Float.isFinite(m.m21()) && Float.isFinite(m.m22());
    }

    private static boolean sameDrawBucket(PrimitivePlacement a, PrimitivePlacement b) {
        return a.materialIndex == b.materialIndex
                && a.alphaKind == b.alphaKind
                && Float.compare(a.alphaCutoff, b.alphaCutoff) == 0
                && a.doubleSided == b.doubleSided;
    }

    private static AlphaKind resolveAlphaKind(GltfModel.Material material) {
        if (material == null || material.alphaMode() == null) {
            return AlphaKind.OPAQUE;
        }
        return switch (material.alphaMode().toUpperCase(Locale.ROOT)) {
            case "MASK" -> AlphaKind.MASK;
            case "BLEND" -> AlphaKind.BLEND;
            default -> AlphaKind.OPAQUE;
        };
    }

    private static float clamp01OrDefault(float value, float fallback) {
        if (!Float.isFinite(value)) {
            return fallback;
        }
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private static int clampByte(float value) {
        return Math.round(Math.max(0.0f, Math.min(1.0f, value)) * 255.0f);
    }

    private static byte packSnorm8(float value) {
        float clamped = Math.max(-1.0f, Math.min(1.0f, value));
        return (byte) Math.round(clamped * 127.0f);
    }

    private record PrimitivePlacement(
            int nodeIndex,
            GltfModel.Node node,
            GltfModel.Primitive primitive,
            int materialIndex,
            GltfModel.Material material,
            AlphaKind alphaKind,
            float alphaCutoff,
            boolean doubleSided) {
    }

    private static final class MatrixScratch {
        final Matrix4f world = new Matrix4f();
        final Matrix4f invBind = new Matrix4f();
        final Matrix4f boneTransform = new Matrix4f();
        final Matrix4f normalTransform = new Matrix4f();
        final Matrix3f boneUpper = new Matrix3f();
        final Matrix3f normal3 = new Matrix3f();
    }
}
