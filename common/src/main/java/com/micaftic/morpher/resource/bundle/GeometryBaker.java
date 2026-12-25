package com.micaftic.morpher.resource.bundle;

import com.micaftic.morpher.RuntimeAccelerationLoader;
import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.model.SpecialHandLocatorProfile;
import com.micaftic.morpher.client.texture.OuterFileTexture;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.resource.ModelOptimizationStats;
import com.micaftic.morpher.resource.models.GeometryDescription;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import com.micaftic.morpher.util.data.OrderedStringMap;
import com.micaftic.morpher.client.render.BuiltModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * 1.2.7 §24.1：从 {@code YSMClientMapper} 外提的几何烘焙职责（行为等价，纯搬运）。
 *
 * 负责 raw YSM 几何 → {@link BuiltModel} 的烘焙：骨骼/立方体/面展开、透明度剔除、
 * cullable 判定、locator 骨名数组构建、优化统计。不含动画、贴图解码或元数据映射。
 */
public final class GeometryBaker {

    /**
     * Glow diagnostics, opt-in via {@code -Dsm.glow.debug=true}; read-only, no behavior change.
     * Reports how many {@code ysmGlow*} bones survived baking with geometry, because a glow bone
     * whose every face samples a fully transparent texel is pruned at bake time (see
     * {@code TextureAlphaAnalyzer.STATE_INVISIBLE} below) and can never be drawn afterwards.
     */
    private static final boolean GLOW_DEBUG = Boolean.getBoolean("sm.glow.debug");

    private GeometryBaker() {
    }

    public static BuiltModel buildMesh(RawYsmModel.RawGeometry rawGeo, GeometryDescription context, int textureCount, TextureAlphaAnalyzer scanner, boolean allCutout) {
        return buildMesh(rawGeo, context, textureCount, scanner, allCutout, SpecialHandLocatorProfile.NONE);
    }

