package com.micaftic.morpher.client.renderer.gltf;

import com.micaftic.morpher.resource.gltf.GltfModel;
import com.micaftic.morpher.resource.gltf.GltfSceneEvaluator;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Minecraft-side adapter for the independent glTF scene evaluator.
 *
 * <p>The caller chooses the RenderType and binds the material texture. This
 * class only emits indexed triangles, applies the current PoseStack, and
 * multiplies the material base-color factor into the vertex color. Keeping
 * RenderType/texture selection outside this adapter allows the same evaluator
 * to feed previews, entities, and a later GPU implementation.</p>
 */
public final class GltfVertexConsumerRenderer {
    private static final float[] DEFAULT_BASE_COLOR = new float[]{1.0f, 1.0f, 1.0f, 1.0f};
    private static final ThreadLocal<GltfSceneEvaluator.TransformScratch> SCRATCH =
            ThreadLocal.withInitial(GltfSceneEvaluator.TransformScratch::new);
    private static final ThreadLocal<Vector3f> POS_SCRATCH = ThreadLocal.withInitial(Vector3f::new);
    private static final ThreadLocal<Vector3f> NORM_SCRATCH = ThreadLocal.withInitial(Vector3f::new);

    private GltfVertexConsumerRenderer() {}

    /** Validates that an indexed primitive can be emitted as complete triangles. */
    public static int validateTriangleIndexCount(int indexCount) {
        if (indexCount < 0 || (indexCount % 3) != 0) {
            throw new IllegalArgumentException("glTF TRIANGLES index count must be a multiple of 3: " + indexCount);
        }
        return indexCount;
    }

    public static void render(GltfModel model, GltfSceneEvaluator evaluator, GltfSceneEvaluator.Pose pose,
                              PoseStack poseStack, VertexConsumer consumer, int packedLight, int packedOverlay,
                              float red, float green, float blue, float alpha) {
        render(model, evaluator, pose, poseStack, material -> consumer, packedLight, packedOverlay,
                red, green, blue, alpha);
    }

    /** Emits each primitive through a material-aware consumer factory. */
    public static void render(GltfModel model, GltfSceneEvaluator evaluator, GltfSceneEvaluator.Pose pose,
                              PoseStack poseStack, Function<GltfModel.Material, VertexConsumer> consumerFactory,
                              int packedLight, int packedOverlay, float red, float green, float blue, float alpha) {
        render(model, evaluator, pose, poseStack, consumerFactory, packedLight, packedOverlay,
                red, green, blue, alpha, node -> true);
    }

    /** Emits only nodes accepted by {@code nodeFilter}; descendants are still traversed. */
    public static void render(GltfModel model, GltfSceneEvaluator evaluator, GltfSceneEvaluator.Pose pose,
                              PoseStack poseStack, Function<GltfModel.Material, VertexConsumer> consumerFactory,
                              int packedLight, int packedOverlay, float red, float green, float blue, float alpha,
                              Predicate<GltfModel.Node> nodeFilter) {
        render(model, evaluator, pose, poseStack, consumerFactory, packedLight, packedOverlay,
                red, green, blue, alpha, nodeFilter, material -> true);
    }

    /** Emits only primitives accepted by {@code materialFilter}; useful for separate render passes. */
    public static void render(GltfModel model, GltfSceneEvaluator evaluator, GltfSceneEvaluator.Pose pose,
                              PoseStack poseStack, Function<GltfModel.Material, VertexConsumer> consumerFactory,
                              int packedLight, int packedOverlay, float red, float green, float blue, float alpha,
                              Predicate<GltfModel.Node> nodeFilter,
                              Predicate<GltfModel.Material> materialFilter) {
        if (model.scenes().isEmpty()) return;
        PoseStack.Pose capturedPose = poseStack.last();
        GltfSceneEvaluator.TransformScratch scratch = SCRATCH.get();
        for (int root : model.scenes().get(pose.sceneIndex()).roots()) {
            renderCapturedNode(model, evaluator, pose, root, capturedPose, scratch, consumerFactory,
                    packedLight, packedOverlay, red, green, blue, alpha, nodeFilter, materialFilter);
        }
    }

    /**
     * Emits through a pose already captured by a deferred render submission.
     * This is the adapter needed by 26.x SubmitNodeCollector callbacks, where
     * the callback receives PoseStack.Pose instead of the mutable PoseStack.
     */
    public static void render(GltfModel model, GltfSceneEvaluator evaluator, GltfSceneEvaluator.Pose pose,
                              PoseStack.Pose capturedPose,
                              Function<GltfModel.Material, VertexConsumer> consumerFactory,
                              int packedLight, int packedOverlay, float red, float green, float blue, float alpha) {
        render(model, evaluator, pose, capturedPose, consumerFactory, packedLight, packedOverlay,
                red, green, blue, alpha, node -> true, material -> true);
    }

