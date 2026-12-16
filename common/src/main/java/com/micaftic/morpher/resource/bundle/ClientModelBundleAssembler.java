package com.micaftic.morpher.resource.bundle;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.audio.AudioTrackData;
import com.micaftic.morpher.client.ClientModelInfo;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationControllerSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ExtraResourceBundleSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ProjectileBundleSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.VehicleBundleSpec;
import com.micaftic.morpher.client.core.HostMolangRegistry;
import com.micaftic.morpher.client.core.HostMolangScript;
import com.micaftic.morpher.client.model.MainModelData;
import com.micaftic.morpher.client.model.SpecialHandLocatorProfile;
import com.micaftic.morpher.client.texture.OuterFileTexture;
import com.micaftic.morpher.core.compat.oculus.ShadersTextureType;
import com.micaftic.morpher.model.format.ModelMetadata;
import com.micaftic.morpher.resource.models.GeometryDescription;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import com.micaftic.morpher.util.data.OrderedStringMap;
import com.micaftic.morpher.client.render.BuiltModel;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.2.7 §24.1：从 {@code YSMClientMapper} 外提的模型装配编排职责（行为等价，纯搬运）。
 *
 * 编排职责（模型装配策略）在这里，格式处理/几何/动画/音频/贴图/元数据各自委托给
 * {@link TextureDecoder} / {@link TextureAlphaAnalyzer} / {@link GeometryBaker} /
 * {@link AnimationMapper} / {@link AudioResourceMapper} / {@link GuiConfigMapper}。
 * 旧入口 {@code YSMClientMapper.buildParsedBundle} 保留为 delegate（Facade First）。
 */
public final class ClientModelBundleAssembler {

    private ClientModelBundleAssembler() {
    }

    /**
     * 内核原生导入分支（bbmodel / figura / 模型 zip）。
     *
     * <p>legacy 的 {@code BBModelParser} → {@code BBToRawConverter} 链已删除：这里把字节直接交给
     * {@code CoreModelImporter}，几何由 {@code CoreGeometryBaker} 从 {@code ModelDocument.Mesh} 烘成
     * {@link BuiltModel}，动画由 {@code CoreAnimationAdapter} 走内核 {@code BbmodelAnimationLibrary}
     * 采样后写成 {@link ClipSpec}，贴图由 {@code CoreTextureBinder} 从 {@code Material.resources} 绑成
     * {@link OuterFileTexture}。</p>
     *
     * @param data       原始模型字节
     * @param sourceName 判型用的条目名（决定内核 {@code FormatHint}）
     * @param modelId    宿主模型 id
     */
    public static ClientModelInfo buildCoreBundle(byte[] data, String sourceName, String modelId) throws java.io.IOException {
        com.micaftic.morpher.client.model.core.CoreModelImporter.Assembly assembly =
                com.micaftic.morpher.client.model.core.CoreModelImporter.assemble(data, sourceName, modelId);
        assembly.logDiagnostics(modelId);
        return assembly.bundle();
    }

    /** 已装配的 Core 结果取 bundle（调用方已持有 raw / 诊断时用）。 */
    public static ClientModelInfo buildCoreBundle(com.micaftic.morpher.client.model.core.CoreModelImporter.Assembly assembly) {
        return assembly.bundle();
    }