    public static BuiltModel buildMesh(RawYsmModel.RawGeometry rawGeo, GeometryDescription context, int textureCount, TextureAlphaAnalyzer scanner, boolean allCutout, SpecialHandLocatorProfile specialHandLocatorProfile) {
        long bakeStart = System.nanoTime();
        ModelOptimizationStats stats = new ModelOptimizationStats();
        stats.textures = textureCount;
        if (rawGeo == null || rawGeo.bones.isEmpty()) {
            boolean[] fallbackArray = scanner != null ? scanner.getResults() : new boolean[Math.max(1, textureCount)];
            BuiltModel mesh = buildMesh(new ModelBone[0], new HashMap<>(), context, fallbackArray);
            stats.importBakeMillis = (System.nanoTime() - bakeStart) / 1_000_000L;
            mesh.optimizationStats = stats;
            logModelOptimizationStats(stats);
            return mesh;
        }

        int boneCount = rawGeo.bones.size();
        List<ModelBone> geoBones = new ArrayList<>(boneCount);
        List<BuiltModel.BakedBone> bakedBones = new ArrayList<>(boneCount);
        Map<String, String> parentMap = new HashMap<>(Math.max(16, boneCount * 2));
        int glowBoneCount = 0;
        int glowBonesWithoutGeometry = 0;
        StringBuilder glowBonesWithoutGeometryNames = GLOW_DEBUG ? new StringBuilder() : null;

        for (RawYsmModel.RawBone rb : rawGeo.bones) {
            stats.bones++;
            parentMap.put(rb.name, rb.parentName);
            geoBones.add(new ModelBone(rb.name, false, false, false, rb.pivot[0], rb.pivot[1], rb.pivot[2], rb.rotation[0], rb.rotation[1], rb.rotation[2]));

            BuiltModel.BakedBone bb = new BuiltModel.BakedBone();
            bb.name = rb.name;
            if (rb.name.startsWith("ysmGlow")) bb.glow = true;
            bb.pivotX = rb.pivot[0];
            bb.pivotY = rb.pivot[1];
            bb.pivotZ = rb.pivot[2];
            bb.rotX = rb.rotation[0];
            bb.rotY = rb.rotation[1];
            bb.rotZ = rb.rotation[2];
            bb.parentIdx = -1;

            // TODO: 优化算法

            for (RawYsmModel.RawCube rc : rb.cubes) {
                stats.cubes++;
                BuiltModel.BakedCube bc = new BuiltModel.BakedCube();

                int validFaceCount = 0;
                boolean hasTranslucentFace = false;
                boolean hasNegativeSizedFace = false;
                boolean forceCull = allCutout;

                for (RawYsmModel.RawFace rf : rc.faces) {
                    stats.quadsBefore++;
                    if (isDegenerateFace(rf)) {
                        stats.degenerateFaces++;
                        continue;
                    }
                    boolean negativeSizedFace = isNegativeSizedFace(rf);
                    if (negativeSizedFace) {
                        stats.negativeSizedFaces++;
                        hasNegativeSizedFace = true;
                    }
                    int faceState = scanner != null ? scanner.scan(rf) : TextureAlphaAnalyzer.STATE_OPAQUE;

                    if (faceState == TextureAlphaAnalyzer.STATE_INVISIBLE) {
                        stats.prunedInvisibleFaces++;
                        continue;
                    }

                    if (faceState == TextureAlphaAnalyzer.STATE_TRANSLUCENT) {
                        hasTranslucentFace = true;
                        stats.translucentFaces++;
                    } else {
                        stats.opaqueFaces++;
                    }

                    if (forceCull && !hasNegativeSizedFace) {
                        stats.cutoutFaces++;
                    }
                    if (bb.glow) {
                        stats.glowFaces++;
                    }

                    BuiltModel.BakedQuad bq = new BuiltModel.BakedQuad();
                    bq.translucent = scanner == null || scanner.lastFaceHadColoredTranslucent();
                    bq.setNormal(rf.normal[0], rf.normal[1], rf.normal[2]);
                    for (int i = 0; i < 4; i++) {
                        float px = rf.positions[i][0];
                        float py = rf.positions[i][1];
                        float pz = rf.positions[i][2];

                        bq.setVertex(i, px, py, pz, rf.u[i], rf.v[i]);
                    }
                    bc.quads.add(bq);
                    stats.quadsAfter++;
                    validFaceCount++;
                }

                boolean isZeroThickness = true;
                if (!bc.quads.isEmpty()) {
                    BuiltModel.BakedQuad baseQuad = bc.quads.get(0);
                    float baseNormalX = baseQuad.normalX;
                    float baseNormalY = baseQuad.normalY;
                    float baseNormalZ = baseQuad.normalZ;
                    float baseX = baseQuad.x(0);
                    float baseY = baseQuad.y(0);
                    float baseZ = baseQuad.z(0);

                    for (BuiltModel.BakedQuad q : bc.quads) {
                        for (int i = 0; i < 4; i++) {
                            float dx = q.x(i) - baseX;
                            float dy = q.y(i) - baseY;
                            float dz = q.z(i) - baseZ;

                            float distance = dx * baseNormalX + dy * baseNormalY + dz * baseNormalZ;

                            if (Math.abs(distance) > 1e-3f) {
                                isZeroThickness = false;
                                break;
                            }
                        }
                        if (!isZeroThickness) break;
                    }
                } else {
                    isZeroThickness = false;
                }

                if (ConfigPolicies.disableModelFaceCulling()) {
                    bc.cullable = false;
                } else if (hasNegativeSizedFace) {
                    // Closed 3D negative-size cubes (e.g. Trissy's inverted-hull halo/gemstone shells)
                    // rely on backface culling so only the intended inner hull renders; flat/thin
                    // negative-size planes (e.g. emissive eyes, <5 faces or zero-thickness) remain
                    // double-sided so winding inversion cannot make them vanish.
                    bc.cullable = validFaceCount >= 5 && !isZeroThickness && !hasTranslucentFace;
                } else if (hasTranslucentFace) {
                    bc.cullable = false;
                } else if (forceCull) {
                    bc.cullable = true;
                } else if (isZeroThickness && validFaceCount > 1) {
                    bc.cullable = false;
                    stats.zeroThicknessFaces += validFaceCount;
                } else {
                    bc.cullable = validFaceCount >= 5;
                }

                if (!bc.quads.isEmpty()) {
                    bb.cubes.add(bc);
                }
            }
            bakedBones.add(bb);
            if (bb.glow) {
                glowBoneCount++;
                if (bb.cubes.isEmpty()) {
                    glowBonesWithoutGeometry++;
                    if (glowBonesWithoutGeometryNames != null && glowBonesWithoutGeometryNames.length() < 400) {
                        glowBonesWithoutGeometryNames.append(bb.name).append(' ');
                    }
                }
            }
        }

        // 回填父级索引与 partMask，并同步写回 ModelBone（供 Skeleton / 粒子定位器 / 武器替换共享）
        Map<String, Integer> boneIndexByName = new HashMap<>(bakedBones.size() * 2);
        for (int i = 0; i < bakedBones.size(); i++) {
            boneIndexByName.putIfAbsent(bakedBones.get(i).name, i);
        }
        for (int idx = 0; idx < bakedBones.size(); idx++) {
            BuiltModel.BakedBone b = bakedBones.get(idx);
            String parentName = parentMap.get(b.name);
            if (parentName != null && !parentName.isEmpty()) {
                Integer pIdx = boneIndexByName.get(parentName);
                if (pIdx != null && pIdx != idx) {
                    b.parentIdx = pIdx;
                }
            }
            ModelBone mb = geoBones.get(idx);
            mb.parentIdx = b.parentIdx;
            mb.parentName = parentName == null ? "" : parentName;
        }
        int[] parentFirstOrder = BuiltModel.buildParentFirstBoneOrder(bakedBones);
        for (int idx : parentFirstOrder) {
            BuiltModel.BakedBone b = bakedBones.get(idx);
            // 骨名按归一化比较：YSM 原生写 LeftArm，bbmodel / Figura 导入写 rightArm / right_arm，
            // 只比大小写会让导入模型的左右臂分区落空（第一人称手部按 partMask 取几何，会一根骨头都取不到）。
            String normalizedBoneName = normalizeBoneName(b.name);
            if (normalizedBoneName.equals("leftarm")) b.partMask = 1;
            else if (normalizedBoneName.equals("rightarm")) b.partMask = 2;
            else if (normalizedBoneName.equals("background")) b.partMask = 3;
            else if (b.parentIdx != -1) b.partMask = bakedBones.get(b.parentIdx).partMask;
            else b.partMask = 0;
            geoBones.get(idx).partMask = b.partMask;
        }
        finalizeOptimizationStats(bakedBones, stats);

        boolean[] translucencyArray = scanner != null ? scanner.getResults() : new boolean[Math.max(1, textureCount)];
        BuiltModel mesh = buildMesh(geoBones.toArray(new ModelBone[0]), parentMap, context, translucencyArray, specialHandLocatorProfile, false);

        if (GLOW_DEBUG && glowBoneCount > 0) {
            // Diagnostic only: which glow bones can never be drawn because bake-time alpha pruning
            // removed every face (STATE_INVISIBLE), and whether the model will use the translucent
            // render type (which changes how the glow fragments blend).
            StringBuilder translucent = new StringBuilder();
            for (int i = 0; i < translucencyArray.length; i++) {
                if (translucencyArray[i]) {
                    if (translucent.length() > 0) translucent.append(',');
                    translucent.append(i);
                }
            }
            YesSteveModel.LOGGER.info(
                    "[SM-GLOW] bake bones={} glowBones={} glowBonesWithoutGeometry={} names=[{}] translucentTextureIndexes=[{}] prunedInvisibleFaces={}",
                    bakedBones.size(), glowBoneCount, glowBonesWithoutGeometry,
                    glowBonesWithoutGeometryNames == null ? "" : glowBonesWithoutGeometryNames.toString().trim(),
                    translucent, stats.prunedInvisibleFaces);
        }

        mesh.bakedBones = bakedBones;
        mesh.bakedBoneOrder = parentFirstOrder;
        mesh.buildPartMaskBoneRenderOrders();
        mesh.optimizationStats = stats;
        mesh.updateConservativeRenderFlags();
        if (mesh.conservativeRenderOnly) {
            // Per-cube culling is already disabled individually on every negative-sized,
            // translucent, and zero-thickness cube above; keep solid positive-sized cubes cullable.
            logNativeSimdCompatibility(stats);
        }
        stats.importBakeMillis = (System.nanoTime() - bakeStart) / 1_000_000L;
        logModelOptimizationStats(stats);
        mesh.ensureComputeCache();
        return mesh;
    }

