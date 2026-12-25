package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.ClientModelInfo;
import com.micaftic.morpher.client.core.AnimationCapabilityProfile;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationControllerSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ExtraResourceBundleSpec;
import com.micaftic.morpher.client.model.MainModelData;
import com.micaftic.morpher.client.model.SpecialHandLocatorProfile;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.texture.OuterFileTexture;
import com.micaftic.morpher.model.format.ModelMetadata;
import com.micaftic.morpher.resource.bbmodel.ImportedActionPresetInstaller;
import com.micaftic.morpher.resource.bbmodel.ImportedHumanoidNormalizer;
import com.micaftic.morpher.resource.bbmodel.LocatorInference;
import com.micaftic.morpher.resource.bundle.AnimationMapper;
import com.micaftic.morpher.resource.bundle.GeometryBaker;
import com.micaftic.morpher.resource.bundle.TextureDecoder;
import com.micaftic.morpher.resource.models.AuthorInfo;
import com.micaftic.morpher.resource.models.GeometryDescription;
import com.micaftic.morpher.resource.models.MainModelInfo;
import com.micaftic.morpher.resource.models.Metadata;
import com.micaftic.morpher.resource.models.ModelProperties;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import com.micaftic.morpher.util.data.OrderedStringMap;
import com.micaftic.morpher.util.data.StringMapPair;
import com.micaftic.morpher.util.data.StringPair;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.format.bbmodel.BbmodelAnimationLibrary;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内核导入 → 宿主模型的唯一装配入口（替代原 {@code BBModelParser} +
 * {@code BBToRawConverter} 那一段 legacy 链）。
 *
 * <p>一次导入依次做四件事，每一步都能单独调用（测试与其它入口复用）：
 * <ol>
 *   <li>{@link CoreModelSource#open} —— 内核判型 + 解析（{@code FormatHint.AUTO}）；</li>
 *   <li>{@link CoreGeometryBaker#projectGeometry} —— {@code Skeleton + Mesh} → 宿主几何；</li>
 *   <li>{@link CoreTextureBinder#bind} —— {@code Material.resources} → PNG 字节 + {@link OuterFileTexture}；</li>
 *   <li>{@link CoreAnimationAdapter#adaptToFile} —— 内核动画库 → 宿主 {@code RawAnimation} / {@code ClipSpec}。</li>
 * </ol>
 *
 * <p>「导入策略」仍然是宿主的（不是格式转换）：人形玩家默认缩放、footer 标记
 * {@code sparkle_morpher:bbmodel_import}、手部/鞘翅 locator 推断、vanilla 兜底动作、
 * 表情轮盘默认项——这些沿用上一轮的 {@code ImportedHumanoidNormalizer} /
 * {@code LocatorInference} / {@code ImportedActionPresetInstaller}，行为不变。</p>
 */
public final class CoreModelImporter {

    /** 导入缓存版本：内核适配层语义变化时递增，让旧缓存自然失效。 */
    private static final byte[] IMPORT_CACHE_VERSION =
            "sparkle_morpher:core_bbmodel_import:v1".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    /** 与 {@code ImportedHumanoidNormalizer} 的导入产物 footer 版本保持一致。 */
    private static final int IMPORT_FOOTER_VERSION = ImportedHumanoidNormalizer.IMPORT_FOOTER_VERSION;

    private CoreModelImporter() {
    }

    /**
     * 导入内存里的模型字节，返回宿主可以直接缓存/传输的 {@link RawYsmModel}。
     *
     * <p>这是 {@code LocalModelService} / {@code MemoryModelParser} 的新入口：legacy 的
     * {@code ZipModelSniffer}、{@code BBModelParser}、{@code BBToRawConverter} 全部退场，
     * bbmodel / figura / 模型 zip 一律由内核 {@code SpmModelParser} 判型与解析。</p>
     */
    public static RawYsmModel importModel(byte[] data, String sourceName) throws IOException {
        return assemble(data, sourceName, null).raw();
    }

    /**
     * 完整装配：既产出宿主中间模型（缓存/传输用），也产出直接可用的
     * {@link ClientModelInfo}（几何走 {@link CoreGeometryBaker} → {@link BuiltModel}，
     * 动画走 {@link CoreAnimationAdapter} → {@link AnimationClipSet}，
     * 贴图走 {@link CoreTextureBinder} → {@link OuterFileTexture}）。
     */
    public static Assembly assemble(byte[] data, String sourceName, String modelId) throws IOException {
        try (CoreModelSource source = CoreModelSource.open(data, sourceName)) {
            return assemble(source, modelId);
        }
    }

    /** 已打开的内核句柄 → 宿主模型（句柄仍由调用方持有并关闭）。 */
    public static Assembly assemble(CoreModelSource source, String requestedModelId) {
        ModelDocument document = source.document();
        if (source.kind() == dev.spm.core.api.ModelSourceKind.YSM_V3_CONTAINER) {
            for (String note : source.diagnostics()) YesSteveModel.LOGGER.warn("[SM-MXC] {}", note);
        }
        String modelId = (requestedModelId == null || requestedModelId.isBlank())
                ? defaultModelId(document, source.sourceName()) : requestedModelId;

        CoreTextureBinder.BoundTextures textures = CoreTextureBinder.bind(source, modelId);
        RawYsmModel.RawGeometry geometry = CoreGeometryBaker.projectGeometry(document, modelId, textures.materialUvRects());

        RawYsmModel raw = new RawYsmModel();
        raw.modelId = modelId;
        raw.formatVersion = 65535;
        raw.metadata = new RawYsmModel.RawMetadata();
        raw.metadata.name = document.identity();
        raw.properties = new RawYsmModel.RawProperties();
        raw.properties.sha256 = importCacheSha256(source.sourceBytes());
        raw.properties.defaultTexture = textures.firstName() == null ? "default" : textures.firstName();
        raw.mainEntity = new RawYsmModel.RawMainEntity();
        raw.mainEntity.mainModel = geometry;
        raw.mainEntity.textures.putAll(textures.rawTextures());
        raw.footer = new RawYsmModel.RawFooter();

        if (source.kind() == dev.spm.core.api.ModelSourceKind.YSM_V3_CONTAINER) {
            var adapted = MxcSceneAdapter.apply(source, raw);
            LocatorInference.ensureElytraLocator(geometry);
            LocatorInference.ensureHandLocators(geometry);
            var capabilities = AnimationCapabilityProfile.fromSummary(source.summary().orElse(null));
            return new Assembly(raw, document, buildBundle(raw, textures, modelId, capabilities, true, null, null),
                List.copyOf(source.allDocuments()), List.copyOf(source.diagnostics()),
                capabilities, adapted, null);
        }
        String docFormat = document.sourceFormat() == null ? "" : document.sourceFormat().toLowerCase(java.util.Locale.ROOT);
        boolean isCpmLegacy = "cpm-legacy".equals(docFormat);
        boolean isCpmRemake = "cpm-remake".equals(docFormat);
        boolean isCpm = isCpmLegacy || isCpmRemake;
        CpmRuntimeTemplate cpmTemplate = isCpmLegacy
                ? CpmRuntimeTemplate.legacy(document)
                : (isCpmRemake ? CpmRuntimeTemplate.remake(document, CpmRuntimeTemplate.loadRemakeScript(source)) : null);
        BbmodelAnimationLibrary library = source.animationLibrary();
        RawYsmModel.RawAnimationFile animationFile = CoreClipRuntime.metadataOnlyFile(library);
        if (!animationFile.animations.isEmpty()) {
            raw.mainEntity.animationFiles.put(CoreClipRuntime.ANIMATION_FILE_KEY, animationFile);
        }

        // 控制器：内核 BbmodelControllerLibrary 保住的作者状态机（含作者权重与作者混合/脚本字段）。
        // blend_transition / blend_transitions / blend_via_shortest_path / on_entry / on_exit /
        // sound_effects 由适配层从作者 JSON 搬回宿主 raw（内核执行端支持它们，只是编译期访问器不给），
        // 仍拿不到的字段（particle_effects）显式记 WARN，不再静默丢掉（见 CoreControllerAdapter 的类注释）。
        CoreControllerAdapter.Adapted controllers =
                CoreControllerAdapter.adapt(document, source.controllerLibrary());
        if (!controllers.isEmpty()) {
            raw.mainEntity.animationControllerFiles.add(controllers.file());
        }
        String unsupported = controllers.unsupportedSummary();
        if (unsupported != null) {
            YesSteveModel.LOGGER.warn("[SM-ANIM] {}", unsupported);
        }
        String recovered = controllers.recoveredSummary();
        if (recovered != null) {
            YesSteveModel.LOGGER.debug("[SM-ANIM] {}: {}", modelId, recovered);
        }

        if (source.kind() == dev.spm.core.api.ModelSourceKind.V3D_PACKAGE) {
            // 显式可见的「实验性」：v3d 没有宿主双跑对照，渲染语义不保证（不静默）。
            YesSteveModel.LOGGER.warn("[SM-CORE] {}: experimental source kind {} - geometry projection is not "
                    + "verified for this format (no double-run comparison yet)", modelId, source.kind());
        }
        AnimationCapabilityProfile capabilities =
                AnimationCapabilityProfile.fromSummary(source.summary().orElse(null));
        YesSteveModel.LOGGER.debug("[SM-ANIM] {} : {}", modelId, capabilities.describe());

        // Bedrock 的作者动画用小写骨名（leftarm）、几何用驼峰（LeftArm）：内核保留原文，
        // 宿主必须在自己的 IR 上做一次大小写归一，否则 bedrock 动画绑不上（与切换前直读行为一致）。
        // CPM Legacy / Remake 保留原始骨名供 LegacySession 与大小写敏感的 RemakeSession animation.js 使用。
        if (!isCpm && CoreGeometryBaker.ysmBoneSpace(document)) {
            normalizeBedrockBoneCase(raw);
        }

        // 导入策略（宿主口径，非格式转换）：缩放/footer 标记、locator 推断；
        // CPM 模型使用独立的 LegacySession / RemakeSession 动作器，不套用 bbmodel 兜底动画与轮盘默认项。
        ImportedHumanoidNormalizer.applyImportedPlayerDefaults(raw);
        if (isCpmLegacy) {
            raw.footer.extra = CpmRuntimeTemplate.CPM_LEGACY_EXTRA;
        } else if (isCpmRemake) {
            raw.footer.extra = CpmRuntimeTemplate.CPM_REMAKE_EXTRA;
        }
        LocatorInference.ensureElytraLocator(geometry);
        LocatorInference.ensureHandLocators(geometry);
        if (!isCpm) {
            ImportedActionPresetInstaller.ensureVanillaFallbackAnimations(raw);
            ImportedHumanoidNormalizer.putImportedRouletteDefaults(raw);
        }
        applyFiguraPayload(raw, source);
        if (!isCpm) {
            applyCoreArchivePayload(raw, source);
        }

        CoreClipRuntime clipRuntime = isCpm ? null : CoreClipRuntime.of(document, library);
        return new Assembly(raw, document, buildBundle(raw, textures, modelId, capabilities, false, clipRuntime, cpmTemplate),
                List.copyOf(source.allDocuments()), List.copyOf(source.diagnostics()),
                capabilities, controllers, clipRuntime);
    }

    /** Preserves Core source bytes for C6 cache round-trips via YSMBinarySerializer/Deserializer. */
    private static void applyCoreArchivePayload(RawYsmModel raw, CoreModelSource source) {
        byte[] bytes = source.sourceBytes();
        if (bytes == null || bytes.length == 0) {
            return;
        }
        String sourceName = source.sourceName() != null ? source.sourceName() : "model.bbmodel";
        raw.coreArchiveBytes = bytes;
        raw.coreArchiveSourceName = sourceName;
        raw.functionFiles.put(CoreClipRuntime.CACHE_ARCHIVE_BYTES_KEY,
                new RawYsmModel.RawDataFile("", bytes));
        raw.functionFiles.put(CoreClipRuntime.CACHE_ARCHIVE_NAME_KEY,
                new RawYsmModel.RawDataFile("", sourceName.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    /** figura 归档字节交给运行时桥（Lua 姿态修正）用——与 legacy 链写入的字段一致。 */
    private static void applyFiguraPayload(RawYsmModel raw, CoreModelSource source) {
        byte[] bytes = source.sourceBytes();
        if (bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K') {
            raw.figuraArchiveBytes = bytes;
            raw.figuraSourceName = source.sourceName();
        }
    }

    private static ClientModelInfo buildBundle(RawYsmModel raw, CoreTextureBinder.BoundTextures textures,
                                               String modelId, AnimationCapabilityProfile capabilities, boolean mxc,
                                               @org.jetbrains.annotations.Nullable CoreClipRuntime clipRuntime,
                                               @org.jetbrains.annotations.Nullable CpmRuntimeTemplate cpmTemplate) {
        RawYsmModel.RawGeometry geometry = raw.mainEntity.mainModel;
        GeometryDescription context = textures.description();
        Map<String, String> parentMap = CoreGeometryBaker.parentMap(geometry);
        SpecialHandLocatorProfile handLocators =
                detectSpecialHandLocators(parentMap, geometry);

        int textureCount = Math.max(1, textures.rawTextures().size());
        BuiltModel mainMesh = CoreGeometryBaker.bakeMesh(geometry, context, textures.images(), textureCount,
                raw.properties.allCutout, handLocators);
        // bbmodel / figura 只有一套几何：手臂模型与主体同源（legacy 链同样把 armModel 留空）。
        BuiltModel armMesh = mainMesh;

        // 动画表必须来自已经补齐导入策略的 raw（内核 clip + vanilla 兜底动作），
        // 否则 bundle 与缓存里的 RawYsmModel 会给出两套动作集合。
        Map<String, AnimationClipSet> animations = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawAnimationFile> entry : raw.mainEntity.animationFiles.entrySet()) {
            Map<String, ClipSpec> clips = new LinkedHashMap<>();
            for (RawYsmModel.RawAnimation animation : entry.getValue().animations.values()) {
                if (animation == null || animation.name == null) {
                    continue;
                }
                ClipSpec clip = new ClipSpec(animation.name, animation, List.of(),
                        entry.getKey(), false, false);
                // 只有内核导入的模型才有实测能力；内建预设/兜底动作不挂，避免把「模型没有 cue」
                // 错读成「这条预设 clip 没有 cue」。
                clip.setCapabilities(isCoreClip(entry.getKey()) ? capabilities : null);
                if (isCoreClip(entry.getKey()) && clipRuntime != null && clipRuntime.contains(animation.name)) {
                    clip.setCoreRuntime(clipRuntime);
                }
                clips.put(animation.name, clip);
            }
            if (!clips.isEmpty()) {
                animations.put(entry.getKey(), new AnimationClipSet(clips));
            }
        }

        // 控制器槽：模型自带的控制器优先（computeIfAbsent 语义），与 ModelAssemblyFactory 的合并口径一致。
        AnimationControllerSet[] controllerSets = new AnimationControllerSet[0];
        Map<String, ControllerSpec> controllerMap = new LinkedHashMap<>();
        for (RawYsmModel.RawAnimationControllerFile file : raw.mainEntity.animationControllerFiles) {
            if (file == null || file.controllers == null || file.controllers.isEmpty()) {
                continue;
            }
            for (Map.Entry<String, ControllerSpec> entry
                    : AnimationMapper.buildControllers(file.controllers, false).entrySet()) {
                if (controllerMap.putIfAbsent(entry.getKey(), entry.getValue()) == null) {
                    continue;
                }
                YesSteveModel.LOGGER.warn("[SM-ANIM] Controller '{}' declared twice; the model's own wins",
                        entry.getKey());
            }
        }
        if (!controllerMap.isEmpty()) {
            controllerSets = new AnimationControllerSet[]{new AnimationControllerSet(controllerMap)};
        }

        OrderedStringMap<String, OuterFileTexture> textureMap = textures.orderedTextures();
        MainModelData mainModelData = new MainModelData(
                new BuiltModel[]{mainMesh, armMesh}, animations, controllerSets,
                textureMap, handLocators, modelId);
        mainModelData.setCoreClipRuntime(clipRuntime);
        mainModelData.setCpmRuntimeTemplate(cpmTemplate);

        ModelMetadata info = mxc
                ? com.micaftic.morpher.resource.bundle.GuiConfigMapper.buildModelInfo(raw)
                : buildMetadata(raw, geometry, textureMap);
        ExtraResourceBundleSpec extraResources = !raw.functionFiles.isEmpty()
                ? com.micaftic.morpher.resource.bundle.ClientModelBundleAssembler.buildExtraResources(raw)
                : new ExtraResourceBundleSpec(
                new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>());
        return new ClientModelInfo(mainModelData,
                new com.micaftic.morpher.client.core.HostAnimationAssets.ProjectileBundleSpec[0],
                new com.micaftic.morpher.client.core.HostAnimationAssets.VehicleBundleSpec[0],
                extraResources, info, buildAvatarTextures(raw, modelId), buildExtraTextures(raw, textures));
    }

    private static Map<String, OuterFileTexture> buildAvatarTextures(RawYsmModel raw, String modelId) {
        Map<String, OuterFileTexture> avatars = new LinkedHashMap<>();
        if (raw.metadata != null && raw.metadata.authors != null) {
            for (RawYsmModel.RawMetadata.Author author : raw.metadata.authors) {
                if (author == null || author.avatarImage == null || author.avatarImage.data == null) {
                    continue;
                }
                byte[] png = TextureDecoder.toPng(author.avatarImage.data, author.avatarImage.format,
                        author.avatarImage.width, author.avatarImage.height);
                String name = (author.avatarImage.name != null && !author.avatarImage.name.isBlank())
                        ? author.avatarImage.name : author.name;
                if (name != null && !name.isBlank()) {
                    avatars.put(name, new OuterFileTexture(png, modelId));
                }
            }
        }
        return avatars;
    }

    private static Map<String, OuterFileTexture> buildExtraTextures(
            RawYsmModel raw, CoreTextureBinder.BoundTextures bound) {
        Map<String, OuterFileTexture> result = new LinkedHashMap<>(bound.textures());
        if (raw.properties != null && raw.properties.backgroundImages != null) {
            for (RawYsmModel.RawImage img : raw.properties.backgroundImages) {
                if (img != null && img.name != null && !img.name.isEmpty() && img.data != null) {
                    byte[] png = TextureDecoder.toPng(img.data, img.format, img.width, img.height);
                    result.put(img.name, new OuterFileTexture(png, img.name));
                }
            }
        }
        return Map.copyOf(result);
    }

    /** 动画文件键是否来自内核（只有它带实测能力；vanilla 兜底/轮盘预设是宿主自造）。 */
    private static boolean isCoreClip(String animationFileKey) {
        return CoreClipRuntime.ANIMATION_FILE_KEY.equals(animationFileKey);
    }

    /**
     * 手部 locator 策略：与 legacy 链同口径的**几何**判定——两个手部 locator 存在、没有剑类骨、
     * 没有 {@code LeftHandLocator2..8} 变体时，标记为「被 Carry On 隐藏」。
     *
     * <p>legacy 的第二条启发式（扫描 {@code carryon:*} 动画里的 hand locator scale 0 关键帧）
     * 依赖 A 链产出的动画结构，已随 A 链删除而不再可用：它读的是「每个动画文件里 scale 关键帧
     * 的原始数值」，而新链路的关键帧来自内核采样、且动画表已按宿主语义重写。为了避免把
     * 「动画里恰好有 0 缩放」误当成兼容信号，这里只保留几何判定，并把退化记录在
     * {@code ClientModelBundleAssembler.detectSpecialHandLocatorProfile} 的 javadoc 里。</p>
     */
    private static SpecialHandLocatorProfile detectSpecialHandLocators(Map<String, String> parentMap,
                                                                      RawYsmModel.RawGeometry geometry) {
        return GeometryBaker.hasCarryOnHandLocatorBones(parentMap)
                ? SpecialHandLocatorProfile.HAND_LOCATOR_HIDDEN_BY_CARRYON
                : SpecialHandLocatorProfile.NONE;
    }

    /** Bedrock 边界大小写归一：骨名与动画骨名统一小写（几何用驼峰、动画用小写）。 */
    private static void normalizeBedrockBoneCase(RawYsmModel raw) {
        if (raw == null || raw.mainEntity == null || raw.mainEntity.mainModel == null) {
            return;
        }
        java.util.Map<String, String> rename = new LinkedHashMap<>();
        RawYsmModel.RawGeometry geometry = raw.mainEntity.mainModel;
        for (RawYsmModel.RawBone bone : geometry.bones) {
            if (bone.name == null || bone.name.isEmpty()) {
                continue;
            }
            String lower = bone.name.toLowerCase(java.util.Locale.ROOT);
            if (!lower.equals(bone.name)) {
                rename.put(bone.name, lower);
            }
        }
        for (RawYsmModel.RawBone bone : geometry.bones) {
            if (bone.name != null) {
                bone.name = rename.getOrDefault(bone.name, bone.name);
            }
            if (bone.parentName != null) {
                bone.parentName = rename.getOrDefault(bone.parentName, bone.parentName);
            }
        }
        for (RawYsmModel.RawAnimationFile file : raw.mainEntity.animationFiles.values()) {
            if (file == null || file.animations == null) {
                continue;
            }
            for (RawYsmModel.RawAnimation animation : file.animations.values()) {
                if (animation == null || animation.boneAnimations == null) {
                    continue;
                }
                for (RawYsmModel.RawBoneAnimation boneAnimation : animation.boneAnimations) {
                    if (boneAnimation != null && boneAnimation.boneName != null) {
                        boneAnimation.boneName = boneAnimation.boneName.toLowerCase(java.util.Locale.ROOT);
                    }
                }
            }
        }
    }

    private static ModelMetadata buildMetadata(RawYsmModel raw, RawYsmModel.RawGeometry geometry,
                                               OrderedStringMap<String, OuterFileTexture> textures) {
        Metadata extraInfo = new Metadata(raw.metadata == null ? "" : raw.metadata.name, "", new StringPair("", ""),
                new AuthorInfo[0], new OrderedStringMap<>(new String[0], new String[0]));
        String defaultTexture = textures.isEmpty() ? "default" : textures.getKeyAt(0);
        ModelProperties properties = new ModelProperties(
                ImportedHumanoidNormalizer.importedPlayerScale(),
                ImportedHumanoidNormalizer.importedPlayerScale(),
                defaultTexture,
                "",
                new OrderedStringMap<>(new String[0], new String[0]),
                new com.micaftic.morpher.client.gui.custom.ExtraAnimationButtons[0],
                new StringMapPair[0],
                false,
                false,
                false);
        int bones = geometry == null ? 0 : geometry.bones.size();
        int cubes = 0;
        int faces = 0;
        if (geometry != null) {
            for (RawYsmModel.RawBone bone : geometry.bones) {
                cubes += bone.cubes.size();
                for (RawYsmModel.RawCube cube : bone.cubes) {
                    faces += cube.faces.size();
                }
            }
        }
        String sourceExtra = (raw.footer != null && raw.footer.extra != null && !raw.footer.extra.isBlank())
                ? raw.footer.extra : ImportedHumanoidNormalizer.importSourceExtra();
        return new ModelMetadata(extraInfo, properties, new MainModelInfo(bones, cubes, faces),
                IMPORT_FOOTER_VERSION, raw.properties.sha256, sourceExtra,
                System.currentTimeMillis(), "");
    }

    private static String defaultModelId(ModelDocument document, String sourceName) {
        String identity = document.identity();
        if (identity != null && !identity.isBlank()) {
            int slash = Math.max(identity.lastIndexOf('/'), identity.lastIndexOf('\\'));
            String tail = slash >= 0 ? identity.substring(slash + 1) : identity;
            // 只剥「文件扩展名」后缀：作者写的 identifier（例如 bedrock 的 geometry.model）不是文件名，
            // 原样保留，否则宿主模型 id 会与作者给出的标识漂移。
            String lower = tail.toLowerCase(java.util.Locale.ROOT);
            for (String suffix : new String[]{".geo.json", ".mxc", ".bbmodel", ".figura", ".json"}) {
                if (lower.endsWith(suffix)) {
                    tail = tail.substring(0, tail.length() - suffix.length());
                    break;
                }
            }
            if (!tail.isBlank()) {
                return tail;
            }
        }
        String name = sourceName == null ? "model" : sourceName;
        String lowerName = name.toLowerCase(java.util.Locale.ROOT);
        for (String suffix : new String[]{".geo.json", ".mxc", ".bbmodel", ".figura", ".json"}) {
            if (lowerName.endsWith(suffix)) {
                return name.substring(0, name.length() - suffix.length());
            }
        }
        return name;
    }

    /** 与缓存身份绑定的 SHA-256（含适配层版本，改语义即让旧缓存失效）。 */
    public static String importCacheSha256(byte[] sourceBytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(IMPORT_CACHE_VERSION);
            digest.update((byte) 0);
            digest.update(sourceBytes == null ? new byte[0] : sourceBytes);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("SHA-256 algorithm not available", missing);
        }
    }

    /**
     * 导入缓存身份：缓存目录用它判断「解析语义是否变过」。
     * 与 {@link #importCacheSha256} 共用同一份版本标记，避免两者漂移。
     */
    public static String importCacheIdentity() {
        return new String(IMPORT_CACHE_VERSION, java.nio.charset.StandardCharsets.UTF_8)
                + "\nfooterVersion=" + IMPORT_FOOTER_VERSION;
    }

    /** 一次完整装配的结果。 */
    public record Assembly(RawYsmModel raw, ModelDocument document, ClientModelInfo bundle,
                           List<ModelDocument> documents, List<String> diagnostics,
                           @org.jetbrains.annotations.Nullable AnimationCapabilityProfile capabilities,
                           CoreControllerAdapter.Adapted controllers,
                           @org.jetbrains.annotations.Nullable CoreClipRuntime clipRuntime) {
        public Assembly {
            documents = List.copyOf(documents);
            diagnostics = List.copyOf(diagnostics);
        }

        /** 内核诊断落到日志（导入降级一律可见，不再静默）。 */
        public void logDiagnostics(String modelId) {
            for (String note : this.diagnostics) {
                YesSteveModel.LOGGER.warn("[SM-CORE] {}: {}", modelId, note);
            }
            if (this.controllers == null) {
                return;
            }
            // 仍然拿不到的控制器字段（particle_effects）是 WARN；已从作者 JSON 恢复的字段是
            // 正常搬运，走 DEBUG，避免每个带混合的模型都刷一条警告。
            String unsupported = this.controllers.unsupportedSummary();
            if (unsupported != null) {
                YesSteveModel.LOGGER.warn("[SM-CORE] {}: {}", modelId, unsupported);
            }
            String recovered = this.controllers.recoveredSummary();
            if (recovered != null) {
                YesSteveModel.LOGGER.debug("[SM-CORE] {}: {}", modelId, recovered);
            }
        }
    }
}