    public static void render(GltfModel model, GltfSceneEvaluator evaluator, GltfSceneEvaluator.Pose pose,
                              PoseStack.Pose capturedPose,
                              Function<GltfModel.Material, VertexConsumer> consumerFactory,
                              int packedLight, int packedOverlay, float red, float green, float blue, float alpha,
                              Predicate<GltfModel.Node> nodeFilter,
                              Predicate<GltfModel.Material> materialFilter) {
        if (model.scenes().isEmpty()) return;
        GltfSceneEvaluator.TransformScratch scratch = SCRATCH.get();
        for (int root : model.scenes().get(pose.sceneIndex()).roots()) {
            renderCapturedNode(model, evaluator, pose, root, capturedPose, scratch, consumerFactory,
                    packedLight, packedOverlay, red, green, blue, alpha, nodeFilter, materialFilter);
        }
    }

    private static void renderCapturedNode(GltfModel model, GltfSceneEvaluator evaluator, GltfSceneEvaluator.Pose pose,
                                           int nodeIndex, PoseStack.Pose capturedPose,
                                           GltfSceneEvaluator.TransformScratch scratch,
                                           Function<GltfModel.Material, VertexConsumer> consumerFactory, int packedLight,
                                           int packedOverlay, float red, float green, float blue, float alpha,
                                           Predicate<GltfModel.Node> nodeFilter,
                                           Predicate<GltfModel.Material> materialFilter) {
        GltfModel.Node node = model.nodes().get(nodeIndex);
        if (nodeFilter.test(node) && node.meshIndex() >= 0) {
            GltfModel.Mesh mesh = model.meshes().get(node.meshIndex());
            for (int primitiveIndex = 0; primitiveIndex < mesh.primitives().size(); primitiveIndex++) {
                GltfModel.Primitive primitive = mesh.primitives().get(primitiveIndex);
                GltfModel.Material material = primitive.materialIndex() < 0
                        ? null : model.materials().get(primitive.materialIndex());
                if (!materialFilter.test(material)) continue;
                VertexConsumer consumer = consumerFactory.apply(material);
                if (consumer == null) continue;
                if (!evaluator.transformInto(pose, nodeIndex, primitiveIndex, scratch)) continue;
                emitPrimitive(primitive, scratch, material, capturedPose, consumer, packedLight, packedOverlay,
                        red, green, blue, alpha);
            }
        }
        for (int child : node.children()) {
            renderCapturedNode(model, evaluator, pose, child, capturedPose, scratch, consumerFactory,
                    packedLight, packedOverlay, red, green, blue, alpha, nodeFilter, materialFilter);
        }
    }

