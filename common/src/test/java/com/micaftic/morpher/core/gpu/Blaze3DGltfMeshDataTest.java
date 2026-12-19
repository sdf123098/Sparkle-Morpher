package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.resource.gltf.GltfLoader;
import com.micaftic.morpher.resource.gltf.GltfModel;
import com.micaftic.morpher.resource.gltf.GltfSceneEvaluator;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class Blaze3DGltfMeshDataTest {

    @Test
    void weightedSkinningMatrixOutputMatchesCpuGltfSceneEvaluator() throws Exception {
        String gltfJson = """
                {
                  "asset": {"version": "2.0"},
                  "scene": 0,
                  "scenes": [{"nodes": [0, 1]}],
                  "nodes": [
                    {"name": "MeshNode", "mesh": 0, "skin": 0, "translation": [0.25, 0.5, -0.25]},
                    {"name": "JointRoot", "children": [2], "translation": [0.0, 1.0, 0.0]},
                    {"name": "JointTip", "translation": [0.0, 1.0, 0.0]}
                  ],
                  "skins": [{
                    "joints": [1, 2],
                    "inverseBindMatrices": 4
                  }],
                  "meshes": [{
                    "primitives": [{
                      "attributes": {"POSITION": 0, "NORMAL": 1, "JOINTS_0": 2, "WEIGHTS_0": 3},
                      "indices": 5
                    }]
                  }],
                  "animations": [{
                    "name": "swing",
                    "channels": [{
                      "sampler": 0,
                      "target": {"node": 2, "path": "rotation"}
                    }],
                    "samplers": [{
                      "input": 6,
                      "output": 7
                    }]
                  }],
                  "buffers": [{"byteLength": %d, "uri": "%s"}],
                  "bufferViews": [
                    {"buffer": 0, "byteOffset": 0, "byteLength": 36},
                    {"buffer": 0, "byteOffset": 36, "byteLength": 36},
                    {"buffer": 0, "byteOffset": 72, "byteLength": 24},
                    {"buffer": 0, "byteOffset": 96, "byteLength": 48},
                    {"buffer": 0, "byteOffset": 144, "byteLength": 128},
                    {"buffer": 0, "byteOffset": 272, "byteLength": 6},
                    {"buffer": 0, "byteOffset": 280, "byteLength": 8},
                    {"buffer": 0, "byteOffset": 288, "byteLength": 32}
                  ],
                  "accessors": [
                    {"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3"},
                    {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3"},
                    {"bufferView": 2, "componentType": 5123, "count": 3, "type": "VEC4"},
                    {"bufferView": 3, "componentType": 5126, "count": 3, "type": "VEC4"},
                    {"bufferView": 4, "componentType": 5126, "count": 2, "type": "MAT4"},
                    {"bufferView": 5, "componentType": 5123, "count": 3, "type": "SCALAR"},
                    {"bufferView": 6, "componentType": 5126, "count": 2, "type": "SCALAR"},
                    {"bufferView": 7, "componentType": 5126, "count": 2, "type": "VEC4"}
                  ]
                }
                """;
        ByteBuffer bin = ByteBuffer.allocate(320).order(ByteOrder.LITTLE_ENDIAN);
        // 0..36: positions (3 vec3)
        putFloats(bin, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 2f, 0f);
        // 36..72: normals (3 vec3)
        putFloats(bin, 0f, 0f, 1f, 0f, 1f, 0f, 1f, 0f, 0f);
        // 72..96: joints (3 vec4 uint16)
        putShorts(bin, 0, 1, 0, 0, 0, 1, 0, 0, 1, 0, 0, 0);
        // 96..144: weights (3 vec4)
        putFloats(bin, 0.75f, 0.25f, 0f, 0f, 0.4f, 0.6f, 0f, 0f, 1.0f, 0f, 0f, 0f);
        // 144..272: invBindMatrices (2 mat4 column-major)
        new Matrix4f().translation(0f, -1f, 0f).get(144, bin);
        new Matrix4f().translation(0f, -2f, 0f).get(208, bin);
        bin.position(272);
        // 272..278: indices (3 uint16)
        putShorts(bin, 0, 1, 2);
        bin.position(280);
        // 280..288: times
        putFloats(bin, 0f, 1f);
        // 288..320: quats
        putFloats(bin, 0f, 0f, 0f, 1f, 0f, 0f, 0.70710677f, 0.70710677f);

        String dataUri = "data:application/octet-stream;base64,"
                + java.util.Base64.getEncoder().encodeToString(bin.array());
        byte[] jsonBytes = gltfJson.formatted(bin.capacity(), dataUri).getBytes(StandardCharsets.UTF_8);

        GltfModel model = GltfLoader.loadWithManifest(jsonBytes, null, "weighted.gltf").model();
        GltfSceneEvaluator evaluator = new GltfSceneEvaluator(model);
        GltfSceneEvaluator.Pose pose = evaluator.evaluate(0, 0, 0.5f, false);
        GltfSceneEvaluator.Vertex[] cpuVerts = evaluator.transform(pose, 0, 0);

        Blaze3DGltfMeshData gpuData = Blaze3DGltfMeshData.build(model, 0, Blaze3DBonePages.MAX_BONES_PER_PAGE);
        assertNotNull(gpuData);
        try {
            assertEquals(3, gpuData.vertexCount);
            assertEquals(3, gpuData.indexCount);
            assertEquals(2, gpuData.boneCount());
            assertEquals(1, gpuData.drawGroups.size());

            Matrix4f rootPose = new Matrix4f().translation(2f, 3f, -1f).rotateY(0.5f);
            Matrix3f rootNormal = new Matrix3f().rotationY(0.5f);
            ByteBuffer boneBuf = ByteBuffer.allocateDirect(gpuData.boneCount() * Blaze3DGltfMeshData.BONE_BYTES)
                    .order(ByteOrder.nativeOrder());
            assertTrue(Blaze3DGltfMeshData.writeBoneMatrices(pose, rootPose, rootNormal, 0x00F000F0, gpuData, boneBuf));

            // Simulate vertex shader weighted accumulation and compare against CPU evaluator + rootPose.
            for (int v = 0; v < gpuData.vertexCount; v++) {
                int vBase = v * Blaze3DGltfMeshData.VERTEX_STRIDE;
                float px = gpuData.vertices.getFloat(vBase);
                float py = gpuData.vertices.getFloat(vBase + 4);
                float pz = gpuData.vertices.getFloat(vBase + 8);
                Vector3f gpuPos = new Vector3f();
                for (int inf = 0; inf < 4; inf++) {
                    int b = Math.round(gpuData.vertices.getFloat(vBase + 28 + inf * 4));
                    float w = gpuData.vertices.getFloat(vBase + 44 + inf * 4);
                    if (w == 0f || b < 0) continue;
                    Matrix4f mat = new Matrix4f().set(b * Blaze3DGltfMeshData.BONE_BYTES, boneBuf);
                    gpuPos.fma(w, mat.transformPosition(new Vector3f(px, py, pz)));
                }
                Vector3f expectedPos = new Vector3f(cpuVerts[v].x(), cpuVerts[v].y(), cpuVerts[v].z());
                rootPose.transformPosition(expectedPos);
                assertEquals(expectedPos.x, gpuPos.x, 1e-4f);
                assertEquals(expectedPos.y, gpuPos.y, 1e-4f);
                assertEquals(expectedPos.z, gpuPos.z, 1e-4f);
            }
        } finally {
            gpuData.release();
        }
    }

    @Test
    void rejectsModelsExceedingBonePageLimitForCleanCpuFallback() throws Exception {
        ByteBuffer bin = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        putFloats(bin, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f);
        putShorts(bin, 0, 1, 2);
        String dataUri = "data:application/octet-stream;base64,"
                + java.util.Base64.getEncoder().encodeToString(bin.array());
        byte[] json = """
                {
                  "asset": {"version": "2.0"},
                  "scene": 0,
                  "scenes": [{"nodes": [0]}],
                  "nodes": [{"mesh": 0}],
                  "meshes": [{"primitives": [{"attributes": {"POSITION": 0}, "indices": 1}]}],
                  "buffers": [{"byteLength": 44, "uri": "%s"}],
                  "bufferViews": [
                    {"buffer": 0, "byteOffset": 0, "byteLength": 36},
                    {"buffer": 0, "byteOffset": 36, "byteLength": 6}
                  ],
                  "accessors": [
                    {"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3"},
                    {"bufferView": 1, "componentType": 5123, "count": 3, "type": "SCALAR"}
                  ]
                }
                """.formatted(dataUri).getBytes(StandardCharsets.UTF_8);
        GltfModel model = GltfLoader.loadWithManifest(json, null, "minimal.gltf").model();
        // Model requires 1 rigid node bone, so maxBonesPerPage=0 must reject and leave fallback intact.
        assertNull(Blaze3DGltfMeshData.build(model, 0, 0));
        Blaze3DGltfMeshData ok = Blaze3DGltfMeshData.build(model, 0, 1);
        assertNotNull(ok);
        ok.release();
    }

    private static void putFloats(ByteBuffer buf, float... vals) {
        for (float v : vals) buf.putFloat(v);
    }

    private static void putShorts(ByteBuffer buf, int... vals) {
        for (int v : vals) buf.putShort((short) v);
    }
}