    public static BuiltModel buildMesh(ModelBone[] bones, Map<String, String> parentMap, GeometryDescription context, boolean[] translucencyArray) {
        return buildMesh(bones, parentMap, context, translucencyArray, SpecialHandLocatorProfile.NONE);
    }

    public static BuiltModel buildMesh(ModelBone[] bones, Map<String, String> parentMap, GeometryDescription context, boolean[] translucencyArray, SpecialHandLocatorProfile specialHandLocatorProfile) {
        return buildMesh(bones, parentMap, context, translucencyArray, specialHandLocatorProfile, true);
    }

    private static BuiltModel buildMesh(ModelBone[] bones, Map<String, String> parentMap, GeometryDescription context,
                                      boolean[] translucencyArray, SpecialHandLocatorProfile specialHandLocatorProfile,
                                      boolean applyMasks) {
        NormalizedBoneIndex index = NormalizedBoneIndex.of(parentMap);
        String[][] boneNameArrays = buildBoneNameArrays(index, specialHandLocatorProfile);
        // 这里的三面旗标决定「这个模型有没有自定义左右手 / 有没有 Background 层」，是第一人称手部
        // （ReplacePlayerHandRenderEvent#hasArmBone）与首身后景渲染的总开关。
        // 不能直接用 parentMap.containsKey：YSM 原生骨名是 LeftArm/RightArm，bbmodel 与 Figura
        // 导入普遍是 rightArm / right_arm / Left Arm，精确键比对会一律判 false，
        // 表现为 bbmodel 在第一人称下不渲染自定义手、只剩原版史蒂夫的手。
        boolean[] flags = new boolean[]{
                index.hasExact("LeftArm"),
                index.hasExact("RightArm"),
                index.hasExact("Background")};
        BuiltModel mesh = new BuiltModel(bones, boneNameArrays, flags, context, translucencyArray);
        if (applyMasks) {
            applyArmPartMasks(bones, parentMap);
        }
        return mesh;
    }

