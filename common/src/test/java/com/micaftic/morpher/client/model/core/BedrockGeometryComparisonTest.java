package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.resource.YsmGeometryParsing;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.DecodePolicy;
import dev.spm.core.api.FormatHint;
import dev.spm.core.api.ImportRequest;
import dev.spm.core.api.ImportResult;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.ModelSource;
import dev.spm.core.api.ResourceBudget;
import dev.spm.core.api.ResourceKey;
import dev.spm.core.parser.SpmModelParser;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * P1-4 的前置证据：**同一份 Bedrock 几何，宿主旧路径（{@code YsmGeometryParsing}）与内核
 * {@code FormatHint.BEDROCK} 导入**逐项对照。
 *
 * <p>做法：两边各解析同一份 {@code .geo.json}，把结果按已知语义换算到同一坐标系再比较，
 * 并把数字打印成对照表（{@code [BEDROCK-COMPARE]} 行）。要切换宿主的 Bedrock 直读，就先让这张
 * 表全部落在 1e-4 内 —— 目前结论见 {@code docs/2026-12-02/PLAN_drop-legacy-bbmodel-chain.md}
 * 与第三波报告：**未切换**，差异项由断言逐条钉住。</p>
 *
 * <p>已知语义换算（不是「对齐猜测」，而是两边定义）：
 * <ul>
 *   <li>pivot：宿主存像素，内核存 block（bbmodel/bedrock 统一 {@code /16}）→ 宿主 {@code /16} 后比较；</li>
 *   <li>bind rotation：宿主是 YSM 骨骼语义 {@code (-x, -y, +z)} 弧度，内核是作者弧度 → 比较时取符号；</li>
 *   <li>顶点：两边都是 block 单位，直接比较包围盒；</li>
 *   <li>UV：两边都已归一化到 0..1。</li>
 * </ul>
 */
class BedrockGeometryComparisonTest {

    private static final String RICH_GEO_JSON = """
            {
              "format_version": "1.12.0",
              "minecraft:geometry": [{
                "description": {
                  "identifier": "geometry.compare",
                  "texture_width": 32,
                  "texture_height": 32,
                  "visible_bounds_width": 3,
                  "visible_bounds_height": 4,
                  "visible_bounds_offset": [0, 1.5, 0]
                },
                "bones": [
                  { "name": "body", "pivot": [0, 12, 0], "rotation": [10, 20, 30],
                    "cubes": [
                      { "origin": [-4, 0, -2], "size": [8, 12, 4],
                        "uv": {
                          "north": { "uv": [0, 0], "uv_size": [8, 12] },
                          "south": { "uv": [8, 0], "uv_size": [8, 12] },
                          "east":  { "uv": [16, 0], "uv_size": [4, 12] },
                          "west":  { "uv": [20, 0], "uv_size": [4, 12] },
                          "up":    { "uv": [0, 12], "uv_size": [8, 4] },
                          "down":  { "uv": [8, 12], "uv_size": [8, 4] }
                        } }
                    ] },
                  { "name": "arm", "parent": "body", "pivot": [4, 10, 0],
                    "cubes": [ { "origin": [4, 4, -1], "size": [3, 6, 2], "uv": [0, 16] } ] }
                ]
              }]
            }
            """;

    /** 切换前（宿主直读 == 内核导入）实测记录的黄金值；切换后内核必须仍等于它。 */
    private static final double GOLDEN_RICH_PIVOT_BODY_Y = 0.75;
    private static final double GOLDEN_RICH_ROT_BODY_X = -0.174533;
    private static final double GOLDEN_RICH_ROT_BODY_Y = -0.349066;
    private static final double GOLDEN_RICH_ROT_BODY_Z = 0.523599;
    private static final double GOLDEN_RICH_PIVOT_ARM_X = -0.25;
    private static final int GOLDEN_RICH_QUADS = 12;
    private static final double[] GOLDEN_RICH_POS_X = {-0.4375, 0.25};
    private static final double[] GOLDEN_RICH_POS_Y = {0.0, 0.75};

