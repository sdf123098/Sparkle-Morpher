package com.micaftic.morpher.resource;

import com.micaftic.morpher.client.animation.BedrockAnimationMapping;
import com.micaftic.morpher.client.model.core.CoreModelImporter;
import com.micaftic.morpher.client.model.core.CoreModelSource;
import com.micaftic.morpher.core.security.YsmCrypt;
import com.micaftic.morpher.legacy.compat.LegacyCompatModelFormat;
import com.micaftic.morpher.resource.gltf.GltfLoadResult;
import com.micaftic.morpher.resource.gltf.GltfLoader;
import com.micaftic.morpher.resource.pojo.RawYsmModel;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 从内存字节解析模型（M2）：不写临时文件，按文件名分发 YSM / ZIP / bbmodel /
 * Bedrock geometry / 自包含 glTF。
 *
 * <p>bbmodel、Figura 与模型 zip 一律交给内核（{@link CoreModelImporter} →
 * {@code SpmModelParser} 的 {@code FormatHint.AUTO} 判型）；宿主自己的 legacy
 * {@code ZipModelSniffer} / {@code BBModelParser} / {@code BBToRawConverter} 已删除。</p>
 *
 * <p>ZIP 展开复用 {@link ModelResourceContainer#zipBytes(byte[])} 的限额与根目录剥离语义；
 * glTF 只接受自包含 GLB 或 data-URI，外部 buffer/image 直接报不支持。</p>
 */
public final class MemoryModelParser {

    /** 单个 zip 条目上限，与既有导入路径一致。 */
    private static final long ZIP_ENTRY_LIMIT_BYTES = 64L * 1024 * 1024;

    public enum Kind {
        YSM,
        MXC,
        ZIP,
        BBMODEL,
        BEDROCK_GEO,
        GLTF,
        UNKNOWN
    }

    private MemoryModelParser() {
    }

    public static Kind detectKind(String fileName) {
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mxc")) return Kind.MXC;
        if (lower.endsWith(".ysm")) return Kind.YSM;
        if (lower.endsWith(".zip") || lower.endsWith(".figura")) return Kind.ZIP;
        if (lower.endsWith(".bbmodel")) return Kind.BBMODEL;
        if (lower.endsWith(".geo.json") || lower.endsWith("geometry.json")) return Kind.BEDROCK_GEO;
        if (lower.endsWith(".gltf") || lower.endsWith(".glb")) return Kind.GLTF;
        return Kind.UNKNOWN;
    }

    public static boolean isGltf(String fileName) {
        return detectKind(fileName) == Kind.GLTF;
    }

    /** 解析 legacy（RawYsmModel）格式；glTF 必须走 {@link #parseGltf(byte[], String)}。 */
    public static RawYsmModel parseLegacy(byte[] data, String fileName) throws Exception {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Model source is empty: " + fileName);
        }
        return switch (detectKind(fileName)) {
            case YSM -> parseYsm(data, fileName);
            case ZIP -> parseZip(data, fileName);
            case BBMODEL, MXC -> CoreModelImporter.importModel(data, fileName);
            case BEDROCK_GEO -> parseBedrockGeo(data, fileName);
            case GLTF -> throw new IllegalArgumentException(
                    "glTF must be parsed through the glTF pipeline: " + fileName);
            case UNKNOWN -> throw new IllegalArgumentException("Unsupported model import type: " + fileName);
        };
    }

    /**
     * 解析自包含 glTF/GLB。{@code baseDirectory == null} 让外部 buffer/image
     * 明确失败（"cannot be resolved without a base directory"），不会偷偷读盘。
     */
    public static GltfLoadResult parseGltf(byte[] data, String fileName) throws IOException {
        if (data == null || data.length == 0) {
            throw new IOException("glTF source is empty: " + fileName);
        }
        return GltfLoader.loadWithManifest(data, null, fileName);
    }

    private static RawYsmModel parseYsm(byte[] data, String source) throws Exception {
        int ysmCryptoVersion = LegacyCompatModelFormat.detectCryptoVersion(data);
        if (ysmCryptoVersion == 1 || ysmCryptoVersion == 2) {
            try (YSMFolderDeserializer deserializer =
                         new YSMFolderDeserializer(LegacyCompatModelFormat.read(data))) {
                return deserializer.deserialize();
            }
        }
        try {
            byte[] decrypted = YsmCrypt.decryptYsmFile(data);
            try (YSMBinaryDeserializer deserializer = new YSMBinaryDeserializer(decrypted)) {
                RawYsmModel rawModel = deserializer.deserializeKeepOpen();
                deserializer.parseYSMFooter(rawModel);
                return rawModel;
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid model: " + source, e);
        }
    }

    /**
     * zip 分发：分支由内核 {@link CoreModelSource#route} 的分类结果决定（宿主不再自己嗅探条目名）。
     *
     * <ul>
     *   <li>{@code YSM_NATIVE}（{@code ysm.json} / {@code main.json}+{@code arm.json}）→ 宿主 YSM 原生；</li>
     *   <li>{@code BEDROCK_PACK} → 宿主既有 Bedrock 直读；</li>
     *   <li>{@code GLTF} → 不支持（glTF 必须单文件走 {@link #parseGltf}）；</li>
     *   <li>其余（Figura 包 / bbmodel 工程包 / 未识别）→ 内核导入。</li>
     * </ul>
     */
    private static RawYsmModel parseZip(byte[] data, String fileName) throws Exception {
        CoreModelSource.HostRoute route = CoreModelSource.route(data, fileName);
        return switch (route) {
            case YSM_NATIVE -> {
                try (YSMFolderDeserializer deserializer = new YSMFolderDeserializer(data)) {
                    yield deserializer.deserialize();
                }
            }
            // Bedrock 包：内核 1.3.6 的 BEDROCK 适配器输出已是 YSM 骨骼空间，与宿主旧直读 1e-4 内一致
            // （BedrockGeometryComparisonTest 的黄金值），因此切到内核，宿主不再自己解 bedrock 包。
            case BEDROCK_PACK -> CoreModelImporter.importModel(data, fileName);
            case GLTF -> throw new IllegalArgumentException(
                    "glTF must be parsed through the glTF pipeline: " + fileName);
            case FIGURA_PACKAGE, BBMODEL_PROJECT, BBMODEL_PACK, KERNEL_AS_IS ->
                    CoreModelImporter.importModel(data, fileName);
        };
    }

    /**
     * 单文件 Bedrock 几何：切到内核 BEDROCK 适配器（不再调用 {@code YsmGeometryParsing}）。
     *
     * <p>{@code YsmGeometryParsing} 仍保留给 YSM 自己的 bedrock-格式几何使用（{@code parseGeometry}），
     * 只是不再服务独立的 {@code .geo.json} / bedrock 包导入。</p>
     */
    private static RawYsmModel parseBedrockGeo(byte[] data, String fileName) throws Exception {
        RawYsmModel raw = CoreModelImporter.importModel(data, geoEntryName(fileName));
        if (raw.mainEntity == null || raw.mainEntity.mainModel == null
                || raw.mainEntity.mainModel.bones.isEmpty()) {
            throw new IllegalArgumentException("Invalid Bedrock geometry: " + fileName);
        }
        return raw;
    }

    /** 单文件几何的条目名：内核按 {@code *.geo.json} 判定 BEDROCK，需要保住扩展名。 */
    private static String geoEntryName(String fileName) {
        String name = fileName == null ? "geometry.geo.json" : fileName;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".geo.json") || lower.endsWith("geometry.json")
                ? name : "geometry.geo.json";
    }

    private static RawYsmModel parseBedrockPack(byte[] data, String fileName) throws IOException {
        ModelResourceContainer container = ModelResourceContainer.zipBytes(data);
        String geoPath = null;
        for (String name : container.names()) {
            String lower = name.toLowerCase(Locale.ROOT);
            String base = lower.substring(lower.lastIndexOf('/') + 1);
            if (lower.endsWith(".geo.json") || base.equals("geometry.json")) {
                geoPath = name;
                break;
            }
        }
        if (geoPath == null) {
            throw new IllegalArgumentException("Invalid Bedrock pack (no geometry): " + fileName);
        }
        byte[] geoBytes = container.read(geoPath);
        if (geoBytes == null || geoBytes.length > ZIP_ENTRY_LIMIT_BYTES) {
            throw new IllegalArgumentException("Invalid Bedrock pack (unreadable geometry): " + geoPath);
        }
        String identifier = bedrockIdentifierFromFileName(geoPath);
        RawYsmModel.RawGeometry geometry =
                com.micaftic.morpher.resource.YsmGeometryParsing.parseBedrockGeometry(geoBytes, identifier);
        if (geometry == null || geometry.bones.isEmpty()) {
            throw new IllegalArgumentException("Invalid Bedrock pack (no usable geometry): " + geoPath);
        }

        Map<String, RawYsmModel.RawTexture> textures = new LinkedHashMap<>();
        Map<String, byte[]> animationEntries = new LinkedHashMap<>();
        for (String name : container.names()) {
            String lower = name.toLowerCase(Locale.ROOT);
            String base = lower.substring(lower.lastIndexOf('/') + 1);
            if (base.endsWith(".png") || base.endsWith(".jpg") || base.endsWith(".jpeg")) {
                byte[] bytes = container.read(name);
                if (bytes == null || bytes.length == 0) {
                    continue;
                }
                RawYsmModel.RawTexture texture =
                        com.micaftic.morpher.resource.YsmTextureParsing.parseBedrockTexture(bytes, name);
                if (texture.data != null) {
                    textures.put(name, texture);
                }
            } else if (lower.endsWith(".json") && lower.contains("animation") && !lower.equals(geoPath)) {
                byte[] bytes = container.read(name);
                if (bytes != null && bytes.length > 0) {
                    animationEntries.put(name, bytes);
                }
            }
        }

        Map<String, RawYsmModel.RawAnimationFile> animationFiles = new LinkedHashMap<>();
        int index = 0;
        for (Map.Entry<String, byte[]> entry : animationEntries.entrySet()) {
            try {
                RawYsmModel.RawAnimationFile animationFile =
                        com.micaftic.morpher.resource.YsmAnimationParsing.parseAnimationFile(entry.getValue());
                if (!animationFile.animations.isEmpty()) {
                    animationFiles.put("bedrock-anim-" + (index++), animationFile);
                }
            } catch (Exception e) {
                System.err.println("[SM] Warning: Failed to parse Bedrock animation "
                        + entry.getKey() + ": " + e);
            }
        }

        animationFiles = BedrockAnimationMapping.remapToActions(animationFiles);
        RawYsmModel raw = assembleBedrockModel(geometry, textures, animationFiles);
        normalizeBedrockCase(raw);
        raw.properties.sha256 = CoreModelImporter.importCacheSha256(geoBytes);
        return raw;
    }

    /** 组装 Bedrock 直读模型：几何 + 可选纹理 + 可选动画，属性对齐 bbmodel 导入（scale=1）。 */
    private static RawYsmModel assembleBedrockModel(RawYsmModel.RawGeometry geometry,
                                                    Map<String, RawYsmModel.RawTexture> textures,
                                                    Map<String, RawYsmModel.RawAnimationFile> animationFiles) {
        RawYsmModel raw = new RawYsmModel();
        raw.modelId = (geometry.identifier == null || geometry.identifier.isEmpty())
                ? "bedrock" : geometry.identifier;
        raw.formatVersion = 65535;
        raw.metadata = new RawYsmModel.RawMetadata();
        raw.properties = new RawYsmModel.RawProperties();
        raw.properties.widthScale = 1.0f;
        raw.properties.heightScale = 1.0f;
        raw.properties.defaultTexture = "default";

        geometry.modelType = 1;
        RawYsmModel.RawMainEntity mainEntity = new RawYsmModel.RawMainEntity();
        mainEntity.mainModel = geometry;
        if (textures != null) {
            mainEntity.textures.putAll(textures);
            if (!textures.isEmpty()) {
                raw.properties.defaultTexture = textures.keySet().iterator().next();
            }
        }
        if (animationFiles != null) {
            mainEntity.animationFiles.putAll(animationFiles);
        }
        raw.mainEntity = mainEntity;
        raw.footer = new RawYsmModel.RawFooter();
        return raw;
    }

    /**
     * Bedrock 导入边界大小写归一：骨名与动画骨名统一小写。
     * 基岩版动画用小写（leftarm）、几何用驼峰（leftArm），
     * 这里在入口处把两者归一为小写以便动画绑定；
     * 仅在 Bedrock 入口生效，不影响 YSM/内置模型路径。
     */
    private static void normalizeBedrockCase(RawYsmModel raw) {
        if (raw == null || raw.mainEntity == null) {
            return;
        }
        Map<String, String> rename = new LinkedHashMap<>();
        RawYsmModel.RawGeometry geometry = raw.mainEntity.mainModel;
        if (geometry != null && geometry.bones != null) {
            for (RawYsmModel.RawBone bone : geometry.bones) {
                if (bone.name == null || bone.name.isEmpty()) continue;
                String lower = bone.name.toLowerCase(Locale.ROOT);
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
        }
        for (RawYsmModel.RawAnimationFile animationFile : raw.mainEntity.animationFiles.values()) {
            if (animationFile == null || animationFile.animations == null) continue;
            for (RawYsmModel.RawAnimation animation : animationFile.animations.values()) {
                if (animation == null || animation.boneAnimations == null) continue;
                for (RawYsmModel.RawBoneAnimation boneAnimation : animation.boneAnimations) {
                    if (boneAnimation != null && boneAnimation.boneName != null) {
                        boneAnimation.boneName = boneAnimation.boneName.toLowerCase(Locale.ROOT);
                    }
                }
            }
        }
    }

    /** 从文件名推导 Bedrock 几何 identifier：去掉 .geo.json / geometry.json 后缀后的文件名。 */
    private static String bedrockIdentifierFromFileName(String fileName) {
        if (fileName == null || fileName.isEmpty()) return null;
        String lower = fileName.toLowerCase(Locale.ROOT);
        String base;
        if (lower.endsWith(".geo.json")) {
            base = fileName.substring(0, fileName.length() - ".geo.json".length());
        } else if (lower.endsWith("geometry.json")) {
            base = fileName.substring(0, fileName.length() - "geometry.json".length());
        } else {
            base = fileName;
        }
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        base = base.trim();
        return base.isEmpty() ? null : base;
    }
}
