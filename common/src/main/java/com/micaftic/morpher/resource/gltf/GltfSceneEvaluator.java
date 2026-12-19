package com.micaftic.morpher.resource.gltf;

import com.micaftic.morpher.core.bridge.SpmGltfBridge;
import dev.spm.core.api.BoneMatrices;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.ResourceBudget;
import dev.spm.core.api.VertexBatch;
import dev.spm.core.runtime.CpuFrame;
import dev.spm.core.scene.GltfAnimationLibrary;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Evaluates a glTF scene without knowing anything about Minecraft rendering.
 * The future VertexConsumer/GPU adapters consume the transformed vertices
 * produced here, keeping node, animation, and skin rules in one place.
 */
public final class GltfSceneEvaluator {
    private final GltfModel model;

    public GltfSceneEvaluator(GltfModel model) {
        this.model = model;
    }

    public GltfModel model() {
        return model;
    }

    /** Evaluates the default scene at the supplied animation time. */
    public Pose evaluate(float timeSeconds) {
        return evaluate(model.defaultScene(), -1, timeSeconds, true);
    }

    /** Evaluates one scene and animation. A negative animation index means bind pose. */
    public Pose evaluate(int sceneIndex, int animationIndex, float timeSeconds, boolean loop) {
        if (sceneIndex < 0 || sceneIndex >= model.scenes().size()) {
            throw new IllegalArgumentException("Invalid glTF scene index: " + sceneIndex);
        }
        if (animationIndex >= model.animations().size()) {
            throw new IllegalArgumentException("Invalid glTF animation index: " + animationIndex);
        }
        int nodeCount = model.nodes().size();
        float animationTime = Float.isFinite(timeSeconds) ? timeSeconds : 0.0f;
        GltfModel.Animation activeAnimation = animationIndex >= 0 ? model.animations().get(animationIndex) : null;
        if (activeAnimation != null) {
            if (loop && activeAnimation.duration() > 0) {
                animationTime = animationTime % activeAnimation.duration();
                if (animationTime < 0) animationTime += activeAnimation.duration();
            } else {
                animationTime = Math.max(0, Math.min(activeAnimation.duration(), animationTime));
            }
            for (GltfModel.Channel channel : activeAnimation.channels()) {
                GltfModel.Node node = model.nodes().get(channel.nodeIndex());
                if (channel.path() != GltfModel.Channel.Path.WEIGHTS && node.matrix() != null) {
                    throw new IllegalArgumentException("Animated matrix nodes are not supported; use TRS transforms: " + node.name());
                }
            }
        }

        SpmGltfBridge.ImportedGltf bridge = model.coreBridge();
        if (bridge != null && canUseCoreBones(bridge, nodeCount)) {
            CancellationToken token = new CancellationToken();
            GltfAnimationLibrary.EvaluatedFrame evaluated = bridge.evaluateAnimation(
                    activeAnimation != null ? activeAnimation.name() : null,
                    animationIndex, animationTime, loop, token);
            BoneMatrices matrices = bridge.evaluateBones(evaluated.pose());
            Matrix4f[] world = new Matrix4f[nodeCount];
            float[] rawMatrices = matrices.transforms();
            for (int i = 0; i < nodeCount; i++) {
                world[i] = new Matrix4f().set(rawMatrices, i * 16);
            }
            Map<String, Vertex[]> morphedVertices = null;
            if (bridge.hasMorphTargets() || !evaluated.skinState().isEmpty()) {
                morphedVertices = extractCoreMorphVertices(bridge, evaluated, token);
            }
            return new Pose(sceneIndex, animationIndex, animationTime, world, morphedVertices);
        }

        float[][] translations = new float[nodeCount][];
        float[][] rotations = new float[nodeCount][];
        float[][] scales = new float[nodeCount][];
        for (int i = 0; i < nodeCount; i++) {
            GltfModel.Node node = model.nodes().get(i);
            translations[i] = node.translation();
            rotations[i] = node.rotation();
            scales[i] = node.scale();
        }

        if (activeAnimation != null) {
            for (GltfModel.Channel channel : activeAnimation.channels()) {
                float[] target = switch (channel.path()) {
                    case TRANSLATION -> translations[channel.nodeIndex()];
                    case ROTATION -> rotations[channel.nodeIndex()];
                    case SCALE -> scales[channel.nodeIndex()];
                    case WEIGHTS -> null;
                };
                if (target != null) {
                    sample(channel, animationTime, target);
                }
            }
        }

        Matrix4f[] world = new Matrix4f[nodeCount];
        int[] visitState = new int[nodeCount];
        for (int i = 0; i < nodeCount; i++) {
            computeWorld(i, translations, rotations, scales, world, visitState);
        }
        return new Pose(sceneIndex, animationIndex, animationTime, world, null);
    }