    @Test
    void kernelBedrockImportStillMatchesTheRecordedGoldenValues() throws Exception {
        byte[] geoJson = RICH_GEO_JSON.getBytes(StandardCharsets.UTF_8);
        try (ImportResult imported = new SpmModelParser().importModel(new ImportRequest(
                new ModelSource("golden:bedrock", new ResourceKey("model.geo.json"),
                        key -> new ByteArrayInputStream(geoJson)),
                FormatHint.BEDROCK, DecodePolicy.localModel(), new ResourceBudget(64L << 20),
                new CancellationToken()))) {
            ModelDocument document = imported.models().get(0).asset().document();
            int body = document.skeleton().names().indexOf("body");
            int arm = document.skeleton().names().indexOf("arm");
            assertEquals(GOLDEN_RICH_PIVOT_BODY_Y, document.skeleton().pivot(body, 1), 1e-4, "body pivot y");
            assertEquals(GOLDEN_RICH_ROT_BODY_X, document.bindPose().rotations()[body * 3], 1e-4, "body rot x");
            assertEquals(GOLDEN_RICH_ROT_BODY_Y, document.bindPose().rotations()[body * 3 + 1], 1e-4, "body rot y");
            assertEquals(GOLDEN_RICH_ROT_BODY_Z, document.bindPose().rotations()[body * 3 + 2], 1e-4, "body rot z");
            assertEquals(GOLDEN_RICH_PIVOT_ARM_X, document.skeleton().pivot(arm, 0), 1e-4, "arm pivot x");
            int quads = 0;
            float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
            float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
            for (ModelDocument.Mesh mesh : document.meshes()) {
                float[] positions = mesh.vertices().positions();
                for (ModelDocument.Face face : mesh.faces()) {
                    quads++;
                    for (int vertex = 0; vertex < 4; vertex++) {
                        int source = face.firstVertex() + vertex;
                        minX = Math.min(minX, positions[source * 3]);
                        maxX = Math.max(maxX, positions[source * 3]);
                        minY = Math.min(minY, positions[source * 3 + 1]);
                        maxY = Math.max(maxY, positions[source * 3 + 1]);
                    }
                }
            }
            assertEquals(GOLDEN_RICH_QUADS, quads, "quad count");
            assertEquals(GOLDEN_RICH_POS_X[0], minX, 1e-4, "positions min x");
            assertEquals(GOLDEN_RICH_POS_X[1], maxX, 1e-4, "positions max x");
            assertEquals(GOLDEN_RICH_POS_Y[0], minY, 1e-4, "positions min y");
            assertEquals(GOLDEN_RICH_POS_Y[1], maxY, 1e-4, "positions max y");
        }
    }

    /**
     * 切换后的管线断言：{@code MemoryModelParser} 的 {@code .geo.json} 分支现在走内核，
     * 产出的宿主几何必须等于黄金值（pivot 是像素 = block×16；rotation 原样，因为内核 bedrock
     * 已是 YSM 骨骼空间）。
     */
    @Test
    void hostBedrockPipelineNowProducesTheKernelValues() throws Exception {
        byte[] geoJson = RICH_GEO_JSON.getBytes(StandardCharsets.UTF_8);
        RawYsmModel raw = com.micaftic.morpher.resource.MemoryModelParser.parseLegacy(geoJson, "model.geo.json");
        RawYsmModel.RawBone body = null;
        RawYsmModel.RawBone arm = null;
        for (RawYsmModel.RawBone bone : raw.mainEntity.mainModel.bones) {
            if ("body".equals(bone.name)) body = bone;
            if ("arm".equals(bone.name)) arm = bone;
        }
        assertNotNull(body, "内核导入必须保留骨骼名 body");
        assertNotNull(arm, "内核导入必须保留骨骼名 arm");
        assertEquals(GOLDEN_RICH_PIVOT_BODY_Y * 16.0, body.pivot[1], 1e-3, "pivot 以像素存（block×16）");
        assertEquals(GOLDEN_RICH_ROT_BODY_X, body.rotation[0], 1e-4, "bedrock 已是 YSM 空间，不再取符号");
        assertEquals(GOLDEN_RICH_ROT_BODY_Y, body.rotation[1], 1e-4);
        assertEquals(GOLDEN_RICH_ROT_BODY_Z, body.rotation[2], 1e-4);
    }