    /**
     * 给 {@link ModelBone} 打左右臂 / 背景分区标记（{@code partMask} 1/2/3，子骨继承父骨）。
     *
     * <p>烘焙路径（{@code bake}）在 {@code BakedBone} 上已经做过同样的判定并通过
     * {@code parentIdx} 继承；本方法服务不经过烘焙的 {@code buildMesh(ModelBone[], ...)} 调用方，
     * 两处共用同一套归一化判定，避免「裸骨名 + 大写」才生效的隐形约定。</p>
     */
    public static void applyArmPartMasks(ModelBone[] bones, Map<String, String> parentMap) {
        if (bones == null) {
            return;
        }
        for (ModelBone bone : bones) {
            if (bone == null) {
                continue;
            }
            String normalized = normalizeBoneName(bone.getName());
            if (normalized.equals("leftarm")) {
                bone.partMask = 1;
            } else if (normalized.equals("rightarm")) {
                bone.partMask = 2;
            } else if (normalized.equals("background")) {
                bone.partMask = 3;
            }
        }
        if (parentMap == null || parentMap.isEmpty()) {
            return;
        }
        Map<String, Integer> masksByName = new HashMap<>();
        for (ModelBone bone : bones) {
            if (bone != null && bone.partMask != 0) {
                masksByName.putIfAbsent(bone.getName(), bone.partMask);
            }
        }
        for (ModelBone bone : bones) {
            if (bone == null || bone.partMask != 0) {
                continue;
            }
            Integer inherited = inheritedPartMask(bone.getName(), parentMap, masksByName);
            if (inherited != null) {
                bone.partMask = inherited;
            }
        }
    }

    /** 沿 parentMap 向上找第一个带分区标记的祖先（循环/深度保护）。 */
    private static Integer inheritedPartMask(String boneName, Map<String, String> parentMap, Map<String, Integer> masksByName) {
        String current = parentMap.get(boneName);
        for (int depth = 0; current != null && !current.isEmpty() && depth < 64; depth++) {
            Integer mask = masksByName.get(current);
            if (mask != null) {
                return mask;
            }
            String next = parentMap.get(current);
            if (Objects.equals(next, current)) {
                return null;
            }
            current = next;
        }
        return null;
    }

    public static GeometryDescription buildContext(RawYsmModel.RawGeometry model) {
        return new GeometryDescription(
                model.identifier,
                model.textureWidth, // default texture width ratio
                model.textureHeight, // default texture height ratio
                model.visibleBoundsWidth, // offset X
                model.visibleBoundsHeight, // offset Y
                model.visibleBoundsOffset == null
                        ? new double[]{0, 1.5, 0}
                        : IntStream.range(0, model.visibleBoundsOffset.length)
                                .mapToDouble(i -> model.visibleBoundsOffset[i])
                                .toArray()
        );
    }

    public static OrderedStringMap<String, OuterFileTexture> buildTextureMap(Map<String, OuterFileTexture> textures) {
        if (textures.isEmpty()) {
            return new OrderedStringMap<>(new String[0], new OuterFileTexture[0]);
        }
        String[] keys = textures.keySet().toArray(new String[0]);
        OuterFileTexture[] values = textures.values().toArray(new OuterFileTexture[0]);
        return new OrderedStringMap<>(keys, values);
    }

    public static Map<String, String> buildParentMap(RawYsmModel.RawGeometry rawGeo) {
        if (rawGeo == null || rawGeo.bones == null) {
            return new HashMap<>();
        }
        Map<String, String> parentMap = new HashMap<>(Math.max(16, rawGeo.bones.size() * 2));
        for (RawYsmModel.RawBone bone : rawGeo.bones) {
            if (bone != null && bone.name != null && !bone.name.isEmpty()) {
                parentMap.put(bone.name, bone.parentName);
            }
        }
        return parentMap;
    }