    public static ClientModelInfo buildParsedBundle(RawYsmModel raw, String modelId) {
        com.micaftic.morpher.client.peer.PeerMotionSync.register(modelId, com.micaftic.morpher.peer.PeerModelPolicy.from(raw));
        Map<String, OuterFileTexture> mainTextures = new LinkedHashMap<>();
        int textureCount = Math.max(1, raw.mainEntity.textures.size());

        List<BufferedImage> imagesList = new ArrayList<>();

        for (RawYsmModel.RawTexture rt : raw.mainEntity.textures.values()) {
            if (rt.data == null || rt.data.length == 0) {
                throw new IllegalArgumentException("Missing texture source data: " + rt.name + " (" + rt.hash + ")");
            }
            BufferedImage img = TextureDecoder.decodeToImage(rt.data, rt.imageFormat, rt.width, rt.height);
            imagesList.add(img);

            // The alpha scanner needs the decoded image too: encode this same raster,
            // rather than decoding a second full copy of non-PNG source textures.
            byte[] processedData = TextureDecoder.isPng(rt.data)
                    ? rt.data : TextureDecoder.encodeToPng(img, rt.data);
            OuterFileTexture tex = new OuterFileTexture(processedData, modelId);

            Map<ShadersTextureType, OuterFileTexture> suffixTextures = new LinkedHashMap<>();
            for (RawYsmModel.RawTexture.SubTexture sub : rt.subTextures) {
                if (sub.data == null) continue;
                byte[] processedSubData = TextureDecoder.toPng(sub.data, sub.imageFormat, sub.width, sub.height);
                if (sub.specularType == 1) {
                    suffixTextures.put(ShadersTextureType.NORMAL, new OuterFileTexture(processedSubData, modelId));
                } else if (sub.specularType == 2) {
                    suffixTextures.put(ShadersTextureType.SPECULAR, new OuterFileTexture(processedSubData, modelId));
                }
            }
            tex.setSuffixTextures(suffixTextures);
            String textureName = uniqueTextureName(mainTextures, rt.name, rt.hash);
            if (!textureName.equals(rt.name)) {
                YesSteveModel.LOGGER.warn("[SM] Duplicate texture name '{}' in model '{}'; using '{}'", rt.name, modelId, textureName);
            }
            mainTextures.put(textureName, tex);
        }
        Map<String, OuterFileTexture> avatarTextures = new LinkedHashMap<>();
        for (RawYsmModel.RawMetadata.Author author : raw.metadata.authors) {
            if (author.avatarImage == null) continue;
            byte[] processedAvatarData = TextureDecoder.toPng(author.avatarImage.data, author.avatarImage.format, author.avatarImage.width, author.avatarImage.height);
            OuterFileTexture tex = new OuterFileTexture(processedAvatarData, modelId);
            avatarTextures.put(author.avatarImage.name, tex);
        }
        OrderedStringMap<String, OuterFileTexture> textureMap = GeometryBaker.buildTextureMap(mainTextures);

        GeometryDescription context = GeometryBaker.buildContext(raw.mainEntity.mainModel);

        BufferedImage[] imagesArray = imagesList.toArray(new BufferedImage[0]);
        TextureAlphaAnalyzer mainScanner = raw.mainEntity.mainModel != null ?
                new TextureAlphaAnalyzer(imagesArray, textureCount) : null;
        TextureAlphaAnalyzer armScanner = raw.mainEntity.armModel != null ?
                new TextureAlphaAnalyzer(imagesArray, textureCount) : null;

        Map<String, String> mainParentMap = GeometryBaker.buildParentMap(raw.mainEntity.mainModel);
        SpecialHandLocatorProfile specialHandLocatorProfile = detectSpecialHandLocatorProfile(raw, mainParentMap);

        BuiltModel mainMesh = GeometryBaker.buildMesh(raw.mainEntity.mainModel, context, textureCount, mainScanner, raw.properties.allCutout, specialHandLocatorProfile);
        BuiltModel armMesh = raw.mainEntity.armModel != null ? GeometryBaker.buildMesh(raw.mainEntity.armModel, context, textureCount, armScanner, raw.properties.allCutout) : mainMesh;

        // Only geometry baking reads these images. Do not retain every large raster
        // while parsing animations, scripts, projectile models and vehicles.
        for (BufferedImage image : imagesList) if (image != null) image.flush();
        imagesList.clear();
        java.util.Arrays.fill(imagesArray, null);
        mainScanner = null;
        armScanner = null;

        BuiltModel[] meshes = new BuiltModel[]{mainMesh, armMesh};

        Map<String, AnimationClipSet> animations = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawAnimationFile> entry : raw.mainEntity.animationFiles.entrySet()) {
            animations.put(entry.getKey(), new AnimationClipSet(AnimationMapper.buildAnimations(entry.getValue(), raw.properties.mergeMultilineExpr)));
        }