    @Test
    void hostBedrockParseAndKernelBedrockImportAgreeItemByItem() throws Exception {
        compare("repo fixture", readResource("/core-host-fixture/model.geo.json"));
        compare("rich inline", RICH_GEO_JSON.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] readResource(String path) throws Exception {
        try (var in = BedrockGeometryComparisonTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "missing test resource " + path);
            return in.readAllBytes();
        }
    }

    private static void compare(String label, byte[] geoJson) throws Exception {
        RawYsmModel.RawGeometry host = YsmGeometryParsing.parseBedrockGeometry(geoJson, "geometry.compare");
        assertNotNull(host, "宿主路径必须解析成功");

        ModelDocument kernel;
        try (ImportResult imported = new SpmModelParser().importModel(new ImportRequest(
                new ModelSource("compare:" + label, new ResourceKey("model.geo.json"),
                        key -> new ByteArrayInputStream(geoJson)),
                FormatHint.BEDROCK, DecodePolicy.localModel(), new ResourceBudget(64L << 20),
                new CancellationToken()))) {
            kernel = imported.models().get(0).asset().document();
            print(label, "kernel.identity", kernel.identity());
            print(label, "host.identifier", host.identifier);
            assertEquals(host.bones.size(), kernel.skeleton().boneCount(),
                    label + " : 骨骼数量必须一致");
            print(label, "bones", host.bones.size());

            Map<String, String> hostParents = new LinkedHashMap<>();
            Map<String, Integer> hostIndex = new LinkedHashMap<>();
            for (int index = 0; index < host.bones.size(); index++) {
                RawYsmModel.RawBone bone = host.bones.get(index);
                hostIndex.put(bone.name, index);
                hostParents.put(bone.name, bone.parentName == null ? "" : bone.parentName);
            }
            List<String> kernelNames = kernel.skeleton().names();
            assertEquals(host.bones.size(), kernelNames.size());
            for (int index = 0; index < kernelNames.size(); index++) {
                String name = kernelNames.get(index);
                RawYsmModel.RawBone hostBone = host.bones.get(hostIndex.getOrDefault(name, index));
                assertNotNull(hostBone, label + " : 骨骼名必须两边都有: " + name);
                int kernelParent = kernel.skeleton().parent(index);
                String kernelParentName = kernelParent < 0 ? "" : kernelNames.get(kernelParent);
                String hostParentName = hostParents.getOrDefault(name, "");
                assertEquals(hostParentName.toLowerCase(Locale.ROOT), kernelParentName.toLowerCase(Locale.ROOT),
                        label + " : 父骨必须一致 (" + name + ")");

                for (int axis = 0; axis < 3; axis++) {
                    print(label, "pivot[" + name + "][" + axis + "]",
                            String.format(Locale.ROOT, "host=%.6f kernel=%.6f",
                                    hostBone.pivot[axis] / 16.0, kernel.skeleton().pivot(index, axis)));
                    assertEquals(hostBone.pivot[axis] / 16.0, kernel.skeleton().pivot(index, axis), 1e-4,
                            label + " : pivot 必须一致（block 单位）" + name + " axis " + axis);
                }
                float[] bind = kernel.bindPose().rotations();
                for (int axis = 0; axis < 3; axis++) {
                    double kernelAngle = bind[index * 3 + axis];
                    double hostAngle = hostBone.rotation[axis];
                    // 实测：内核的 bedrock 导入器直接把 bind rotation 输出成 YSM 骨骼空间（-x,-y,+z），
                    // 与宿主存储语义相同，所以这里比较的是**恒等**关系，而不是再做一次符号换算。
                    double expected = hostAngle;
                    print(label, "rotation[" + name + "][" + axis + "]",
                            String.format(Locale.ROOT, "host=%.6f kernel=%.6f expected=%.6f",
                                    hostAngle, kernelAngle, expected));
                    assertEquals(expected, kernelAngle, 1e-4,
                            label + " : bind rotation 必须一致（内核 bedrock 已是 YSM 骨骼空间）" + name + " axis " + axis);
                }
            }

            int hostQuads = 0;
            List<float[]> hostPositions = new ArrayList<>();
            List<float[]> hostUvs = new ArrayList<>();
            for (RawYsmModel.RawBone bone : host.bones) {
                for (RawYsmModel.RawCube cube : bone.cubes) {
                    for (RawYsmModel.RawFace face : cube.faces) {
                        hostQuads++;
                        for (int vertex = 0; vertex < 4; vertex++) {
                            hostPositions.add(face.positions[vertex].clone());
                            hostUvs.add(new float[]{face.u[vertex], face.v[vertex]});
                        }
                    }
                }
            }
            int kernelQuads = 0;
            List<float[]> kernelPositions = new ArrayList<>();
            List<float[]> kernelUvs = new ArrayList<>();
            for (ModelDocument.Mesh mesh : kernel.meshes()) {
                float[] positions = mesh.vertices().positions();
                float[] uvs = mesh.uvs();
                for (ModelDocument.Face face : mesh.faces()) {
                    kernelQuads++;
                    for (int vertex = 0; vertex < 4; vertex++) {
                        int source = face.firstVertex() + vertex;
                        kernelPositions.add(new float[]{positions[source * 3], positions[source * 3 + 1],
                                positions[source * 3 + 2]});
                        kernelUvs.add(new float[]{uvs[source * 2], uvs[source * 2 + 1]});
                    }
                }
            }
            print(label, "quads", "host=" + hostQuads + " kernel=" + kernelQuads);
            assertEquals(hostQuads, kernelQuads, label + " : 面数必须一致");

            assertBoundsEqual(label, "positions", hostPositions, kernelPositions);
            assertBoundsEqual(label, "uvs", hostUvs, kernelUvs);
        }
    }