    // ---- locator / 骨名解析（assembly policy 依赖的纯几何查表） ----

    /**
     * Single-pass index of normalized bone names preserving {@code parentMap.keySet()} order so
     * multiple locator/flag queries avoid repeatedly scanning large skeletons.
     */
    public static final class NormalizedBoneIndex {
        private final Map<String, String> parentMap;
        private final Map<String, String> byNormalized;

        private NormalizedBoneIndex(Map<String, String> parentMap) {
            this.parentMap = parentMap == null ? Map.of() : parentMap;
            if (this.parentMap.isEmpty()) {
                this.byNormalized = Map.of();
            } else {
                Map<String, String> indexed = new LinkedHashMap<>(Math.max(16, this.parentMap.size() * 2));
                for (String boneName : this.parentMap.keySet()) {
                    indexed.putIfAbsent(normalizeBoneName(boneName), boneName);
                }
                this.byNormalized = indexed;
            }
        }

        public static NormalizedBoneIndex of(Map<String, String> parentMap) {
            return new NormalizedBoneIndex(parentMap);
        }

        public String findExact(String targetBone) {
            if (parentMap.containsKey(targetBone)) {
                return targetBone;
            }
            return byNormalized.get(normalizeBoneName(targetBone));
        }

        public boolean hasExact(String targetBone) {
            return findExact(targetBone) != null;
        }

        public String findSword(String baseName) {
            String exact = findExact(baseName);
            if (exact != null) {
                return exact;
            }
            String normalizedBase = normalizeBoneName(baseName);
            for (Map.Entry<String, String> entry : byNormalized.entrySet()) {
                if (matchesSwordNormalized(entry.getKey(), normalizedBase)) {
                    return entry.getValue();
                }
            }
            return null;
        }

        public boolean hasSword(String baseName) {
            return findSword(baseName) != null;
        }

        public String[] buildPath(String targetBone) {
            return tracePath(findExact(targetBone), parentMap);
        }

        public String[] buildPathFirst(String... targetBones) {
            for (String targetBone : targetBones) {
                String[] path = buildPath(targetBone);
                if (path.length > 0) {
                    return path;
                }
            }
            return new String[0];
        }

        public String[] buildSwordPath(String baseName) {
            return tracePath(findSword(baseName), parentMap);
        }
    }

    /** Returns whether the skeleton's hand/sword locator bones match the Carry On hiding heuristic. */
    public static boolean hasCarryOnHandLocatorBones(Map<String, String> parentMap) {
        if (parentMap == null || parentMap.isEmpty()) {
            return false;
        }
        NormalizedBoneIndex index = NormalizedBoneIndex.of(parentMap);
        if (!index.hasExact("LeftHandLocator") || !index.hasExact("RightHandLocator")) {
            return false;
        }
        if (index.hasSword("LeftSword") || index.hasSword("RightSword")) {
            return false;
        }
        for (int i = 2; i <= 8; i++) {
            if (index.hasExact("LeftHandLocator" + i) || index.hasExact("RightHandLocator" + i)) {
                return false;
            }
        }
        return true;
    }

    private static String[] tracePath(String resolvedTarget, Map<String, String> parentMap) {
        if (resolvedTarget == null) {
            return new String[0];
        }
        List<String> path = new ArrayList<>();
        String current = resolvedTarget;
        while (current != null && !current.isEmpty()) {
            path.add(current);
            current = parentMap.get(current);
        }
        Collections.reverse(path);
        return path.toArray(new String[0]);
    }

    private static boolean matchesSwordNormalized(String normalizedName, String normalizedBase) {
        return normalizedName.equals(normalizedBase)
                || (normalizedName.startsWith(normalizedBase)
                && isDigitsSuffix(normalizedName, normalizedBase.length()));
    }