        // YSM 的主动画命名空间语义：除 fp_arm 外的所有 animation 文件共用一个库、一个片段名只能
        // 解析成一个片段，且 main 优先。宿主在 ModelAssemblyFactory 里按文件顺序 putAll 拍平，
        // 后出现的文件会覆盖 main 的同名片段，方向正好相反；只有这里（按文件分组的数据还在）
        // 才能把 main 的定义保住。详见 docs/2026-12-03/ISSUE_BATCH_1_TRIAGE.md §6.1。
        enforceYsmMainAnimationNamespace(animations, modelId);

        KipfelCompatibility.bind(raw, animations, modelId);

        List<AnimationControllerSet> controllersList = new ArrayList<>();
        if (raw.mainEntity.animationControllerFiles != null) {
            for (RawYsmModel.RawAnimationControllerFile file : raw.mainEntity.animationControllerFiles) {
                Map<String, ControllerSpec> controllerMap = AnimationMapper.buildControllers(file.controllers, raw.properties.mergeMultilineExpr);
                if (!controllerMap.isEmpty()) {
                    controllersList.add(new AnimationControllerSet(controllerMap));
                }
            }
        }

        MainModelData mainModelData = new MainModelData(meshes, animations, controllersList.toArray(new AnimationControllerSet[0]), textureMap, specialHandLocatorProfile, modelId);
        com.micaftic.morpher.client.model.core.CoreClipRuntime coreClipRuntime = resolveCoreClipRuntime(raw, animations);
        mainModelData.setCoreClipRuntime(coreClipRuntime);

        ModelMetadata modelInfo = GuiConfigMapper.buildModelInfo(raw);
        ExtraResourceBundleSpec extraResources = buildExtraResources(raw);
        com.micaftic.morpher.client.animation.molang.AnimationProgramAnalyzer.bind(animations, controllersList, extraResources.getFunctions(), modelId, GuiConfigMapper.programExpressions(raw.properties));
        ProjectileBundleSpec[] extraItemModels = buildExtraItemModels(raw, context, raw.properties.mergeMultilineExpr);
        VehicleBundleSpec[] extraEntityModels = buildExtraEntityModels(raw, context, raw.properties.mergeMultilineExpr);
        Map<String, OuterFileTexture> extraTextures = buildExtraTextures(raw);

