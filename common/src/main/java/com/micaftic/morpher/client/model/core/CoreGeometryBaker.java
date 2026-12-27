package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.client.model.SpecialHandLocatorProfile;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.resource.bundle.GeometryBaker;
import com.micaftic.morpher.resource.bundle.TextureAlphaAnalyzer;
import com.micaftic.morpher.resource.models.GeometryDescription;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.Skeleton;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code ModelDocument}（{@link Skeleton} + {@link ModelDocument.Mesh} + {@link ModelDocument.Locator}）
 * → 宿主几何。
 *
 * <p>两条产出用同一份骨骼/面遍历，避免「烘焙路径」与「缓存投影片」出现两套坐标系：
 * <ul>
 *   <li>{@link #projectGeometry(ModelDocument, String)} → {@link RawYsmModel.RawGeometry}：
 *       宿主模型缓存（YSM 二进制）、对等网传输、静态缩略图仍然消费的中间几何 IR；</li>
 *   <li>{@link #bakeMesh(...)} → {@link BuiltModel}：直接给 {@code ClientModelInfo} 用的烘焙结果，
 *       由宿主唯一的几何后端 {@link GeometryBaker} 完成（骨骼数组、locator 数组、partMask、
 *       可剔除立方体判定、优化统计全部沿用同一条代码路径）。</li>
 * </ul>
 *
 * <p>坐标系/单位换算（与 legacy 链逐项对齐，是「模型不变形」的关键）：
 * <ul>
 *   <li>pivot：内核是 block 单位（bbmodel 的 {@code origin / 16}），宿主 {@code ModelBone.pivot}
 *       与渲染端一致按**像素**用（渲染时再 {@code /16}），所以这里 ×16；X 不取负（两边一致）。</li>
 *   <li>bind rotation：内核是最终局部欧拉弧度且**未取符号**；宿主骨骼旋转按 YSM 语义存
 *       {@code (-x, -y, +z)} 弧度（渲染端 {@code rotateZYX} + X/Y 取负），与 legacy 对 group
 *       rotation 的换算完全相同。</li>
 *   <li>顶点/法线：内核已经是 block 单位（{@code /16}）且已把 cube/origin 旋转烘进顶点，
 *       宿主 RbawFace 同样是 block 单位，直接搬运，不再二次旋转。</li>
 *   <li>UV：内核已归一化到 0..1（含 {@code mirror_uv} 的角点交换），宿主 {@code RawFace.u/v}
 *       也是 0..1，直接搬运。</li>
 * </ul>
 */
public final class CoreGeometryBaker {

    /** 宿主 {@code RawCube.faces} 的稳定方向顺序（与 legacy cube 展开顺序一致）。 */
    private static final String[] DIRECTION_ORDER = {"north", "south", "east", "west", "up", "down"};

    private CoreGeometryBaker() {
    }

    /**
     * 把内核文档投影成宿主中间几何。
     *
     * @param document 内核模型文档
     * @param identifier 几何 identifier（通常是模型 id）
     */
    public static RawYsmModel.RawGeometry projectGeometry(ModelDocument document, String identifier) {
        return projectGeometry(document, identifier, Map.of());
    }

    /**
     * 把内核文档投影成宿主中间几何，可选地按材质索引应用图集 UV 变换
     * （{@code [uOffset, vOffset, uScale, vScale]}，供多贴图 CPM 模型使用）。
     *
     * @param document        内核模型文档
     * @param identifier      几何 identifier（通常是模型 id）
     * @param materialUvRects 材质索引 → UV 变换矩形（可为空）
     */
    public static RawYsmModel.RawGeometry projectGeometry(ModelDocument document, String identifier,
                                                          Map<Integer, float[]> materialUvRects) {
        Skeleton skeleton = document.skeleton();
        BonePose bindPose = document.bindPose();
        RawYsmModel.RawGeometry geometry = new RawYsmModel.RawGeometry();
        geometry.modelType = 1;
        geometry.identifier = identifier == null ? "" : identifier;
        double[] resolution = CoreTextureBinder.documentResolution(document, 64.0, 64.0);
        geometry.textureWidth = (float) resolution[0];
        geometry.textureHeight = (float) resolution[1];
        geometry.visibleBoundsWidth = 0f;
        geometry.visibleBoundsHeight = 0f;
        geometry.visibleBoundsOffset = new float[]{0f, 1.5f, 0f};

        List<String> names = skeleton.names();
        int boneCount = skeleton.boneCount();
        Map<Integer, RawYsmModel.RawBone> bonesByIndex = new LinkedHashMap<>(boneCount * 2);
        for (int index = 0; index < boneCount; index++) {
            RawYsmModel.RawBone bone = new RawYsmModel.RawBone();
            bone.name = names.get(index);
            int parent = skeleton.parent(index);
            bone.parentName = parent >= 0 && parent < boneCount ? names.get(parent) : "";
            // 内核 pivot 是 block 单位；宿主 ModelBone.pivot 按像素存（渲染端 /16）。
            bone.pivot = new float[]{
                    skeleton.pivot(index, 0) * 16f,
                    skeleton.pivot(index, 1) * 16f,
                    skeleton.pivot(index, 2) * 16f};
            float[] rotations = bindPose.rotations();
            int offset = index * 3;
            // 旋转约定按来源分支（实测证据：BedrockGeometryComparisonTest）：
            // · bbmodel / figura：内核给的是**作者 XYZ 序**弧度，宿主骨骼旋转是 (-x,-y,+z) 的 YSM 语义，
            //   这里取符号；多轴组合的完整等价分解由 CoreAnimationAdapter 在写关键帧时做。
            // · bedrock：内核 bedrock 导入器**已经输出 YSM 骨骼空间**（-x,-y,+z），再取符号就是双重取负。
            bone.rotation = ysmBoneSpace(document)
                    ? new float[]{rotations[offset], rotations[offset + 1], rotations[offset + 2]}
                    : new float[]{-rotations[offset], -rotations[offset + 1], rotations[offset + 2]};
            geometry.bones.add(bone);
            bonesByIndex.put(index, bone);
        }

        Map<Integer, float[]> uvRects = materialUvRects == null ? Map.of() : materialUvRects;
        for (ModelDocument.Mesh mesh : document.meshes()) {
            appendMesh(mesh, bonesByIndex, uvRects.get(mesh.materialIndex()));
        }
        return geometry;
    }

    /**
     * 内核 mesh 的「按 (boneIndex, cubeIndex) 聚合」：一个 cube 的 6 个面归到同一个
     * {@link RawYsmModel.RawCube}，面顺序固定，保证同一输入多次导入得到同一份字节。
     */
    private static void appendMesh(ModelDocument.Mesh mesh,
                                   Map<Integer, RawYsmModel.RawBone> bonesByIndex,
                                   float[] uvRect) {
        var faces = mesh.faces();
        if (faces.isEmpty()) {
            return;
        }
        float[] positions = mesh.vertices().positions();
        float[] normals = mesh.vertices().normals();
        float[] uvs = mesh.uvs();
        Map<Long, RawYsmModel.RawCube> cubes = new LinkedHashMap<>();
        List<ModelDocument.Face> ordered = new ArrayList<>(faces);
        ordered.sort((left, right) -> {
            int byBone = Integer.compare(left.boneIndex(), right.boneIndex());
            if (byBone != 0) {
                return byBone;
            }
            int byCube = Integer.compare(left.cubeIndex(), right.cubeIndex());
            if (byCube != 0) {
                return byCube;
            }
            return Integer.compare(directionRank(left.direction()), directionRank(right.direction()));
        });
        for (ModelDocument.Face face : ordered) {
            RawYsmModel.RawBone bone = bonesByIndex.get(face.boneIndex());
            if (bone == null) {
                continue;
            }
            long key = (((long) face.boneIndex()) << 32) | (face.cubeIndex() & 0xffffffffL);
            RawYsmModel.RawCube cube = cubes.get(key);
            if (cube == null) {
                cube = new RawYsmModel.RawCube();
                cubes.put(key, cube);
                bone.cubes.add(cube);
            }
            cube.faces.add(toRawFace(face, positions, normals, uvs, uvRect));
        }
    }

    private static RawYsmModel.RawFace toRawFace(ModelDocument.Face face, float[] positions,
                                                 float[] normals, float[] uvs, float[] uvRect) {
        RawYsmModel.RawFace raw = new RawYsmModel.RawFace();
        int first = face.firstVertex();
        for (int vertex = 0; vertex < 4; vertex++) {
            int source = first + vertex;
            raw.positions[vertex][0] = positions[source * 3];
            raw.positions[vertex][1] = positions[source * 3 + 1];
            raw.positions[vertex][2] = positions[source * 3 + 2];
            float u = uvs[source * 2];
            float v = uvs[source * 2 + 1];
            if (uvRect != null && uvRect.length == 4) {
                u = uvRect[0] + u * uvRect[2];
                v = uvRect[1] + v * uvRect[3];
            }
            raw.u[vertex] = u;
            raw.v[vertex] = v;
        }
        // 内核每个顶点带同一面的法线；取首顶点即可（legacy RawFace 每面一个法线）。
        raw.normal = new float[]{normals[first * 3], normals[first * 3 + 1], normals[first * 3 + 2]};
        return raw;
    }

    private static int directionRank(String direction) {
        String folded = direction == null ? "" : direction.toLowerCase(java.util.Locale.ROOT);
        for (int i = 0; i < DIRECTION_ORDER.length; i++) {
            if (DIRECTION_ORDER[i].equals(folded)) {
                return i;
            }
        }
        return DIRECTION_ORDER.length;
    }

    /**
     * 由中间几何烘焙 {@link BuiltModel}（走宿主唯一几何后端 {@link GeometryBaker}）。
     *
     * @param geometry      {@link #projectGeometry} 的产出
     * @param scanner       透明度分析器（可为 {@code null}，等价于「全部不透明」）
     * @param textureCount  贴图数量（决定 translucency 数组长度）
     * @param allCutout     是否强制面剔除（对齐 {@code properties.allCutout}）
     * @param handLocators  手部 locator 推断策略（{@link SpecialHandLocatorProfile}）
     */
    public static BuiltModel bakeMesh(RawYsmModel.RawGeometry geometry, GeometryDescription context,
                                      int textureCount, TextureAlphaAnalyzer scanner, boolean allCutout,
                                      SpecialHandLocatorProfile handLocators) {
        return GeometryBaker.buildMesh(geometry, context, Math.max(1, textureCount), scanner, allCutout,
                handLocators == null ? SpecialHandLocatorProfile.NONE : handLocators);
    }

    /** 便捷重载：从已解码贴图直接构建透明度分析器并烘焙。 */
    public static BuiltModel bakeMesh(RawYsmModel.RawGeometry geometry, GeometryDescription context,
                                      List<BufferedImage> images, int textureCount, boolean allCutout,
                                      SpecialHandLocatorProfile handLocators) {
        TextureAlphaAnalyzer scanner = null;
        if (images != null && !images.isEmpty() && geometry != null && !geometry.bones.isEmpty()) {
            scanner = new TextureAlphaAnalyzer(images.toArray(new BufferedImage[0]), Math.max(1, textureCount));
        }
        // 光栅归调用方所有：这里不 flush，贴图集合仍需要同一批 BufferedImage 供后续分析/重建使用。
        return bakeMesh(geometry, context, textureCount, scanner, allCutout, handLocators);
    }

    /**
     * 该文档的 bind rotation 是否已经是 YSM 骨骼空间。
     *
     * <p>Bedrock 导入器输出的就是 {@code (-x,-y,+z)}；CPM Legacy / Remake 通过 {@code CpmGeometry}
     * 委托给 {@code BedrockJsonImporter.project}，同样已经输出 {@code (-x,-y,+z)}；
     * bbmodel/figura 输出作者 XYZ 序，需要宿主取符号。判据是 {@link ModelDocument#sourceFormat()}
     * （内核写死的格式标识），不是猜。</p>
     */
    static boolean ysmBoneSpace(ModelDocument document) {
        String format = document.sourceFormat() == null ? "" : document.sourceFormat().toLowerCase(java.util.Locale.ROOT);
        return format.startsWith("bedrock") || format.equals("ysm-v3")
                || format.equals("cpm-legacy") || format.equals("cpm-remake");
    }

    /** 骨骼名 → 父骨名的表（{@code GeometryBaker} 的 locator / partMask 判定需要）。 */
    public static Map<String, String> parentMap(RawYsmModel.RawGeometry geometry) {
        return new HashMap<>(GeometryBaker.buildParentMap(geometry));
    }
}