    private static boolean isDigitsSuffix(String text, int startIndex) {
        for (int i = startIndex, n = text.length(); i < n; i++) {
            if (!Character.isDigit(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    public static String[] buildPath(String targetBone, Map<String, String> parentMap) {
        return tracePath(findBoneName(targetBone, parentMap), parentMap);
    }

    public static String[] buildPathFirst(Map<String, String> parentMap, String... targetBones) {
        for (String targetBone : targetBones) {
            String[] path = buildPath(targetBone, parentMap);
            if (path.length > 0) {
                return path;
            }
        }
        return new String[0];
    }

    public static String[] buildSwordPath(Map<String, String> parentMap, String baseName) {
        String[] path = buildPath(baseName, parentMap);
        if (path.length > 0) {
            return path;
        }
        String normalizedBase = normalizeBoneName(baseName);
        for (String boneName : parentMap.keySet()) {
            String normalizedName = normalizeBoneName(boneName);
            if (normalizedName.startsWith(normalizedBase) && isDigitsSuffix(normalizedName, normalizedBase.length())) {
                return buildPath(boneName, parentMap);
            }
        }
        return new String[0];
    }

    public static String findBoneName(String targetBone, Map<String, String> parentMap) {
        if (parentMap.containsKey(targetBone)) {
            return targetBone;
        }
        String normalizedTarget = normalizeBoneName(targetBone);
        for (String boneName : parentMap.keySet()) {
            if (normalizeBoneName(boneName).equals(normalizedTarget)) {
                return boneName;
            }
        }
        return null;
    }

    public static String normalizeBoneName(String name) {
        if (name == null || name.isEmpty()) {
            return "";
        }
        int len = name.length();
        boolean allNormalized = true;
        for (int i = 0; i < len; i++) {
            char c = name.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9'))) {
                allNormalized = false;
                break;
            }
        }
        if (allNormalized) {
            return name;
        }
        StringBuilder out = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            char c = Character.toLowerCase(name.charAt(i));
            if (Character.isLetterOrDigit(c)) {
                out.append(c);
            }
        }
        return out.toString();
    }

    public static boolean hasNormalizedExactBone(Map<String, String> parentMap, String targetBone) {
        return findBoneName(targetBone, parentMap) != null;
    }

    public static boolean hasNormalizedSwordBone(Map<String, String> parentMap, String baseName) {
        String normalizedBase = normalizeBoneName(baseName);
        for (String boneName : parentMap.keySet()) {
            String normalizedName = normalizeBoneName(boneName);
            if (matchesSwordNormalized(normalizedName, normalizedBase)) {
                return true;
            }
        }
        return false;
    }

    private static String[][] buildBoneNameArrays(Map<String, String> parentMap) {
        return buildBoneNameArrays(NormalizedBoneIndex.of(parentMap), SpecialHandLocatorProfile.NONE);
    }

    private static String[][] buildBoneNameArrays(NormalizedBoneIndex index, SpecialHandLocatorProfile specialHandLocatorProfile) {
        String[][] arrays = new String[37][];

        // 模型骨骼大全
        String[] targetLocators = new String[]{
                "LeftHandLocator",
                "RightHandLocator",
                "ElytraLocator",
                "PistolLocator",
                "RifleLocator",
                "LeftWaistLocator",
                "RightWaistLocator",
                "LeftShoulderLocator",
                "RightShoulderLocator",
                "BladeLocator",
                "SheathLocator",
                "Head",
                "BackpackLocator",
                "LeftHandLocator2",
                "LeftHandLocator3",
                "LeftHandLocator4",
                "LeftHandLocator5",
                "LeftHandLocator6",
                "LeftHandLocator7",
                "LeftHandLocator8",
                "RightHandLocator2",
                "RightHandLocator3",
                "RightHandLocator4",
                "RightHandLocator5",
                "RightHandLocator6",
                "RightHandLocator7",
                "RightHandLocator8",
                "PassengerLocator",
                "PassengerLocator2",
                "PassengerLocator3",
                "PassengerLocator4",
                "PassengerLocator5",
                "PassengerLocator6",
                "PassengerLocator7",
                "PassengerLocator8",
                "LeftSword",
                "RightSword"
        };

        for (int i = 0; i < arrays.length; i++) {
            if (i == 0) {
                arrays[i] = index.buildPathFirst(
                        "LeftHandLocator", "LeftItem", "LeftHand", "LeftPalm", "LeftWrist",
                        "LeftForeArm", "LeftLowerArm", "LeftArm");
            } else if (i == 1) {
                arrays[i] = index.buildPathFirst(
                        "RightHandLocator", "RightItem", "RightHand", "RightPalm", "RightWrist",
                        "RightForeArm", "RightLowerArm", "RightArm");
            } else if (i == 35) {
                arrays[i] = specialHandLocatorProfile == SpecialHandLocatorProfile.HAND_LOCATOR_HIDDEN_BY_CARRYON
                        ? index.buildPath("LeftHandLocator")
                        : index.buildSwordPath("LeftSword");
            } else if (i == 36) {
                arrays[i] = specialHandLocatorProfile == SpecialHandLocatorProfile.HAND_LOCATOR_HIDDEN_BY_CARRYON
                        ? index.buildPath("RightHandLocator")
                        : index.buildSwordPath("RightSword");
            } else if (targetLocators[i] != null && !targetLocators[i].isEmpty()) {
                arrays[i] = index.buildPath(targetLocators[i]);
            } else {
                arrays[i] = new String[0];
            }
        }

        return arrays;
    }

    /**
     * Geometric area of the quad's two-triangle fan (abs cross product of the diagonals / 2).
     * A degenerate quad (coincident vertices, zero area) cannot rasterize any pixel; keeping it
     * only inflates vertices/indices and GPU buffers. Do not confuse with zero UV extent or
     * per-cube zero_size flags: flagged cubes can still carry legitimate faces (cap planes, thin
     * single-face sheets), so only the zero-area quad itself is dropped.
     */
    private static boolean isDegenerateFace(RawYsmModel.RawFace f) {
        float[] p0 = f.positions[0];
        float[] p1 = f.positions[1];
        float[] p2 = f.positions[2];
        float[] p3 = f.positions[3];
        if (p0 == null || p1 == null || p2 == null || p3 == null) return true;
        double d1x = (double) p2[0] - p0[0], d1y = (double) p2[1] - p0[1], d1z = (double) p2[2] - p0[2];
        double d2x = (double) p3[0] - p1[0], d2y = (double) p3[1] - p1[1], d2z = (double) p3[2] - p1[2];
        double cx = d1y * d2z - d1z * d2y;
        double cy = d1z * d2x - d1x * d2z;
        double cz = d1x * d2y - d1y * d2x;
        double doubledArea = Math.sqrt(cx * cx + cy * cy + cz * cz);
        return !(doubledArea > 2.0e-9); // doubles: rejects NaN/infinity/zero-area
    }

    private static boolean isNegativeSizedFace(RawYsmModel.RawFace f) {
        float[] p0 = f.positions[0];
        float[] p1 = f.positions[1];
        float[] p2 = f.positions[2];

        float ax = p1[0] - p0[0];
        float ay = p1[1] - p0[1];
        float az = p1[2] - p0[2];

        float bx = p2[0] - p0[0];
        float by = p2[1] - p0[1];
        float bz = p2[2] - p0[2];

        float nx = ay * bz - az * by;
        float ny = az * bx - ax * bz;
        float nz = ax * by - ay * bx;

        float len2 = nx * nx + ny * ny + nz * nz;
        if (len2 <= 1e-10f) {
            float[] p3 = f.positions[3];

            bx = p3[0] - p0[0];
            by = p3[1] - p0[1];
            bz = p3[2] - p0[2];

            nx = ay * bz - az * by;
            ny = az * bx - ax * bz;
            nz = ax * by - ay * bx;

            len2 = nx * nx + ny * ny + nz * nz;
            if (len2 <= 1e-10f) {
                return false;
            }
        }

        float dot = nx * f.normal[0] + ny * f.normal[1] + nz * f.normal[2];
        return dot < -1e-5f;
    }

    private static void finalizeOptimizationStats(List<BuiltModel.BakedBone> bakedBones, ModelOptimizationStats stats) {
        int totalQuads = 0;
        int totalCubes = 0;
        for (int boneIdx = 0; boneIdx < bakedBones.size(); boneIdx++) {
            BuiltModel.BakedBone bone = bakedBones.get(boneIdx);
            totalCubes += bone.cubes.size();
            for (BuiltModel.BakedCube cube : bone.cubes) {
                totalQuads += cube.quads.size();
                switch (bone.partMask) {
                    case 1 -> stats.partMaskLeftArmQuads += cube.quads.size();
                    case 2 -> stats.partMaskRightArmQuads += cube.quads.size();
                    default -> stats.partMaskAllQuads += cube.quads.size();
                }
            }
        }
        stats.estimatedBakedBytes = estimateBakedBytes(bakedBones.size(), totalCubes, totalQuads);
        stats.estimatedGpuMeshBytes = estimateGpuMeshBytes(totalQuads, bakedBones.size());
        stats.internalFaceCandidatePairs = countConservativeInternalFaceCandidates(bakedBones);
    }

    private static long estimateBakedBytes(int bones, int cubes, int quads) {
        return (long) bones * 96L + (long) cubes * 32L + (long) quads * 160L;
    }

    private static long estimateGpuMeshBytes(int quads, int bones) {
        long vertexBytes = (long) quads * 4L * 32L;
        long indexBytes = (long) quads * 6L * Integer.BYTES;
        long boneBytes = (long) bones * 144L * 2L;
        return vertexBytes + indexBytes + boneBytes;
    }

    private static int countConservativeInternalFaceCandidates(List<BuiltModel.BakedBone> bakedBones) {
        Map<FaceAuditKey, int[]> buckets = new HashMap<>();
        for (int boneIdx = 0; boneIdx < bakedBones.size(); boneIdx++) {
            BuiltModel.BakedBone bone = bakedBones.get(boneIdx);
            if (bone.glow) {
                continue;
            }
            for (BuiltModel.BakedCube cube : bone.cubes) {
                for (BuiltModel.BakedQuad quad : cube.quads) {
                    int axis = dominantAxis(quad.normalX, quad.normalY, quad.normalZ);
                    if (axis < 0 || isZeroAreaQuad(quad, axis)) {
                        continue;
                    }
                    int sign = normalSign(quad, axis);
                    if (sign == 0) {
                        continue;
                    }
                    FaceAuditKey key = FaceAuditKey.from(boneIdx, bone.partMask, axis, quad);
                    int[] counts = buckets.computeIfAbsent(key, ignored -> new int[2]);
                    counts[sign > 0 ? 1 : 0]++;
                }
            }
        }
        int pairs = 0;
        for (int[] counts : buckets.values()) {
            pairs += Math.min(counts[0], counts[1]);
        }
        return pairs;
    }

    private static int dominantAxis(float x, float y, float z) {
        float ax = Math.abs(x);
        float ay = Math.abs(y);
        float az = Math.abs(z);
        if (ax < 0.999f && ay < 0.999f && az < 0.999f) {
            return -1;
        }
        if (ax >= ay && ax >= az) return 0;
        if (ay >= az) return 1;
        return 2;
    }

    private static int normalSign(BuiltModel.BakedQuad quad, int axis) {
        float value = switch (axis) {
            case 0 -> quad.normalX;
            case 1 -> quad.normalY;
            default -> quad.normalZ;
        };
        if (value > 0.999f) return 1;
        if (value < -0.999f) return -1;
        return 0;
    }

    private static boolean isZeroAreaQuad(BuiltModel.BakedQuad quad, int axis) {
        float minA = Float.POSITIVE_INFINITY;
        float maxA = Float.NEGATIVE_INFINITY;
        float minB = Float.POSITIVE_INFINITY;
        float maxB = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            float a;
            float b;
            if (axis == 0) {
                a = quad.y(i);
                b = quad.z(i);
            } else if (axis == 1) {
                a = quad.x(i);
                b = quad.z(i);
            } else {
                a = quad.x(i);
                b = quad.y(i);
            }
            minA = Math.min(minA, a);
            maxA = Math.max(maxA, a);
            minB = Math.min(minB, b);
            maxB = Math.max(maxB, b);
        }
        return Math.abs(maxA - minA) <= 1.0e-4f || Math.abs(maxB - minB) <= 1.0e-4f;
    }

    private record FaceAuditKey(int boneIndex, int partMask, int axis, int plane, int minA, int maxA, int minB, int maxB) {
        static FaceAuditKey from(int boneIndex, int partMask, int axis, BuiltModel.BakedQuad quad) {
            float planeValue;
            float minA = Float.POSITIVE_INFINITY;
            float maxA = Float.NEGATIVE_INFINITY;
            float minB = Float.POSITIVE_INFINITY;
            float maxB = Float.NEGATIVE_INFINITY;
            if (axis == 0) {
                planeValue = quad.x(0);
            } else if (axis == 1) {
                planeValue = quad.y(0);
            } else {
                planeValue = quad.z(0);
            }
            for (int i = 0; i < 4; i++) {
                float a;
                float b;
                if (axis == 0) {
                    a = quad.y(i);
                    b = quad.z(i);
                } else if (axis == 1) {
                    a = quad.x(i);
                    b = quad.z(i);
                } else {
                    a = quad.x(i);
                    b = quad.y(i);
                }
                minA = Math.min(minA, a);
                maxA = Math.max(maxA, a);
                minB = Math.min(minB, b);
                maxB = Math.max(maxB, b);
            }
            return new FaceAuditKey(
                    boneIndex,
                    partMask,
                    axis,
                    quantize(planeValue),
                    quantize(minA),
                    quantize(maxA),
                    quantize(minB),
                    quantize(maxB)
            );
        }

        private static int quantize(float value) {
            return Math.round(value * 1000.0f);
        }
    }

    private static void logModelOptimizationStats(ModelOptimizationStats stats) {
        if (ConfigPolicies.diagnostics().modelImportPerformanceLog()) {
            YesSteveModel.LOGGER.info("[SM][Perf] model optimization {}", stats.toLogString());
        }
    }

    private static void logNativeSimdCompatibility(ModelOptimizationStats stats) {
        if (ConfigPolicies.graphics().nativeSimdCompatibilityLog()) {
            YesSteveModel.LOGGER.info(
                    "[SM-NATIVE-COMPAT] special model safeguard applied: action=disableNativeCullableCubes renderFallback=javaWhenNativeSimdSelected {}",
                    stats.toLogString()
            );
        }
    }
}