        return new ClientModelInfo(mainModelData, extraItemModels, extraEntityModels, extraResources, modelInfo, avatarTextures, extraTextures);
    }

    // ---- 主动画命名空间（YSM ExpressionSet.MAIN 语义）----

    /** YSM 主动画文件名。 */
    private static final String YSM_MAIN_ANIMATION_FILE = "main";

    /** 第一人称手臂文件：YSM 的 {@code ExpressionSet.FP_ARM} 是独立命名空间，不参与合并。 */
    private static final String FIRST_PERSON_ARM_ANIMATION_FILE = "fp_arm";

    private static final int REPORTED_NAMESPACE_CONFLICTS_LIMIT = 8192;
    private static final java.util.Set<String> REPORTED_NAMESPACE_CONFLICTS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 把「除 {@code fp_arm} 外的所有 animation 文件共用一个片段命名空间、且 main 优先」这条 YSM
     * 语义落实到按文件分组的动画数据上：凡是在 {@code main} 里出现过的片段名，都从其余文件里摘掉，
     * 并各报一次 WARN。
     *
     * <p>为什么必须在这里做：{@code ModelAssemblyFactory} 把各文件 {@code putAll} 拍平时按文件顺序
     * 覆盖，后出现的文件（arm / extra / tac / …）会静默顶掉 {@code main} 的同名片段，方向与 YSM
     * 相反；到了 {@code PlayerModelBundle} 只剩一个对象，已经无法判断「这个名字还有没有 main 版本」。</p>
     *
     * <p>摘掉的是<b>非 main 文件里的同名副本</b>，所以 {@code getMainAnimations()} 仍然是「按文件
     * 分组」的结构，只是 arm/extra 组里不再有与 main 冲突的名字；{@code fp_arm} 与它的独立库不受影响。
     * 内核导入（bbmodel/figura）只有一个 {@code animation-main} 文件，这里整体跳过。</p>
     */
    private static void enforceYsmMainAnimationNamespace(Map<String, AnimationClipSet> animations, String modelId) {
        if (animations == null || animations.size() < 2) {
            return;
        }
        AnimationClipSet mainFile = animations.get(YSM_MAIN_ANIMATION_FILE);
        if (mainFile == null) {
            return;
        }
        Map<String, ClipSpec> mainClips = mainFile.getAnimations();
        if (mainClips.isEmpty()) {
            return;
        }
        for (Map.Entry<String, AnimationClipSet> entry : animations.entrySet()) {
            String fileName = entry.getKey();
            if (fileName == null
                    || YSM_MAIN_ANIMATION_FILE.equals(fileName)
                    || FIRST_PERSON_ARM_ANIMATION_FILE.equals(fileName)) {
                continue;
            }
            AnimationClipSet file = entry.getValue();
            if (file == null || file.isEmpty()) {
                continue;
            }
            Map<String, ClipSpec> clips = file.getAnimations();
            Map<String, ClipSpec> kept = null;
            for (Map.Entry<String, ClipSpec> clipEntry : clips.entrySet()) {
                String clipName = clipEntry.getKey();
                if (clipName == null || !mainClips.containsKey(clipName)) {
                    continue;
                }
                if (kept == null) {
                    kept = new LinkedHashMap<>(clips);
                }
                if (reportNamespaceConflict(modelId, fileName, clipName)) {
                    YesSteveModel.LOGGER.warn(
                            "[SM-ANIM] Animation '{}' is declared in '{}' and in '{}'; keeping the 'main' definition "
                                    + "because YSM ExpressionSet.MAIN resolves one clip per name",
                            clipName, YSM_MAIN_ANIMATION_FILE, fileName);
                }
                kept.remove(clipName);
            }
            if (kept != null) {
                animations.put(fileName, new AnimationClipSet(kept));
            }
        }
    }

    private static boolean reportNamespaceConflict(String modelId, String fileName, String clipName) {
        String key = (modelId == null ? "" : modelId) + '\u0000' + fileName + '\u0000' + clipName;
        if (REPORTED_NAMESPACE_CONFLICTS.size() > REPORTED_NAMESPACE_CONFLICTS_LIMIT) {
            REPORTED_NAMESPACE_CONFLICTS.clear();
        }
        return REPORTED_NAMESPACE_CONFLICTS.add(key);
    }

    // ---- 导入策略：特殊手部 locator 推断 ----

    /**
     * 判断是否需要「Carry On 隐藏手部 locator」兼容档。
     *
     * <p><b>已知能力退化（第二波记录）</b>：第二条启发式——扫描动画里
     * {@code Left/RightHandLocator} 的 scale 0 关键帧、且只有 {@code carryon:} 开头的动画才允许——
     * 依赖 legacy {@code BBToRawConverter} 产出的动画结构（每个动画文件独立、按键名索引原始数值），
     * A 链删除后不再存在。{@link com.micaftic.morpher.client.model.core.CoreModelImporter} 现在只做
     * 几何判定（双手 locator 存在且没有剑类骨），因此 bbmodel / figura 模型不会进入
     * {@link SpecialHandLocatorProfile#HAND_LOCATOR_HIDDEN_BY_CARRYON}。
     * 影响面：Carry On 期间作者希望隐藏手部 locator 几何的 bbmodel 会保留手部几何；
     * YSM 原生模型（走本方法）不受影响。恢复方式见 docs/2026-12-02/PLAN_drop-legacy-bbmodel-chain.md。</p>
     */
    public static SpecialHandLocatorProfile detectSpecialHandLocatorProfile(RawYsmModel raw, Map<String, String> parentMap) {
        if (raw == null || raw.mainEntity == null || parentMap == null || parentMap.isEmpty()) {
            return SpecialHandLocatorProfile.NONE;
        }
        if (!GeometryBaker.hasNormalizedExactBone(parentMap, "LeftHandLocator") || !GeometryBaker.hasNormalizedExactBone(parentMap, "RightHandLocator")) {
            return SpecialHandLocatorProfile.NONE;
        }
        if (GeometryBaker.hasNormalizedSwordBone(parentMap, "LeftSword") || GeometryBaker.hasNormalizedSwordBone(parentMap, "RightSword")) {
            return SpecialHandLocatorProfile.NONE;
        }
        for (int i = 2; i <= 8; i++) {
            if (GeometryBaker.hasNormalizedExactBone(parentMap, "LeftHandLocator" + i) || GeometryBaker.hasNormalizedExactBone(parentMap, "RightHandLocator" + i)) {
                return SpecialHandLocatorProfile.NONE;
            }
        }

        boolean handLocatorZero = false;
        for (RawYsmModel.RawAnimationFile animationFile : raw.mainEntity.animationFiles.values()) {
            ScaleZeroScanResult result = scanHandLocatorScaleZero(animationFile);
            if (result.unsafe()) {
                return SpecialHandLocatorProfile.NONE;
            }
            if (result.hasScaleZero()) {
                handLocatorZero = true;
            }
        }
        if (!handLocatorZero) {
            return SpecialHandLocatorProfile.NONE;
        }
        return SpecialHandLocatorProfile.HAND_LOCATOR_HIDDEN_BY_CARRYON;
    }

    private static ScaleZeroScanResult scanHandLocatorScaleZero(RawYsmModel.RawAnimationFile animationFile) {
        if (animationFile == null || animationFile.animations == null) {
            return ScaleZeroScanResult.NONE;
        }
        boolean found = false;
        for (Map.Entry<String, RawYsmModel.RawAnimation> entry : animationFile.animations.entrySet()) {
            RawYsmModel.RawAnimation animation = entry.getValue();
            if (animation == null || animation.boneAnimations == null) {
                continue;
            }
            for (RawYsmModel.RawBoneAnimation boneAnimation : animation.boneAnimations) {
                if (boneAnimation == null || !isPrimaryHandLocatorName(boneAnimation.boneName) || boneAnimation.scale == null || boneAnimation.scale.isEmpty()) {
                    continue;
                }
                for (RawYsmModel.RawKeyframe keyframe : boneAnimation.scale) {
                    KeyframeScaleResult result = isZeroScaleKeyframe(keyframe);
                    if (result == KeyframeScaleResult.UNSAFE) {
                        return ScaleZeroScanResult.UNSAFE;
                    }
                    if (result == KeyframeScaleResult.ZERO) {
                        // A weapon/tool animation can deliberately hide vanilla equipment while
                        // showing authored geometry. Only Carry On's own animations may enable
                        // the compatibility bypass; a model-wide zero-scale heuristic revives it.
                        if (entry.getKey() == null || !entry.getKey().startsWith("carryon:")) {
                            return ScaleZeroScanResult.UNSAFE;
                        }
                        found = true;
                    }
                }
            }
        }
        return found ? ScaleZeroScanResult.FOUND : ScaleZeroScanResult.NONE;
    }

    private static KeyframeScaleResult isZeroScaleKeyframe(RawYsmModel.RawKeyframe keyframe) {
        if (keyframe == null) {
            return KeyframeScaleResult.NONE;
        }
        KeyframeScaleResult post = isZeroScaleData(keyframe.postData);
        if (post == KeyframeScaleResult.UNSAFE) {
            return KeyframeScaleResult.UNSAFE;
        }
        if (!keyframe.hasPreData) {
            return post;
        }
        KeyframeScaleResult pre = isZeroScaleData(keyframe.preData);
        if (pre == KeyframeScaleResult.UNSAFE) {
            return KeyframeScaleResult.UNSAFE;
        }
        return pre == KeyframeScaleResult.ZERO || post == KeyframeScaleResult.ZERO ? KeyframeScaleResult.ZERO : KeyframeScaleResult.NONE;
    }

    private static KeyframeScaleResult isZeroScaleData(Object[] data) {
        if (data == null || data.length < 3) {
            return KeyframeScaleResult.NONE;
        }
        for (int i = 0; i < 3; i++) {
            if (!isSafeZeroValue(data[i])) {
                return data[i] instanceof String ? KeyframeScaleResult.UNSAFE : KeyframeScaleResult.NONE;
            }
        }
        return KeyframeScaleResult.ZERO;
    }

    private static boolean isSafeZeroValue(Object value) {
        if (value instanceof Float) {
            return (Float) value == 0.0f;
        }
        if (value instanceof Number) {
            return ((Number) value).doubleValue() == 0.0d;
        }
        if (value instanceof String) {
            String text = ((String) value).trim();
            if (text.isEmpty()) {
                return false;
            }
            try {
                return Double.parseDouble(text) == 0.0d;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
    }

    private static boolean isPrimaryHandLocatorName(String boneName) {
        String normalized = GeometryBaker.normalizeBoneName(boneName);
        return "lefthandlocator".equals(normalized) || "righthandlocator".equals(normalized);
    }

    private enum ScaleZeroScanResult {
        NONE(false, false),
        FOUND(true, false),
        UNSAFE(false, true);

        private final boolean hasScaleZero;
        private final boolean unsafe;

        ScaleZeroScanResult(boolean hasScaleZero, boolean unsafe) {
            this.hasScaleZero = hasScaleZero;
            this.unsafe = unsafe;
        }

        private boolean hasScaleZero() {
            return this.hasScaleZero;
        }

        private boolean unsafe() {
            return this.unsafe;
        }
    }

    private enum KeyframeScaleResult {
        NONE,
        ZERO,
        UNSAFE
    }

    // ---- 附加资源 / 子实体 ----

    public static ExtraResourceBundleSpec buildExtraResources(RawYsmModel raw) {
        Map<String, AudioTrackData> sounds = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawDataFile> entry : raw.soundFiles.entrySet()) {
            String name = entry.getKey();
            byte[] data = entry.getValue().data;
            AudioTrackData track = AudioResourceMapper.parseAudioTrackData(data);
            if (track != null) {
                if(com.micaftic.morpher.client.LocalDisplayPreferences.snapshot().acceptsSound(data.length,track.getDuration(),track.getSampleRate()))sounds.put(name,track);
                else track.close();
            }
        }

        Map<String, HostMolangScript> functions = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawDataFile> entry : raw.functionFiles.entrySet()) {
            String name = entry.getKey();
            if (com.micaftic.morpher.client.model.core.CoreClipRuntime.isReservedCacheKey(name)) {
                continue;
            }
            byte[] data = entry.getValue().data;
            String molangScript = new String(data, StandardCharsets.UTF_8);
            functions.put(name, HostMolangRegistry.parseExpression(molangScript, true));
        }

        Map<String, Map<String, String>> translations = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawLanguageFile> entry : raw.languageFiles.entrySet()) {
            translations.put(entry.getKey(), entry.getValue().data);
        }

        return new ExtraResourceBundleSpec(sounds, functions, translations);
    }

    private static ProjectileBundleSpec[] buildExtraItemModels(RawYsmModel raw, GeometryDescription context, boolean mergeMultilineExpr) {
        List<ProjectileBundleSpec> list = new ArrayList<>();
        for (Map.Entry<String, RawYsmModel.RawSubEntity> entry : raw.projectiles.entrySet()) {
            RawYsmModel.RawSubEntity sub = entry.getValue();
            ProjectileBundleSpec holder = buildSubEntityHolder(sub, context, 1, mergeMultilineExpr);
            list.add(holder);
        }
        return list.toArray(new ProjectileBundleSpec[0]);
    }

    private static VehicleBundleSpec[] buildExtraEntityModels(RawYsmModel raw, GeometryDescription context, boolean mergeMultilineExpr) {
        List<VehicleBundleSpec> list = new ArrayList<>();
        for (Map.Entry<String, RawYsmModel.RawSubEntity> entry : raw.vehicles.entrySet()) {
            RawYsmModel.RawSubEntity sub = entry.getValue();
            VehicleBundleSpec wrapper = buildSubEntityWrapper(sub, context, 1, mergeMultilineExpr);
            list.add(wrapper);
        }
        return list.toArray(new VehicleBundleSpec[0]);
    }

    private static ProjectileBundleSpec buildSubEntityHolder(RawYsmModel.RawSubEntity sub, GeometryDescription context, int textureCount, boolean mergeMultilineExpr) {
        OuterFileTexture texture = null;
        TextureAlphaAnalyzer subScanner = null;

        if (!sub.textures.isEmpty()) {
            List<BufferedImage> imgList = new ArrayList<>();
            for (RawYsmModel.RawTexture rt : sub.textures.values()) {
                BufferedImage img = TextureDecoder.decodeToImage(rt.data, rt.imageFormat, rt.width, rt.height);
                imgList.add(img);
                if (texture == null) {
                    byte[] processedData = TextureDecoder.isPng(rt.data)
                            ? rt.data : TextureDecoder.encodeToPng(img, rt.data);
                    texture = new OuterFileTexture(processedData, sub.identifier);
                }
            }
            if (sub.model != null) {
                subScanner = new TextureAlphaAnalyzer(imgList.toArray(new BufferedImage[0]), textureCount);
            }
        }

        BuiltModel mesh = GeometryBaker.buildMesh(sub.model, context, textureCount, subScanner, true);
        subScanner = null;

        Map<String, ClipSpec> allAnimations = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawAnimationFile> entry : sub.animationFiles.entrySet()) {
            Map<String, ClipSpec> fileAnims = AnimationMapper.buildAnimations(entry.getValue(), mergeMultilineExpr);
            allAnimations.putAll(fileAnims);
        }
        AnimationClipSet combinedAnim = new AnimationClipSet(allAnimations);

        Map<String, ControllerSpec> controllerMap = new LinkedHashMap<>();
        if (sub.animationControllerFiles != null) {
            for (RawYsmModel.RawAnimationControllerFile file : sub.animationControllerFiles) {
                if (file.controllers != null && !file.controllers.isEmpty()) {
                    controllerMap.putAll(AnimationMapper.buildControllers(file.controllers, mergeMultilineExpr));
                }
            }
        }
        AnimationControllerSet controllers = new AnimationControllerSet(controllerMap);

        String[] matchIds = sub.matchIds != null ? sub.matchIds : new String[]{sub.identifier};
        return new ProjectileBundleSpec(matchIds, mesh, combinedAnim, controllers, texture);
    }

    private static VehicleBundleSpec buildSubEntityWrapper(RawYsmModel.RawSubEntity sub, GeometryDescription context, int textureCount, boolean mergeMultilineExpr) {
        OuterFileTexture texture = null;
        TextureAlphaAnalyzer subScanner = null;

        if (!sub.textures.isEmpty()) {
            List<BufferedImage> imgList = new ArrayList<>();
            for (RawYsmModel.RawTexture rt : sub.textures.values()) {
                BufferedImage img = TextureDecoder.decodeToImage(rt.data, rt.imageFormat, rt.width, rt.height);
                imgList.add(img);
                if (texture == null) {
                    byte[] processedData = TextureDecoder.isPng(rt.data)
                            ? rt.data : TextureDecoder.encodeToPng(img, rt.data);
                    texture = new OuterFileTexture(processedData, sub.identifier);
                }
            }
            if (sub.model != null) {
                subScanner = new TextureAlphaAnalyzer(imgList.toArray(new BufferedImage[0]), textureCount);
            }
        }

        BuiltModel mesh = GeometryBaker.buildMesh(sub.model, context, textureCount, subScanner, true);
        subScanner = null;

        Map<String, ClipSpec> allAnimations = new LinkedHashMap<>();
        for (RawYsmModel.RawAnimationFile animFile : sub.animationFiles.values()) {
            Map<String, ClipSpec> fileAnims = AnimationMapper.buildAnimations(animFile, mergeMultilineExpr);
            allAnimations.putAll(fileAnims);
        }
        AnimationClipSet combinedAnim = new AnimationClipSet(allAnimations);

        Map<String, ControllerSpec> controllerMap = new LinkedHashMap<>();
        if (sub.animationControllerFiles != null) {
            for (RawYsmModel.RawAnimationControllerFile file : sub.animationControllerFiles) {
                if (file.controllers != null && !file.controllers.isEmpty()) {
                    controllerMap.putAll(AnimationMapper.buildControllers(file.controllers, mergeMultilineExpr));
                }
            }
        }
        AnimationControllerSet controllers = new AnimationControllerSet(controllerMap);

        String[] matchIds = sub.matchIds != null ? sub.matchIds : new String[]{sub.identifier};
        return new VehicleBundleSpec(matchIds, mesh, combinedAnim, controllers, texture);
    }

    private static com.micaftic.morpher.client.model.core.CoreClipRuntime resolveCoreClipRuntime(
            RawYsmModel raw,
            Map<String, AnimationClipSet> animations) {
        byte[] bytes = raw.coreArchiveBytes;
        String sourceName = raw.coreArchiveSourceName;
        if ((bytes == null || bytes.length == 0) && raw.functionFiles != null) {
            RawYsmModel.RawDataFile archiveFile = raw.functionFiles.get(
                    com.micaftic.morpher.client.model.core.CoreClipRuntime.CACHE_ARCHIVE_BYTES_KEY);
            if (archiveFile != null && archiveFile.data != null && archiveFile.data.length > 0) {
                bytes = archiveFile.data;
            }
            RawYsmModel.RawDataFile nameFile = raw.functionFiles.get(
                    com.micaftic.morpher.client.model.core.CoreClipRuntime.CACHE_ARCHIVE_NAME_KEY);
            if (nameFile != null && nameFile.data != null && nameFile.data.length > 0) {
                sourceName = new String(nameFile.data, StandardCharsets.UTF_8);
            }
        }
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try (com.micaftic.morpher.client.model.core.CoreModelSource source =
                     com.micaftic.morpher.client.model.core.CoreModelSource.open(
                             bytes, sourceName != null ? sourceName : "cached.bbmodel")) {
            com.micaftic.morpher.client.model.core.CoreClipRuntime runtime =
                    com.micaftic.morpher.client.model.core.CoreClipRuntime.of(
                            source.document(), source.animationLibrary());
            if (runtime != null) {
                AnimationClipSet coreSet = animations.get(
                        com.micaftic.morpher.client.model.core.CoreClipRuntime.ANIMATION_FILE_KEY);
                if (coreSet != null) {
                    for (ClipSpec clip : coreSet.getAnimations().values()) {
                        if (clip != null && runtime.contains(clip.name())) {
                            clip.setCoreRuntime(runtime);
                        }
                    }
                }
            }
            return runtime;
        } catch (Exception e) {
            YesSteveModel.LOGGER.warn("[SM-ANIM] Failed to restore CoreClipRuntime from cached archive '{}': {}",
                    sourceName, e.toString());
            return null;
        }
    }

    private static Map<String, OuterFileTexture> buildExtraTextures(RawYsmModel raw) {
        Map<String, OuterFileTexture> result = new LinkedHashMap<>();
        for (RawYsmModel.RawImage img : raw.properties.backgroundImages) {
            if (img.name != null && !img.name.isEmpty()) {
                byte[] processedData = TextureDecoder.toPng(img.data, img.format, img.width, img.height);
                result.put(img.name, new OuterFileTexture(processedData, img.name));
            }
        }
        return result;
    }

    private static String uniqueTextureName(Map<String, OuterFileTexture> textures, String requestedName, String stableId) {
        String base = requestedName == null || requestedName.isBlank() ? "texture" : requestedName;
        if (!textures.containsKey(base)) return base;
        String suffix = stableId == null || stableId.isBlank() ? "duplicate" : stableId.replaceAll("[^a-zA-Z0-9._-]", "_");
        String candidate = base + "@" + suffix;
        int index = 2;
        while (textures.containsKey(candidate)) candidate = base + "@" + suffix + "-" + index++;
        return candidate;
    }
}