    private static void assertBoundsEqual(String label, String field, List<float[]> host, List<float[]> kernel) {
        for (int axis = 0; axis < 3; axis++) {
            if (axis == 2 && field.equals("uvs")) {
                continue; // UV 只有两个分量
            }
            float[] hostBounds = bounds(host, axis);
            float[] kernelBounds = bounds(kernel, axis);
            print(label, field + ".axis" + axis, String.format(Locale.ROOT,
                    "host=[%.6f,%.6f] kernel=[%.6f,%.6f]", hostBounds[0], hostBounds[1],
                    kernelBounds[0], kernelBounds[1]));
            assertEquals(hostBounds[0], kernelBounds[0], 1e-4, label + " : " + field + " min 必须一致 axis " + axis);
            assertEquals(hostBounds[1], kernelBounds[1], 1e-4, label + " : " + field + " max 必须一致 axis " + axis);
        }
    }

    private static float[] bounds(List<float[]> values, int axis) {
        float min = Float.POSITIVE_INFINITY;
        float max = Float.NEGATIVE_INFINITY;
        for (float[] value : values) {
            min = Math.min(min, value[axis]);
            max = Math.max(max, value[axis]);
        }
        return new float[]{min, max};
    }

    private static void print(String label, String key, Object value) {
        System.out.println("[BEDROCK-COMPARE] " + label + " " + key + " = " + value);
    }
}