    private boolean canUseCoreBones(SpmGltfBridge.ImportedGltf bridge, int nodeCount) {
        if (nodeCount == 0 || bridge.primaryAsset().document().skeleton().boneCount() != nodeCount) {
            return false;
        }
        for (GltfModel.Node node : model.nodes()) {
            float[] scale = node.scale();
            if (scale[0] == 0.0f || scale[1] == 0.0f || scale[2] == 0.0f) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, Vertex[]> extractCoreMorphVertices(
            SpmGltfBridge.ImportedGltf bridge,
            GltfAnimationLibrary.EvaluatedFrame evaluated,
            CancellationToken token) {
        Map<String, Vertex[]> result = new HashMap<>();
        try (CpuFrame frame = bridge.renderPoseFrame(
                evaluated.pose(), evaluated.skinState(), new ResourceBudget(64L << 20), token)) {
            for (CpuFrame.Mesh mesh : frame.meshes()) {
                VertexBatch batch = mesh.vertices();
                int count = batch.vertexCount();
                float[] pos = batch.positions();
                float[] norm = batch.normals();
                float[] uvs = mesh.uvs();
                int[] rgba = batch.colorsRgba();
                Vertex[] verts = new Vertex[count];
                for (int v = 0; v < count; v++) {
                    int p = v * 3;
                    int uv = v * 2;
                    int c = rgba[v];
                    float r = (c & 0xFF) / 255.0f;
                    float g = ((c >>> 8) & 0xFF) / 255.0f;
                    float b = ((c >>> 16) & 0xFF) / 255.0f;
                    float a = ((c >>> 24) & 0xFF) / 255.0f;
                    verts[v] = new Vertex(
                            pos[p], pos[p + 1], pos[p + 2],
                            norm[p], norm[p + 1], norm[p + 2],
                            uv + 1 < uvs.length ? uvs[uv] : 0.0f,
                            uv + 1 < uvs.length ? uvs[uv + 1] : 0.0f,
                            r, g, b, a);
                }
                result.put(mesh.name(), verts);
            }
        }
        return result;
    }

    /** Transforms one mesh primitive to world-space vertices using a computed pose. */
    public Vertex[] transform(Pose pose, int nodeIndex, int primitiveIndex) {
        GltfModel.Node node = model.nodes().get(nodeIndex);
        if (node.meshIndex() < 0) return new Vertex[0];
        GltfModel.Primitive primitive = model.meshes().get(node.meshIndex()).primitives().get(primitiveIndex);
        if (pose.coreMorphVertices != null && model.coreBridge() != null) {
            String coreMeshName = model.coreBridge().resolveNodeMeshName(nodeIndex, primitiveIndex);
            Vertex[] coreVerts = coreMeshName == null ? null : pose.coreMorphVertices.get(coreMeshName);
            if (coreVerts != null && coreVerts.length == primitive.vertexCount()) {
                return coreVerts;
            }
        }
        float[] positions = primitive.positions();
        float[] normals = primitive.normals();
        float[] texCoords = primitive.texCoords();
        float[] colors = primitive.colors();
        int[] joints = primitive.joints();
        float[] weights = primitive.weights();
        Vertex[] result = new Vertex[primitive.vertexCount()];

        GltfModel.Skin skin = node.skinIndex() < 0 ? null : model.skins().get(node.skinIndex());
        Matrix4f[] jointMatrices = skin == null ? null : jointMatrices(pose, nodeIndex, skin);
        Matrix4f nodeWorld = pose.worldMatrices[nodeIndex];
        for (int vertex = 0; vertex < result.length; vertex++) {
            Vector3f position = new Vector3f(
                    positions[vertex * 3], positions[vertex * 3 + 1], positions[vertex * 3 + 2]);
            Vector3f normal = normals == null ? null : new Vector3f(
                    normals[vertex * 3], normals[vertex * 3 + 1], normals[vertex * 3 + 2]);
            if (jointMatrices == null) {
                nodeWorld.transformPosition(position);
                if (normal != null) nodeWorld.transformDirection(normal).normalize();
            } else {
                position = skinPosition(position, joints, weights, vertex, jointMatrices, nodeWorld);
                if (normal != null) normal = skinDirection(normal, joints, weights, vertex, jointMatrices, nodeWorld);
            }
            float u = texCoords == null ? 0 : texCoords[vertex * 2];
            float v = texCoords == null ? 0 : texCoords[vertex * 2 + 1];
            float r = colors == null ? 1 : colors[vertex * 4];
            float g = colors == null ? 1 : colors[vertex * 4 + 1];
            float b = colors == null ? 1 : colors[vertex * 4 + 2];
            float a = colors == null ? 1 : colors[vertex * 4 + 3];
            result[vertex] = new Vertex(position.x, position.y, position.z,
                    normal == null ? 0 : normal.x, normal == null ? 0 : normal.y, normal == null ? 1 : normal.z,
                    u, v, r, g, b, a);
        }
        return result;
    }

    /** Reusable zero-allocation scratch workspace for {@link #transformInto}. */
    public static final class TransformScratch {
        public float[] positions = new float[0];
        public float[] normals = new float[0];
        public @Nullable float[] texCoords;
        public @Nullable float[] colors;
        public int vertexCount;
        public boolean hasNormals;
        public @Nullable Vertex[] coreVertices;

        private final Matrix4f invMeshWorld = new Matrix4f();
        private final Matrix4f tmpMat = new Matrix4f();
        private Matrix4f[] jointMatrices = new Matrix4f[0];
        private final Vector3f tmpPos = new Vector3f();
        private final Vector3f tmpNorm = new Vector3f();
        private final Vector3f accPos = new Vector3f();
        private final Vector3f accNorm = new Vector3f();

        void ensureVertexCapacity(int count) {
            int needed = count * 3;
            if (positions.length < needed) {
                positions = new float[needed];
            }
            if (normals.length < needed) {
                normals = new float[needed];
            }
        }

        Matrix4f[] ensureJointMatrices(int count) {
            if (jointMatrices.length < count) {
                int old = jointMatrices.length;
                jointMatrices = Arrays.copyOf(jointMatrices, count);
                for (int i = old; i < count; i++) {
                    jointMatrices[i] = new Matrix4f();
                }
            }
            return jointMatrices;
        }
    }

    /**
     * Zero-allocation variant of {@link #transform(Pose, int, int)} writing world-space
     * positions and normals into {@code out}.
     */
    public boolean transformInto(Pose pose, int nodeIndex, int primitiveIndex, TransformScratch out) {
        GltfModel.Node node = model.nodes().get(nodeIndex);
        if (node.meshIndex() < 0) {
            out.vertexCount = 0;
            out.coreVertices = null;
            return false;
        }
        GltfModel.Primitive primitive = model.meshes().get(node.meshIndex()).primitives().get(primitiveIndex);
        int vertexCount = primitive.vertexCount();
        out.vertexCount = vertexCount;
        if (pose.coreMorphVertices != null && model.coreBridge() != null) {
            String coreMeshName = model.coreBridge().resolveNodeMeshName(nodeIndex, primitiveIndex);
            Vertex[] coreVerts = coreMeshName == null ? null : pose.coreMorphVertices.get(coreMeshName);
            if (coreVerts != null && coreVerts.length == vertexCount) {
                out.coreVertices = coreVerts;
                return true;
            }
        }
        out.coreVertices = null;
        out.ensureVertexCapacity(vertexCount);
        float[] srcPos = primitive.positions();
        float[] srcNorm = primitive.normals();
        out.texCoords = primitive.texCoords();
        out.colors = primitive.colors();
        out.hasNormals = srcNorm != null;
        int[] joints = primitive.joints();
        float[] weights = primitive.weights();

        GltfModel.Skin skin = node.skinIndex() < 0 ? null : model.skins().get(node.skinIndex());
        Matrix4f[] jointMats = null;
        int jointCount = 0;
        if (skin != null) {
            jointCount = skin.joints().size();
            jointMats = out.ensureJointMatrices(jointCount);
            out.invMeshWorld.set(pose.worldMatrices[meshNodeIndex(nodeIndex)]).invert();
            float[] inverseBind = skin.inverseBindMatrices();
            for (int i = 0; i < jointCount; i++) {
                int jointNode = skin.joints().get(i);
                out.tmpMat.set(inverseBind, i * 16);
                jointMats[i].set(out.invMeshWorld).mul(pose.worldMatrices[jointNode]).mul(out.tmpMat);
            }
        }

        Matrix4f nodeWorld = pose.worldMatrices[nodeIndex];
        float[] dstPos = out.positions;
        float[] dstNorm = out.normals;
        Vector3f tmpPos = out.tmpPos;
        Vector3f tmpNorm = out.tmpNorm;
        Vector3f accPos = out.accPos;
        Vector3f accNorm = out.accNorm;

        if (jointMats == null) {
            for (int v = 0; v < vertexCount; v++) {
                int p = v * 3;
                tmpPos.set(srcPos[p], srcPos[p + 1], srcPos[p + 2]);
                nodeWorld.transformPosition(tmpPos);
                dstPos[p] = tmpPos.x;
                dstPos[p + 1] = tmpPos.y;
                dstPos[p + 2] = tmpPos.z;
                if (srcNorm != null) {
                    tmpNorm.set(srcNorm[p], srcNorm[p + 1], srcNorm[p + 2]);
                    nodeWorld.transformDirection(tmpNorm).normalize();
                    dstNorm[p] = tmpNorm.x;
                    dstNorm[p + 1] = tmpNorm.y;
                    dstNorm[p + 2] = tmpNorm.z;
                }
            }
        } else {
            for (int v = 0; v < vertexCount; v++) {
                int p = v * 3;
                int jOff = v * 4;
                float sx = srcPos[p], sy = srcPos[p + 1], sz = srcPos[p + 2];
                accPos.set(0.0f, 0.0f, 0.0f);
                if (srcNorm != null) {
                    float snx = srcNorm[p], sny = srcNorm[p + 1], snz = srcNorm[p + 2];
                    accNorm.set(0.0f, 0.0f, 0.0f);
                    for (int inf = 0; inf < 4; inf++) {
                        float w = weights[jOff + inf];
                        if (w == 0.0f) continue;
                        int joint = joints[jOff + inf];
                        if (joint < 0 || joint >= jointCount) continue;
                        Matrix4f jm = jointMats[joint];
                        tmpPos.set(sx, sy, sz);
                        jm.transformPosition(tmpPos);
                        accPos.fma(w, tmpPos);
                        tmpNorm.set(snx, sny, snz);
                        jm.transformDirection(tmpNorm);
                        accNorm.fma(w, tmpNorm);
                    }
                    nodeWorld.transformPosition(accPos);
                    nodeWorld.transformDirection(accNorm).normalize();
                    dstPos[p] = accPos.x;
                    dstPos[p + 1] = accPos.y;
                    dstPos[p + 2] = accPos.z;
                    dstNorm[p] = accNorm.x;
                    dstNorm[p + 1] = accNorm.y;
                    dstNorm[p + 2] = accNorm.z;
                } else {
                    for (int inf = 0; inf < 4; inf++) {
                        float w = weights[jOff + inf];
                        if (w == 0.0f) continue;
                        int joint = joints[jOff + inf];
                        if (joint < 0 || joint >= jointCount) continue;
                        tmpPos.set(sx, sy, sz);
                        jointMats[joint].transformPosition(tmpPos);
                        accPos.fma(w, tmpPos);
                    }
                    nodeWorld.transformPosition(accPos);
                    dstPos[p] = accPos.x;
                    dstPos[p + 1] = accPos.y;
                    dstPos[p + 2] = accPos.z;
                }
            }
        }
        return true;
    }

    private static int meshNodeIndex(int nodeIndex) {
        return nodeIndex;
    }

    private Matrix4f[] jointMatrices(Pose pose, int meshNodeIndex, GltfModel.Skin skin) {
        Matrix4f inverseMeshWorld = new Matrix4f(pose.worldMatrices[meshNodeIndex]).invert();
        float[] inverseBind = skin.inverseBindMatrices();
        Matrix4f[] result = new Matrix4f[skin.joints().size()];
        Matrix4f invBindMat = new Matrix4f();
        for (int i = 0; i < result.length; i++) {
            int jointNode = skin.joints().get(i);
            invBindMat.set(inverseBind, i * 16);
            result[i] = new Matrix4f(inverseMeshWorld)
                    .mul(pose.worldMatrices[jointNode])
                    .mul(invBindMat);
        }
        return result;
    }

    private static Vector3f skinPosition(Vector3f source, int[] joints, float[] weights, int vertex,
                                         Matrix4f[] jointMatrices, Matrix4f nodeWorld) {
        Vector3f result = new Vector3f();
        for (int influence = 0; influence < 4; influence++) {
            float weight = weights[vertex * 4 + influence];
            if (weight == 0) continue;
            int joint = joints[vertex * 4 + influence];
            if (joint < 0 || joint >= jointMatrices.length) continue;
            Vector3f transformed = new Vector3f(source);
            jointMatrices[joint].transformPosition(transformed).mul(weight);
            result.add(transformed);
        }
        nodeWorld.transformPosition(result);
        return result;
    }

    private static Vector3f skinDirection(Vector3f source, int[] joints, float[] weights, int vertex,
                                           Matrix4f[] jointMatrices, Matrix4f nodeWorld) {
        Vector3f result = new Vector3f();
        for (int influence = 0; influence < 4; influence++) {
            float weight = weights[vertex * 4 + influence];
            if (weight == 0) continue;
            int joint = joints[vertex * 4 + influence];
            if (joint < 0 || joint >= jointMatrices.length) continue;
            Vector3f transformed = new Vector3f(source);
            jointMatrices[joint].transformDirection(transformed).mul(weight);
            result.add(transformed);
        }
        nodeWorld.transformDirection(result).normalize();
        return result;
    }

    private void computeWorld(int index, float[][] translations, float[][] rotations, float[][] scales,
                              Matrix4f[] world, int[] visitState) {
        if (visitState[index] == 2) return;
        if (visitState[index] == 1) throw new IllegalArgumentException("Cycle in glTF node hierarchy at node " + index);
        visitState[index] = 1;
        GltfModel.Node node = model.nodes().get(index);
        Matrix4f local;
        if (node.matrix() != null) {
            local = new Matrix4f().set(node.matrix());
        } else {
            float[] t = translations[index];
            float[] r = rotations[index];
            float[] s = scales[index];
            local = new Matrix4f().translation(t[0], t[1], t[2])
                    .rotate(new Quaternionf(r[0], r[1], r[2], r[3]))
                    .scale(s[0], s[1], s[2]);
        }
        int parent = node.parentIndex();
        if (parent >= 0) {
            computeWorld(parent, translations, rotations, scales, world, visitState);
            world[index] = new Matrix4f(world[parent]).mul(local);
        } else {
            world[index] = local;
        }
        visitState[index] = 2;
    }

    private static void sample(GltfModel.Channel channel, float time, float[] target) {
        float[] times = channel.times();
        float[] values = channel.values();
        if (times.length == 0) return;
        int next = Arrays.binarySearch(times, time);
        if (next >= 0) {
            copySample(values, next, channel.components(), target);
            return;
        }
        next = -next - 1;
        if (next <= 0) {
            copySample(values, 0, channel.components(), target);
            return;
        }
        if (next >= times.length) {
            copySample(values, times.length - 1, channel.components(), target);
            return;
        }
        int previous = next - 1;
        if (channel.interpolation() == GltfModel.Channel.Interpolation.STEP) {
            copySample(values, previous, channel.components(), target);
            return;
        }
        float amount = (time - times[previous]) / (times[next] - times[previous]);
        int components = channel.components();
        if (channel.path() == GltfModel.Channel.Path.ROTATION) {
            Quaternionf a = new Quaternionf(values[previous * 4], values[previous * 4 + 1],
                    values[previous * 4 + 2], values[previous * 4 + 3]);
            Quaternionf b = new Quaternionf(values[next * 4], values[next * 4 + 1],
                    values[next * 4 + 2], values[next * 4 + 3]);
            a.slerp(b, amount).normalize();
            target[0] = a.x;
            target[1] = a.y;
            target[2] = a.z;
            target[3] = a.w;
        } else {
            for (int component = 0; component < components; component++) {
                float a = values[previous * components + component];
                float b = values[next * components + component];
                target[component] = a + (b - a) * amount;
            }
        }
    }

    private static void copySample(float[] values, int sample, int components, float[] target) {
        System.arraycopy(values, sample * components, target, 0, components);
    }

    public static final class Pose {
        private final int sceneIndex;
        private final int animationIndex;
        private final float timeSeconds;
        private final Matrix4f[] worldMatrices;
        private final @Nullable Map<String, Vertex[]> coreMorphVertices;

        private Pose(int sceneIndex, int animationIndex, float timeSeconds, Matrix4f[] worldMatrices,
                     @Nullable Map<String, Vertex[]> coreMorphVertices) {
            this.sceneIndex = sceneIndex;
            this.animationIndex = animationIndex;
            this.timeSeconds = timeSeconds;
            this.worldMatrices = worldMatrices;
            this.coreMorphVertices = coreMorphVertices;
        }

        public int sceneIndex() { return sceneIndex; }
        public int animationIndex() { return animationIndex; }
        public float timeSeconds() { return timeSeconds; }
        public boolean hasCoreMorphVertices() { return coreMorphVertices != null; }
        public Matrix4f worldMatrix(int nodeIndex) { return new Matrix4f(worldMatrices[nodeIndex]); }
        public Matrix4f borrowWorldMatrix(int nodeIndex) {
            return nodeIndex >= 0 && nodeIndex < worldMatrices.length ? worldMatrices[nodeIndex] : null;
        }
    }

    public record Vertex(float x, float y, float z, float normalX, float normalY, float normalZ,
                         float u, float v, float red, float green, float blue, float alpha) {}
}