    private static void emitPrimitive(GltfModel.Primitive primitive, GltfSceneEvaluator.TransformScratch scratch,
                                      GltfModel.Material material, PoseStack.Pose pose, VertexConsumer consumer,
                                      int packedLight, int packedOverlay, float red, float green, float blue,
                                      float alpha) {
        float[] factor = material == null ? DEFAULT_BASE_COLOR : material.baseColorFactor();
        float rMul = red * factor[0];
        float gMul = green * factor[1];
        float bMul = blue * factor[2];
        float aMul = alpha * factor[3];
        int[] indices = primitive.indices();
        validateTriangleIndexCount(indices.length);

        Matrix4f poseMat = pose.pose();
        Matrix3f normMat = pose.normal();
        Vector3f position = POS_SCRATCH.get();
        Vector3f normal = NORM_SCRATCH.get();

        GltfSceneEvaluator.Vertex[] coreVertices = scratch.coreVertices;
        if (coreVertices != null) {
            for (int index : indices) {
                if (index < 0 || index >= coreVertices.length) {
                    throw new IllegalArgumentException("glTF triangle index is outside the transformed vertex array: " + index);
                }
                GltfSceneEvaluator.Vertex vertex = coreVertices[index];
                if (!isFinite(vertex)) {
                    throw new IllegalArgumentException("glTF vertex contains a non-finite component at index " + index);
                }
                int color = packColor(rMul * vertex.red(), gMul * vertex.green(),
                        bMul * vertex.blue(), aMul * vertex.alpha());
                position.set(vertex.x(), vertex.y(), vertex.z());
                normal.set(vertex.normalX(), vertex.normalY(), vertex.normalZ());
                poseMat.transformPosition(position);
                normMat.transform(normal).normalize();
                if (!isFinite(position) || !isFinite(normal)) {
                    throw new IllegalArgumentException("glTF vertex transform produced a non-finite component at index " + index);
                }
                emitVertex(consumer, position.x, position.y, position.z, color,
                        vertex.u(), vertex.v(), packedOverlay, packedLight,
                        normal.x, normal.y, normal.z);
            }
            return;
        }

        int vertexCount = scratch.vertexCount;
        float[] positions = scratch.positions;
        float[] normals = scratch.normals;
        boolean hasNormals = scratch.hasNormals;
        float[] texCoords = scratch.texCoords;
        float[] colors = scratch.colors;
        int flatColor = colors == null ? packColor(rMul, gMul, bMul, aMul) : 0;

        for (int index : indices) {
            if (index < 0 || index >= vertexCount) {
                throw new IllegalArgumentException("glTF triangle index is outside the transformed vertex array: " + index);
            }
            int p = index * 3;
            float vx = positions[p], vy = positions[p + 1], vz = positions[p + 2];
            float nx = hasNormals ? normals[p] : 0.0f;
            float ny = hasNormals ? normals[p + 1] : 0.0f;
            float nz = hasNormals ? normals[p + 2] : 1.0f;
            float u = texCoords == null ? 0.0f : texCoords[index * 2];
            float v = texCoords == null ? 0.0f : texCoords[index * 2 + 1];
            float vr = colors == null ? 1.0f : colors[index * 4];
            float vg = colors == null ? 1.0f : colors[index * 4 + 1];
            float vb = colors == null ? 1.0f : colors[index * 4 + 2];
            float va = colors == null ? 1.0f : colors[index * 4 + 3];
            if (!Float.isFinite(vx) || !Float.isFinite(vy) || !Float.isFinite(vz)
                    || !Float.isFinite(nx) || !Float.isFinite(ny) || !Float.isFinite(nz)
                    || !Float.isFinite(u) || !Float.isFinite(v)
                    || !Float.isFinite(vr) || !Float.isFinite(vg) || !Float.isFinite(vb) || !Float.isFinite(va)) {
                throw new IllegalArgumentException("glTF vertex contains a non-finite component at index " + index);
            }
            int color = colors == null ? flatColor : packColor(rMul * vr, gMul * vg, bMul * vb, aMul * va);
            position.set(vx, vy, vz);
            normal.set(nx, ny, nz);
            poseMat.transformPosition(position);
            normMat.transform(normal).normalize();
            if (!isFinite(position) || !isFinite(normal)) {
                throw new IllegalArgumentException("glTF vertex transform produced a non-finite component at index " + index);
            }
            emitVertex(consumer, position.x, position.y, position.z, color,
                    u, v, packedOverlay, packedLight,
                    normal.x, normal.y, normal.z);
        }
    }

    private static void emitVertex(VertexConsumer vc, float x, float y, float z, int argb, float u, float v, int overlay, int light, float nx, float ny, float nz) {
        vc.vertex(x, y, z,
                ((argb >>> 16) & 0xFF) / 255.0f,
                ((argb >>> 8) & 0xFF) / 255.0f,
                (argb & 0xFF) / 255.0f,
                ((argb >>> 24) & 0xFF) / 255.0f,
                u, v, overlay, light, nx, ny, nz);
    }

    private static boolean isFinite(GltfSceneEvaluator.Vertex vertex) {
        return Float.isFinite(vertex.x()) && Float.isFinite(vertex.y()) && Float.isFinite(vertex.z())
                && Float.isFinite(vertex.normalX()) && Float.isFinite(vertex.normalY())
                && Float.isFinite(vertex.normalZ()) && Float.isFinite(vertex.u()) && Float.isFinite(vertex.v())
                && Float.isFinite(vertex.red()) && Float.isFinite(vertex.green())
                && Float.isFinite(vertex.blue()) && Float.isFinite(vertex.alpha());
    }

    private static boolean isFinite(Vector3f vector) {
        return Float.isFinite(vector.x) && Float.isFinite(vector.y) && Float.isFinite(vector.z);
    }

    private static int packColor(float red, float green, float blue, float alpha) {
        int r = channel(red);
        int g = channel(green);
        int b = channel(blue);
        int a = channel(alpha);
        return a << 24 | r << 16 | g << 8 | b;
    }

    private static int channel(float value) {
        return Math.round(Math.max(0, Math.min(1, value)) * 255);
    }
}
