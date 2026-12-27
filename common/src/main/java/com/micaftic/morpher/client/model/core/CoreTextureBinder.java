package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.texture.OuterFileTexture;
import com.micaftic.morpher.resource.bundle.TextureDecoder;
import com.micaftic.morpher.resource.models.GeometryDescription;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import com.micaftic.morpher.util.data.OrderedStringMap;
import dev.spm.core.api.ResourceKey;
import dev.spm.core.api.ModelDocument;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code ModelDocument.Material} → 宿主贴图。
 *
 * <p>内核只给逻辑资源键（{@link ModelDocument.Material#resources()}），字节永远从
 * {@link CoreModelSource#resource(ResourceKey)} 取，因此宿主的贴图绑定与内核的
 * 「逻辑名、绝不隐式读盘」契约一致。jpg / webp / avif 等非 PNG 源统一用
 * {@link TextureDecoder} 转成 PNG，宿主 {@link OuterFileTexture} 只接受 PNG 字节。</p>
 *
 * <p>产出三份互相配套的东西，保证「几何 / 透明度分析 / 渲染」看到同一份贴图集合与同一顺序：
 * <ul>
 *   <li>{@link #rawTextures()} —— 按材质顺序排列的 {@code RawTexture}（进 {@code RawYsmModel}，
 *       与 legacy 路径同样带 PNG 字节 + 尺寸）；</li>
 *   <li>{@link #images()} —— 同一顺序的解码光栅（{@code TextureAlphaAnalyzer} 用）；</li>
 *   <li>{@link #textures()} —— 同一顺序的 {@link OuterFileTexture}（宿主渲染用）。</li>
 * </ul>
 * 跳过内核约定的 {@code bbmodel:untextured} 占位材质，其余材质（包括 CPM 等格式索引 0 的真实材质）均产出贴图。</p>
 */
public final class CoreTextureBinder {

    private CoreTextureBinder() {
    }

    /**
     * 绑定一份文档的全部贴图。
     *
     * @param source  打开中的内核导入句柄
     * @param modelId 宿主贴图归属 id（{@link OuterFileTexture} 的生命周期统计键）
     */
    public static BoundTextures bind(CoreModelSource source, String modelId) {
        List<ModelDocument.Material> materials = source.document().materials();
        List<TextureDescriptor> descriptors = textureDescriptors(source.document());
        Map<String, RawYsmModel.RawTexture> rawTextures = new LinkedHashMap<>();
        Map<String, OuterFileTexture> textures = new LinkedHashMap<>();
        List<BufferedImage> images = new ArrayList<>();
        List<Integer> decodedMaterialIndices = new ArrayList<>();
        int missing = 0;
        int descriptorIndex = 0;
        for (int index = 0; index < materials.size(); index++) {
            ModelDocument.Material material = materials.get(index);
            if (isUntexturedSentinel(material)) {
                continue;
            }
            TextureDescriptor descriptor = descriptorIndex < descriptors.size()
                    ? descriptors.get(descriptorIndex) : null;
            if (!descriptors.isEmpty()) {
                descriptorIndex++;
            }
            byte[] bytes = firstResourceBytes(source, material);
            if (bytes == null && descriptor != null) {
                bytes = descriptor.embeddedBytes();
            }
            if (bytes == null || bytes.length == 0) {
                missing++;
                continue;
            }
            BufferedImage image = null;
            byte[] png;
            try {
                // 0 = 「按字节嗅探」；-1 会被 {@code TextureDecoder} 当成「裸 RGBA」而不识别 PNG/JPG。
                int format = TextureDecoder.resolveImageFormat(bytes, 0);
                image = TextureDecoder.decodeToImage(bytes, format, material.textureWidth(), material.textureHeight());
                png = TextureDecoder.isPng(bytes) ? bytes
                        : TextureDecoder.encodeToPng(image, TextureDecoder.toPng(bytes, format,
                                material.textureWidth(), material.textureHeight()));
            } catch (RuntimeException undecodable) {
                missing++;
                YesSteveModel.LOGGER.warn("[SM] Core texture '{}' is not decodable: {}",
                        material.name(), undecodable.toString());
                if (image != null) {
                    image.flush();
                }
                continue;
            }
            if (png == null || png.length == 0) {
                missing++;
                if (image != null) {
                    image.flush();
                }
                continue;
            }
            String requested = descriptor != null && descriptor.name() != null && !descriptor.name().isBlank()
                    ? descriptor.name() : material.name();
            String name = uniqueName(rawTextures, requested, index);
            RawYsmModel.RawTexture raw = new RawYsmModel.RawTexture();
            raw.name = name;
            raw.hash = name;
            raw.imageFormat = 1; // 1 = PNG（转换后）
            raw.unknownFlag = 1;
            raw.width = Math.max(1, image != null ? image.getWidth() : material.textureWidth());
            raw.height = Math.max(1, image != null ? image.getHeight() : material.textureHeight());
            raw.data = png;
            rawTextures.put(name, raw);
            images.add(image);
            decodedMaterialIndices.add(index);
            textures.put(name, new OuterFileTexture(png, modelId));
        }
        if (missing > 0) {
            YesSteveModel.LOGGER.warn("[SM] Core model '{}' has {} material(s) without usable texture bytes",
                    modelId, missing);
        }
        // CPM models may split geometry across multiple textures (e.g. body + wings/sword), and
        // ~60% of CPM Legacy models omit "textureSize" — expecting actual image pixel dimensions
        // instead of spm-core's 64x64 fallback. Compute per-material implicit UV scale first, then
        // compose with vertical atlas packing when >=2 valid CPM images exist.
        Map<Integer, float[]> materialUvRects = Map.of();
        if (isCpmFormat(source.document())) {
            Map<Integer, float[]> baseUvScales = computeCpmImplicitUvScales(
                    source.document(), materials, decodedMaterialIndices, images);
            if (images.size() >= 2) {
                AtlasResult atlas = buildCpmAtlas(decodedMaterialIndices, images, baseUvScales, modelId);
                if (atlas != null) {
                    rawTextures = atlas.rawTextures();
                    images = atlas.images();
                    textures = atlas.textures();
                    materialUvRects = atlas.uvRects();
                } else if (!baseUvScales.isEmpty()) {
                    materialUvRects = baseUvScales;
                }
            } else if (!baseUvScales.isEmpty()) {
                materialUvRects = baseUvScales;
            }
        }
        double[] resolution = documentResolution(source.document(), 64.0, 64.0);
        if (!materialUvRects.isEmpty() && !images.isEmpty() && images.get(0) != null) {
            resolution = new double[]{images.get(0).getWidth(), images.get(0).getHeight()};
        }
        GeometryDescription description = new GeometryDescription(
                source.document().identity(), resolution[0], resolution[1], 0.0, 0.0, new double[]{0.0, 1.5, 0.0});
        return new BoundTextures(rawTextures, images, textures, description, missing > 0, materialUvRects);
    }

    private static final int MAX_ATLAS_DIMENSION = 4096;

    private static boolean isCpmFormat(ModelDocument document) {
        String format = document.sourceFormat();
        return "cpm-legacy".equalsIgnoreCase(format) || "cpm-remake".equalsIgnoreCase(format);
    }

    private record AtlasResult(
            Map<String, RawYsmModel.RawTexture> rawTextures,
            List<BufferedImage> images,
            Map<String, OuterFileTexture> textures,
            Map<Integer, float[]> uvRects) {
    }

    /**
     * Computes {@code [0, 0, matW/imgW, matH/imgH]} for CPM Legacy materials that have no explicit
     * {@code textureSize} declared on the root or on any bone using that texture.
     */
    private static Map<Integer, float[]> computeCpmImplicitUvScales(
            ModelDocument document,
            List<ModelDocument.Material> materials,
            List<Integer> decodedMaterialIndices,
            List<BufferedImage> images) {
        if (!"cpm-legacy".equalsIgnoreCase(document.sourceFormat())) {
            return Map.of();
        }
        ModelDocument.JsonObject root = document.metadata();
        boolean rootHasTs = root != null && root.get("textureSize") != null;
        java.util.Set<String> explicitTextureStems = new java.util.HashSet<>();
        java.util.Set<String> implicitTextureStems = new java.util.HashSet<>();
        if (root != null && root.get("bones") instanceof ModelDocument.JsonArray bones) {
            Map<String, Boolean> boneHasExplicitTs = new java.util.HashMap<>();
            Map<String, String> boneTextureStem = new java.util.HashMap<>();
            for (ModelDocument.JsonValue value : bones.values()) {
                if (!(value instanceof ModelDocument.JsonObject bone)) {
                    continue;
                }
                String id = bone.get("id") instanceof ModelDocument.JsonString s ? s.value() : null;
                String parent = bone.get("parent") instanceof ModelDocument.JsonString s ? s.value() : null;
                boolean explicitTs = bone.get("textureSize") != null
                        || (parent != null && Boolean.TRUE.equals(boneHasExplicitTs.get(parent)))
                        || rootHasTs;
                String texExpr = bone.get("texture") instanceof ModelDocument.JsonString s ? s.value() : null;
                String stem = texExpr != null ? extractCpmTextureStem(texExpr)
                        : (parent != null ? boneTextureStem.get(parent) : null);
                if (id != null && !id.isBlank()) {
                    boneHasExplicitTs.put(id, explicitTs);
                    if (stem != null) {
                        boneTextureStem.put(id, stem);
                    }
                }
                if (stem != null) {
                    if (explicitTs) {
                        explicitTextureStems.add(stem);
                    } else {
                        implicitTextureStems.add(stem);
                    }
                }
            }
        }
        Map<Integer, float[]> out = new LinkedHashMap<>();
        for (int idx = 0; idx < images.size() && idx < decodedMaterialIndices.size(); idx++) {
            int matIndex = decodedMaterialIndices.get(idx);
            ModelDocument.Material mat = materials.get(matIndex);
            BufferedImage img = images.get(idx);
            if (mat == null || img == null || img.getWidth() <= 0 || img.getHeight() <= 0) {
                continue;
            }
            if (mat.textureWidth() <= 0 || mat.textureHeight() <= 0) {
                continue;
            }
            if (img.getWidth() == mat.textureWidth() && img.getHeight() == mat.textureHeight()) {
                continue;
            }
            if (rootHasTs) {
                continue;
            }
            String stem = materialTextureStem(mat);
            if (stem != null && explicitTextureStems.contains(stem) && !implicitTextureStems.contains(stem)) {
                continue;
            }
            if (stem != null && explicitTextureStems.contains(stem)) {
                continue;
            }
            out.put(matIndex, new float[]{
                    0f,
                    0f,
                    (float) mat.textureWidth() / (float) img.getWidth(),
                    (float) mat.textureHeight() / (float) img.getHeight()
            });
        }
        return out.isEmpty() ? Map.of() : Map.copyOf(out);
    }

    private static String materialTextureStem(ModelDocument.Material mat) {
        if (mat.resources().isEmpty()) {
            return null;
        }
        String path = mat.resources().get(0).path();
        int slash = path.lastIndexOf('/');
        String leaf = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = leaf.lastIndexOf('.');
        String stem = dot > 0 ? leaf.substring(0, dot) : leaf;
        return stem.toLowerCase(Locale.ROOT);
    }

    private static String extractCpmTextureStem(String texExpr) {
        String s = texExpr.trim();
        if (s.startsWith("tex.")) {
            s = s.substring(4);
        } else if (s.startsWith("if(") || s.startsWith("var.")) {
            return null;
        }
        int slash = s.lastIndexOf('/');
        if (slash >= 0) {
            s = s.substring(slash + 1);
        }
        int dot = s.lastIndexOf('.');
        if (dot > 0) {
            s = s.substring(0, dot);
        }
        return s.isBlank() ? null : s.toLowerCase(Locale.ROOT);
    }

    /**
     * Re-binds decoded CPM material images into a vertical ARGB atlas. Each material slot that
     * decoded successfully gets an exact {@code [uOffset, vOffset, uScale, vScale]} UV remap
     * composed with any implicit {@code baseUvScales}.
     */
    private static AtlasResult buildCpmAtlas(
            List<Integer> decodedMaterialIndices,
            List<BufferedImage> images,
            Map<Integer, float[]> baseUvScales,
            String modelId) {
        List<Integer> materialIndices = new ArrayList<>();
        List<BufferedImage> validImages = new ArrayList<>();
        for (int idx = 0; idx < images.size() && idx < decodedMaterialIndices.size(); idx++) {
            BufferedImage img = images.get(idx);
            if (img != null && img.getWidth() > 0 && img.getHeight() > 0) {
                materialIndices.add(decodedMaterialIndices.get(idx));
                validImages.add(img);
            }
        }
        if (validImages.size() < 2) {
            return null;
        }
        int atlasW = 0;
        int atlasH = 0;
        for (BufferedImage img : validImages) {
            atlasW = Math.max(atlasW, img.getWidth());
            atlasH += img.getHeight();
        }
        if (atlasW <= 0 || atlasH <= 0 || atlasW > MAX_ATLAS_DIMENSION || atlasH > MAX_ATLAS_DIMENSION) {
            return null;
        }
        BufferedImage atlas = new BufferedImage(atlasW, atlasH, BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = atlas.createGraphics();
        Map<Integer, float[]> uvRects = new LinkedHashMap<>();
        try {
            g.setComposite(java.awt.AlphaComposite.Src);
            int y = 0;
            for (int k = 0; k < validImages.size(); k++) {
                BufferedImage img = validImages.get(k);
                int w = img.getWidth();
                int h = img.getHeight();
                int matIndex = materialIndices.get(k);
                g.drawImage(img, 0, y, null);
                float[] base = baseUvScales.get(matIndex);
                float baseU = base != null ? base[2] : 1f;
                float baseV = base != null ? base[3] : 1f;
                uvRects.put(matIndex, new float[]{
                        0f,
                        (float) y / (float) atlasH,
                        baseU * ((float) w / (float) atlasW),
                        baseV * ((float) h / (float) atlasH)
                });
                y += h;
            }
        } finally {
            g.dispose();
        }
        byte[] png = TextureDecoder.encodeToPng(atlas, null);
        if (png == null || png.length == 0) {
            atlas.flush();
            return null;
        }
        String name = "cpm_atlas";
        RawYsmModel.RawTexture raw = new RawYsmModel.RawTexture();
        raw.name = name;
        raw.hash = name;
        raw.imageFormat = 1;
        raw.unknownFlag = 1;
        raw.width = atlasW;
        raw.height = atlasH;
        raw.data = png;
        Map<String, RawYsmModel.RawTexture> outRaw = new LinkedHashMap<>();
        outRaw.put(name, raw);
        Map<String, OuterFileTexture> outTex = new LinkedHashMap<>();
        outTex.put(name, new OuterFileTexture(png, modelId));
        return new AtlasResult(outRaw, List.of(atlas), outTex, Map.copyOf(uvRects));
    }

    /**
     * bbmodel 项目里贴图条目的档案描述。
     *
     * <p>内核把 {@code textures[]} 原样保留在 {@code metadata} 里（材质 0 是
     * {@code bbmodel:untextured}，其后按条目顺序对应）。对于**独立** {@code .bbmodel} 文件，
     * 内嵌 base64 {@code source} 不会被内核展开成资源键（zip / Figura 归档才会展开成
     * {@code embedded/...png}），因此这里做一次纯字节层的回退：只解 base64，不解释任何模型语义。
     * 没有这条回退，单文件上传的 bbmodel 会整片丢贴图。</p>
     */
    static List<TextureDescriptor> textureDescriptors(ModelDocument document) {
        List<TextureDescriptor> descriptors = new ArrayList<>();
        if (document.metadata() == null
                || !(document.metadata().get("textures") instanceof ModelDocument.JsonArray list)) {
            return descriptors;
        }
        for (ModelDocument.JsonValue element : list.values()) {
            if (!(element instanceof ModelDocument.JsonObject texture)) {
                descriptors.add(new TextureDescriptor(null, null));
                continue;
            }
            String name = texture.get("name") instanceof ModelDocument.JsonString text ? text.value() : null;
            byte[] embedded = texture.get("source") instanceof ModelDocument.JsonString source
                    ? decodeDataUri(source.value()) : null;
            descriptors.add(new TextureDescriptor(name, embedded));
        }
        return descriptors;
    }

    /** {@code data:image/png;base64,...} 或裸 base64 → 字节；不认识的形状返回 {@code null}。 */
    static byte[] decodeDataUri(String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        String payload = source;
        int comma = payload.indexOf(',');
        if (comma >= 0) {
            String header = payload.substring(0, comma).toLowerCase(Locale.ROOT);
            if (!header.startsWith("data:")) {
                return null;
            }
            payload = payload.substring(comma + 1);
        } else if (payload.startsWith("data:")) {
            return null;
        }
        try {
            return java.util.Base64.getDecoder().decode(payload.replaceAll("\\s", ""));
        } catch (IllegalArgumentException notBase64) {
            try {
                return java.util.Base64.getMimeDecoder().decode(payload);
            } catch (IllegalArgumentException stillNotBase64) {
                return null;
            }
        }
    }

    /** 一条 bbmodel 贴图条目的档案描述。 */
    record TextureDescriptor(String name, byte[] embeddedBytes) {
    }

    /**
     * 纹理分辨率：优先 {@code metadata.texture_size}，否则 {@code resolution}，最后用材质声明的尺寸，
     * 兜底 64×64（与 legacy bbmodel 导入的 {@code texture_width/height} 语义一致）。
     */
    static double[] documentResolution(ModelDocument document, double fallbackWidth, double fallbackHeight) {
        double[] fromMetadata = readPair(document, "texture_size");
        if (fromMetadata == null) {
            fromMetadata = readPair(document, "resolution");
        }
        if (fromMetadata != null) {
            return fromMetadata;
        }
        for (ModelDocument.Material material : document.materials()) {
            if (isUntexturedSentinel(material)) {
                continue;
            }
            if (material.textureWidth() > 0 && material.textureHeight() > 0) {
                return new double[]{material.textureWidth(), material.textureHeight()};
            }
        }
        return new double[]{fallbackWidth, fallbackHeight};
    }

    private static boolean isUntexturedSentinel(ModelDocument.Material material) {
        return material == null || "bbmodel:untextured".equalsIgnoreCase(material.name());
    }

    private static double[] readPair(ModelDocument document, String field) {
        if (document.metadata() == null) {
            return null;
        }
        if (!(document.metadata().get(field) instanceof ModelDocument.JsonObject object)) {
            return null;
        }
        double[] values = new double[2];
        String[] keys = {"width", "height"};
        for (int axis = 0; axis < 2; axis++) {
            if (!(object.get(keys[axis]) instanceof ModelDocument.JsonNumber number)
                    || !Double.isFinite(number.value()) || number.value() <= 0) {
                return null;
            }
            values[axis] = number.value();
        }
        return values;
    }

    private static byte[] firstResourceBytes(CoreModelSource source, ModelDocument.Material material) {
        for (ResourceKey key : material.resources()) {
            byte[] bytes = source.resource(key);
            if (bytes != null && bytes.length > 0) {
                return bytes;
            }
        }
        return null;
    }

    private static String uniqueName(Map<String, RawYsmModel.RawTexture> existing, String requested, int index) {
        String base = requested == null || requested.isBlank() ? "texture" + index : requested;
        if (!existing.containsKey(base)) {
            return base;
        }
        String candidate = base + "@" + index;
        int suffix = 2;
        while (existing.containsKey(candidate)) {
            candidate = base + "@" + index + "-" + suffix++;
        }
        return candidate;
    }

    /** 宿主贴图集合的一份视图。 */
    public record BoundTextures(
            Map<String, RawYsmModel.RawTexture> rawTextures,
            List<BufferedImage> images,
            Map<String, OuterFileTexture> textures,
            GeometryDescription description,
            boolean textureBytesMissing,
            Map<Integer, float[]> materialUvRects) {

        public BoundTextures(
                Map<String, RawYsmModel.RawTexture> rawTextures,
                List<BufferedImage> images,
                Map<String, OuterFileTexture> textures,
                GeometryDescription description,
                boolean textureBytesMissing) {
            this(rawTextures, images, textures, description, textureBytesMissing, Map.of());
        }

        public BoundTextures {
            rawTextures = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(rawTextures));
            // 解码可能返回 null（尺寸/格式极端时）：透明度分析器按 null 跳过该贴图，
            // 但这里要保留「位置对应关系」，所以不能过滤掉洞。
            images = java.util.Collections.unmodifiableList(new ArrayList<>(images));
            textures = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(textures));
            materialUvRects = materialUvRects == null || materialUvRects.isEmpty()
                    ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(materialUvRects));
        }

        /** 保持内核材质顺序的宿主贴图表（[0] 即 defaultTexture 的兜底）。 */
        public OrderedStringMap<String, OuterFileTexture> orderedTextures() {
            if (this.textures.isEmpty()) {
                return new OrderedStringMap<>(new String[0], new OuterFileTexture[0]);
            }
            String[] keys = this.textures.keySet().toArray(new String[0]);
            OuterFileTexture[] values = this.textures.values().toArray(new OuterFileTexture[0]);
            return new OrderedStringMap<>(keys, values);
        }

        /** 第一个贴图名（宿主 defaultTexture 的兜底），按内核材质顺序。 */
        public String firstName() {
            java.util.Iterator<String> names = this.textures.keySet().iterator();
            return names.hasNext() ? names.next() : null;
        }
    }
}
