package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.YesSteveModel;
import dev.spm.core.api.AnimationCapabilities;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.DecodePolicy;
import dev.spm.core.api.FormatHint;
import dev.spm.core.api.ImportRequest;
import dev.spm.core.api.ImportResult;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.ModelImportException;
import dev.spm.core.api.ModelSource;
import dev.spm.core.api.ModelSourceKind;
import dev.spm.core.api.ModelSummary;
import dev.spm.core.api.ResourceBudget;
import dev.spm.core.api.ResourceCatalog;
import dev.spm.core.api.ResourceKey;
import dev.spm.core.api.ResourceResolver;
import dev.spm.core.format.bbmodel.BbmodelAnimationLibrary;
import dev.spm.core.format.bbmodel.BbmodelControllerLibrary;
import dev.spm.core.format.common.PackageClassifier;
import dev.spm.core.parser.SpmModelParser;
import dev.spm.core.scene.ScriptBudget;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 宿主侧 spm-core 导入句柄：把内存里的 {@code .bbmodel} / {@code .figura} / 模型 zip 交给
 * {@link SpmModelParser} 解析，并把选中的主 {@link ModelDocument} 与它的
 * {@link ImportResult}（贴图字节、诊断、导入摘要、资源配额）一起持有到 {@link #close()}。
 *
 * <h2>判型只有一个真相来源：{@link PackageClassifier}</h2>
 * 宿主不再手写任何「这是不是 YSM 文件夹 / Bedrock 包 / 裸 bbmodel zip」的条目名探针。
 * {@link #classify(byte[], String)} 把容器（zip 读中央目录、单文件按名字）交给内核分类器，
 * {@link #route(byte[], String)} 再把 11 种 {@link ModelSourceKind} 显式映射成宿主的处理分支：
 *
 * <table border="1">
 *   <caption>kind → 宿主分支</caption>
 *   <tr><th>{@link ModelSourceKind}</th><th>{@link HostRoute}</th><th>实际执行的解析</th></tr>
 *   <tr><td>{@code YSM_MANIFEST} / {@code YSM_LEGACY_ARCHIVE} / {@code YSM_COMPILED_WIRE}</td>
 *       <td>{@link HostRoute#YSM_NATIVE}</td>
 *       <td>宿主 YSM 原生（{@code YSMFolderDeserializer} / {@code YSMBinaryDeserializer}），不在本轮改造范围</td></tr>
 *   <tr><td>{@code FIGURA_AVATAR} / {@code FIGURA_NBT}</td><td>{@link HostRoute#FIGURA_PACKAGE}</td>
 *       <td>整包交内核（{@code FormatHint.FIGURA}），包含 Lua/姿态运行时与多模型隔离</td></tr>
 *   <tr><td>{@code BBMODEL_PROJECT}</td><td>{@link HostRoute#BBMODEL_PROJECT}</td>
 *       <td>整文件交内核（{@code FormatHint.AUTO} → bbmodel 适配器）</td></tr>
 *   <tr><td>{@code BBMODEL_PACK}</td><td>{@link HostRoute#BBMODEL_PACK}</td>
 *       <td>宿主把包展开成内存资源域，再把**项目条目**交内核（仍需 {@code FormatHint.BBMODEL}）；
 *           内核 Figura 归档契约要求 avatar 标记，裸 bbmodel 包不能整包交出去</td></tr>
 *   <tr><td>{@code BEDROCK_PACK}</td><td>{@link HostRoute#BEDROCK_PACK}</td>
 *       <td>宿主既有 Bedrock 直读（{@code YsmGeometryParsing}），本轮未迁移到内核 BEDROCK hint</td></tr>
 *   <tr><td>{@code GLTF_GLB}</td><td>{@link HostRoute#GLTF}</td>
 *       <td>宿主既有自包含 glTF/GLB 管线</td></tr>
 *   <tr><td>{@code V3D_PACKAGE} / {@code UNKNOWN}</td><td>{@link HostRoute#KERNEL_AS_IS}</td>
 *       <td>原样交内核 {@code FormatHint.AUTO}，由内核给出成功或它自己的错误</td></tr>
 * </table>
 *
 * <p>生命周期：{@code ImportResult} 管住模型资产与贴图字节的保留额度，调用方必须在
 * 读完全部字节（几何、贴图）之后才 close。{@link #close()} 幂等。</p>
 */
public final class CoreModelSource implements AutoCloseable {

    /** 与 {@code CoreSceneOwner} 一致的导入预算上限。 */
    private static final long IMPORT_BUDGET_BYTES = 512L << 20;
    /** bbmodel 动画编译预算：与 {@code HostAnimationAssets} 的编译预算同量级。 */
    private static final long ANIMATION_BUDGET_STEPS = 8_000_000L;
    private static final int ANIMATION_BUDGET_DEPTH = 128;
    /** 裸 zip 资源域限额（与 {@code ModelResourceContainer} 同量级）。 */
    private static final int MAX_ARCHIVE_ENTRIES = 16_384;
    private static final long MAX_ARCHIVE_ENTRY_BYTES = 64L << 20;
    private static final long MAX_ARCHIVE_BYTES = 512L << 20;
    /** 文件夹模式（CPM Legacy / Remake）的最大遍历深度。 */
    private static final int MAX_FOLDER_DEPTH = 12;

    /** 宿主对一种 {@link ModelSourceKind} 的处理分支。 */
    public enum HostRoute {
        /** YSM 原生入口（{@code .ysm} / YSM 文件夹），不经内核。 */
        YSM_NATIVE,
        /** Figura 头像包（{@code avatar.json} 或 {@code avatar.nbt} 根标记），整包交内核。 */
        FIGURA_PACKAGE,
        /** 单个 Blockbench 工程文件，整文件交内核。 */
        BBMODEL_PROJECT,
        /** Blockbench 工程包（一个或多个 {@code .bbmodel} + 贴图），宿主展开后交内核。 */
        BBMODEL_PACK,
        /** Bedrock 几何包，宿主既有直读路径。 */
        BEDROCK_PACK,
        /** glTF 2.0 / GLB，宿主既有管线。 */
        GLTF,
        /** 未识别或 V3D：原样交内核 {@code FormatHint.AUTO}。 */
        KERNEL_AS_IS
    }

    private final ImportResult importResult;
    private final ModelDocument document;
    private final String modelKey;
    private final String sourceName;
    private final byte[] sourceBytes;
    private final List<ModelDocument> allDocuments;
    private final ModelSourceKind kind;
    private boolean closed;

    private CoreModelSource(ImportResult importResult, ModelDocument document, String modelKey,
                            String sourceName, byte[] sourceBytes, List<ModelDocument> allDocuments,
                            ModelSourceKind kind) {
        this.importResult = importResult;
        this.document = document;
        this.modelKey = modelKey;
        this.sourceName = sourceName;
        this.sourceBytes = sourceBytes;
        this.allDocuments = List.copyOf(allDocuments);
        this.kind = kind;
    }

    /**
     * 内核分类：zip 交给 {@link PackageClassifier#read(byte[], DecodePolicy)}（只读中央目录，
     * 内置 GBK 回退、反斜杠归一、单层根剥离），单文件按名字交给
     * {@link PackageClassifier#classify(Set)}。**宿主不再自己做任何条目名判定。**
     */
    public static ModelSourceKind classify(byte[] data, String sourceName) {
        if (entryName(sourceName).toLowerCase(java.util.Locale.ROOT).endsWith(".mxc")) return ModelSourceKind.YSM_V3_CONTAINER;
        if (data != null && isZipMagic(data)) {
            try {
                return PackageClassifier.read(data, DecodePolicy.localModel()).kind();
            } catch (IOException | RuntimeException notAContainer) {
                // 读不了中央目录就不是一个可分类的容器；退回按名字分类，让内核给出真正的错误。
                YesSteveModel.LOGGER.debug("[SM] Package classification failed; falling back to entry name",
                        notAContainer);
            }
        }
        String name = entryName(sourceName);
        try {
            return PackageClassifier.classify(Set.of(new ResourceKey(name)));
        } catch (IllegalArgumentException unusableName) {
            return ModelSourceKind.UNKNOWN;
        }
    }

    /** kind → 宿主分支（映射见类注释的表）。 */
    public static HostRoute route(byte[] data, String sourceName) {
        return routeFor(classify(data, sourceName));
    }

    /** 11 种 kind 到宿主分支的显式映射；新增 kind 时这里必须跟着改（无 default 兜底）。 */
    static HostRoute routeFor(ModelSourceKind kind) {
        return switch (kind) {
            case YSM_MANIFEST, YSM_LEGACY_ARCHIVE, YSM_COMPILED_WIRE -> HostRoute.YSM_NATIVE;
            case FIGURA_AVATAR, FIGURA_NBT -> HostRoute.FIGURA_PACKAGE;
            case BBMODEL_PROJECT -> HostRoute.BBMODEL_PROJECT;
            case BBMODEL_PACK -> HostRoute.BBMODEL_PACK;
            case BEDROCK_PACK -> HostRoute.BEDROCK_PACK;
            case GLTF_GLB -> HostRoute.GLTF;
            // V3D：**实验性**。宿主没有 v3d 的几何投影保证（未做双跑对照），只是原样交给内核
            // AUTO 适配器；导入成功不等于渲染语义正确。UI/日志可见性由 CoreModelImporter 的
            // 「experimental route」告警承担。
            case YSM_V3_CONTAINER, V3D_PACKAGE, UNKNOWN -> HostRoute.KERNEL_AS_IS;
        };
    }

    /**
     * 用内核导入一份内存模型。
     *
     * @param data       原始文件字节（{@code .bbmodel} 单文件、{@code .figura} 或模型 zip）
     * @param sourceName 条目名（决定 {@link PackageClassifier#classify(Set)} 与 {@link FormatHint}）
     * @return 持有 {@code ImportResult} 的句柄
     * @throws IOException 内核拒绝该输入（格式不支持 / 结构错误 / 预算超限）
     */
    public static CoreModelSource open(byte[] data, String sourceName) throws IOException {
        Objects.requireNonNull(data, "data");
        String entryName = entryName(sourceName);
        if (data.length == 0) {
            throw new IOException("Model source is empty: " + entryName);
        }
        ModelSourceKind kind = classify(data, sourceName);
        HostRoute route = routeFor(kind);
        // 分类器把「只含一个 .bbmodel 的 zip」也叫 BBMODEL_PROJECT（它描述的是包内形态），
        // 但宿主的输入仍是 zip 字节：必须先把包展开成资源域，再把工程条目交内核。
        boolean archiveProject = isZipMagic(data)
                && (kind == ModelSourceKind.BBMODEL_PROJECT || kind == ModelSourceKind.BBMODEL_PACK
                    || kind == ModelSourceKind.BEDROCK_PACK);
        byte[] domainBytes = data;
        ResourceKey entry;
        ResourceResolver resolver;
        FormatHint hint;
        switch (route) {
            case BBMODEL_PACK, BBMODEL_PROJECT, BEDROCK_PACK -> {
                if (!archiveProject) {
                    try {
                        entry = new ResourceKey(entryName);
                    } catch (IllegalArgumentException invalidName) {
                        throw new IOException("Unusable model entry name: " + entryName, invalidName);
                    }
                    resolver = key -> key.equals(entry) ? new ByteArrayInputStream(data) : null;
                    hint = kind == ModelSourceKind.BEDROCK_PACK ? FormatHint.BEDROCK : FormatHint.BBMODEL;
                    break;
                }
                // 分类器给的条目名已经做过单层根剥离，宿主只按同一套名字把工程师目读成资源域，
                // 解析仍然由内核的 bbmodel 适配器完成。
                Map<ResourceKey, byte[]> domain = readClassifiedArchive(data, classifyEntries(data, entryName));
                String projectEntry = null;
                for (ResourceKey key : domain.keySet()) {
                    String path = key.path();
                    if (isProjectEntry(path)
                            && (projectEntry == null || path.compareTo(projectEntry) < 0)) {
                        projectEntry = path;
                    }
                }
                if (projectEntry == null) {
                    throw new IOException("Model pack has no project entry: " + entryName);
                }
                entry = new ResourceKey(projectEntry);
                Map<ResourceKey, byte[]> files = domain;
                resolver = key -> {
                    byte[] bytes = files.get(key);
                    return bytes == null ? null : new ByteArrayInputStream(bytes);
                };
                domainBytes = domain.get(entry);
                hint = kind == ModelSourceKind.BEDROCK_PACK ? FormatHint.BEDROCK : FormatHint.BBMODEL;
            }
            case FIGURA_PACKAGE, KERNEL_AS_IS -> {
                try {
                    entry = new ResourceKey(entryName);
                } catch (IllegalArgumentException invalidName) {
                    throw new IOException("Unusable model entry name: " + entryName, invalidName);
                }
                resolver = key -> key.equals(entry) ? new ByteArrayInputStream(data) : null;
                hint = hintFor(kind, entryName);
            }
            case YSM_NATIVE, GLTF ->
                    throw new IOException("Route " + route + " is not a Core import: " + entryName);
            default -> throw new IOException("Unhandled Core route: " + route);
        }
        ImportResult imported = parse(domainBytes, entry, resolver, hint, sourceName);
        try {
            List<ModelDocument> documents = new ArrayList<>();
            ImportResult.Model selected = null;
            for (ImportResult.Model model : imported.models()) {
                ModelDocument candidate = model.asset().document();
                documents.add(candidate);
                if (selected == null) {
                    selected = model;
                    continue;
                }
                if (kind == ModelSourceKind.YSM_V3_CONTAINER ? model.key().equals("main")
                        : compareModels(candidate, selected.asset().document(), model.key(), selected.key()) < 0) {
                    selected = model;
                }
            }
            if (selected == null) {
                throw new IOException("Core import produced no model: " + entry.path());
            }
            return new CoreModelSource(imported, selected.asset().document(), selected.key(),
                    entryName, data, documents, kind);
        } catch (IOException | RuntimeException | Error failure) {
            imported.close();
            throw failure;
        }
    }

    /**
     * 用内核导入一个本地文件夹模型（Gamepiaynmo CPM Legacy / Remake：{@code model.json} +
     * 可选的贴图 / {@code *.geo.json} / {@code info.json} / {@code animation.js}）。
     *
     * <p>构建受限、防符号链接逃逸的 {@link ResourceCatalog}，保留原始大小写相对键名
     * （{@code CpmRemakeAdapter} 直接按 {@code model.json} 声明的几何文件名查找，
     * {@code CpmPackage.image} 则在内部做大小写不敏感别名映射）。</p>
     *
     * @param dir 模型文件夹根目录（必须包含非符号链接的 {@code model.json}）
     * @return 持有 {@code ImportResult} 的句柄
     * @throws IOException 目录不可读、存在越界条目或内核拒绝导入
     */
    public static CoreModelSource openFolder(Path dir) throws IOException {
        Objects.requireNonNull(dir, "dir");
        if (!Files.isDirectory(dir) || Files.isSymbolicLink(dir)) {
            throw new IOException("Model folder is missing or is a symbolic link: " + dir);
        }
        Path root = dir.toRealPath();
        Path modelJsonPath = root.resolve("model.json");
        if (!Files.isRegularFile(modelJsonPath) || Files.isSymbolicLink(dir.resolve("model.json"))) {
            throw new IOException("Model folder is missing model.json: " + dir);
        }
        Path realModelJson = modelJsonPath.toRealPath();
        if (!realModelJson.startsWith(root)) {
            throw new IOException("model.json escapes model folder: " + dir);
        }
        DecodePolicy policy = DecodePolicy.localModel();
        long modelSize = Files.size(realModelJson);
        if (modelSize <= 0L || modelSize > policy.maxInputBytes()) {
            throw new IOException("model.json size out of bounds (" + modelSize + " bytes): " + dir);
        }
        int maxEntries = Math.max(1, policy.maxEntries());
        Map<ResourceKey, Path> files = new LinkedHashMap<>();
        Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), MAX_FOLDER_DEPTH, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path current, BasicFileAttributes attrs) {
                if (!current.equals(root) && attrs.isSymbolicLink()) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isSymbolicLink() || !attrs.isRegularFile()) {
                    return FileVisitResult.CONTINUE;
                }
                if (files.size() >= maxEntries) {
                    throw new IOException("Model folder exceeds maximum entry count (" + maxEntries + "): " + dir);
                }
                Path realFile = file.toRealPath();
                if (!realFile.startsWith(root)) {
                    throw new IOException("Model folder entry escapes root: " + file);
                }
                String relative = root.relativize(file).toString().replace('\\', '/');
                try {
                    files.put(new ResourceKey(relative), realFile);
                } catch (IllegalArgumentException unaddressable) {
                    YesSteveModel.LOGGER.debug("[SM] Skipping unaddressable folder entry: {}", relative);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        ResourceKey entry = new ResourceKey("model.json");
        if (!files.containsKey(entry)) {
            throw new IOException("Model folder entry model.json is not addressable: " + dir);
        }
        byte[] modelBytes = Files.readAllBytes(realModelJson);
        ResourceCatalog catalog = ResourceCatalog.of(files.keySet(), key -> {
            Path target = files.get(key);
            if (target == null) {
                return null;
            }
            Path realTarget = target.toRealPath();
            if (!realTarget.startsWith(root)) {
                throw new IOException("Resource escapes model folder: " + key.path());
            }
            return Files.newInputStream(realTarget);
        });
        String sourceName = dir.getFileName() == null ? "model.json" : dir.getFileName().toString();
        ImportResult imported = parse(modelBytes, entry, catalog, FormatHint.AUTO, sourceName);
        try {
            List<ModelDocument> documents = new ArrayList<>();
            ImportResult.Model selected = null;
            for (ImportResult.Model model : imported.models()) {
                ModelDocument candidate = model.asset().document();
                documents.add(candidate);
                if (selected == null
                        || compareModels(candidate, selected.asset().document(), model.key(), selected.key()) < 0) {
                    selected = model;
                }
            }
            if (selected == null) {
                throw new IOException("Core folder import produced no model: " + dir);
            }
            return new CoreModelSource(imported, selected.asset().document(), selected.key(),
                    sourceName, modelBytes, documents, ModelSourceKind.UNKNOWN);
        } catch (IOException | RuntimeException | Error failure) {
            imported.close();
            throw failure;
        }
    }

    /**
     * 主模型选择：{@code avatar.bbmodel}（Figura 主形象）优先，其余按内核 variant key 字典序取最小。
     *
     * <p><b>多模型包的既定策略</b>（宿主一条文件 = 一个模型条目，这是 GUI/缓存/对等网的语义）：
     * <ol>
     *   <li>key 的文件名恰好是 {@code avatar.bbmodel}，或文档 identity 含 {@code avatar} 且不是
     *       {@code avatar.nbt} → 主模型；</li>
     *   <li>否则取 variant key 字典序最小者（与内核 {@code ImportResult} 的产出顺序无关，
     *       同一输入的选中结果稳定）；</li>
     *   <li>其余文档仍然可用：{@link #allDocuments()} 保留全部，诊断也按整包给出。</li>
     * </ol>
     * 该规则与「同包内多个作者模型只挂一个」的既有产品行为一致；将来若要一个包出多个条目，
     * 需要宿主侧的模型条目与缓存命名一起改，不属于解析层。</p>
     */
    private static int compareModels(ModelDocument candidate, ModelDocument current,
                                     String candidateKey, String currentKey) {
        boolean candidateAvatar = isAvatarModel(candidateKey, candidate);
        boolean currentAvatar = isAvatarModel(currentKey, current);
        if (candidateAvatar != currentAvatar) {
            return candidateAvatar ? -1 : 1;
        }
        return candidateKey.compareTo(currentKey);
    }

    private static boolean isAvatarModel(String key, ModelDocument document) {
        String path = (key == null ? "" : key).toLowerCase(Locale.ROOT);
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.equals("avatar.bbmodel")) {
            return true;
        }
        String identity = document.identity() == null ? "" : document.identity().toLowerCase(Locale.ROOT);
        return identity.contains("avatar") && !identity.contains("avatar.nbt");
    }

    /**
     * 内核格式提示：bbmodel 工程/包显式声明 {@link FormatHint#BBMODEL}（避免 AUTO 在
     * 「先探针后导入」两步之间浪费一次全量 JSON 解析），Figura 包显式 {@link FormatHint#FIGURA}
     * （内核 {@code AUTO} 只把 {@code *.figura(.zip)} 认作归档），其余交给 {@code AUTO}。
     */
    private static FormatHint hintFor(ModelSourceKind kind, String entryName) {
        return switch (kind) {
            case YSM_V3_CONTAINER -> FormatHint.YSM_V3;
            case BBMODEL_PROJECT, BBMODEL_PACK -> FormatHint.BBMODEL;
            case FIGURA_AVATAR, FIGURA_NBT -> FormatHint.FIGURA;
            case V3D_PACKAGE, UNKNOWN -> {
                String lower = entryName.toLowerCase(Locale.ROOT);
                yield lower.endsWith(".figura") || lower.endsWith(".figura.zip")
                        ? FormatHint.FIGURA : FormatHint.AUTO;
            }
            default -> FormatHint.AUTO;
        };
    }

    private static Set<ResourceKey> classifyEntries(byte[] data, String fallbackName) {
        try {
            var classified = PackageClassifier.read(data, DecodePolicy.localModel());
            return classified.entries();
        } catch (IOException | RuntimeException notAContainer) {
            YesSteveModel.LOGGER.debug("[SM] Package entry listing failed for {}", fallbackName, notAContainer);
            return Set.of();
        }
    }

    /**
     * 按分类器给的（已剥离单层根目录的）条目名读取归档内容。
     *
     * <p>根剥离规则与 {@link PackageClassifier} 一致：只有**所有**条目共享同一个首段、
     * 且没有条目落在根上时才剥离。这里只做名字映射，不解码任何内容。
     */
    private static Map<ResourceKey, byte[]> readClassifiedArchive(byte[] data, Set<ResourceKey> entries)
            throws IOException {
        Map<String, byte[]> raw = new LinkedHashMap<>();
        long total = 0L;
        int count = 0;
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(
                new ByteArrayInputStream(data), StandardCharsets.UTF_8)) {
            java.util.zip.ZipEntry zipEntry;
            byte[] buffer = new byte[8192];
            while ((zipEntry = zip.getNextEntry()) != null) {
                if (zipEntry.isDirectory()) {
                    continue;
                }
                String name = zipEntry.getName().replace('\\', '/');
                while (name.startsWith("./")) {
                    name = name.substring(2);
                }
                while (name.endsWith("/")) {
                    name = name.substring(0, name.length() - 1);
                }
                if (name.isEmpty()) {
                    continue;
                }
                if (++count > MAX_ARCHIVE_ENTRIES) {
                    throw new IOException("Model archive has too many entries");
                }
                ByteArrayOutputStream entryBytes = new ByteArrayOutputStream();
                int read;
                while ((read = zip.read(buffer)) != -1) {
                    if (entryBytes.size() + read > MAX_ARCHIVE_ENTRY_BYTES) {
                        throw new IOException("Model archive entry is too large: " + name);
                    }
                    entryBytes.write(buffer, 0, read);
                }
                total += entryBytes.size();
                if (total > MAX_ARCHIVE_BYTES) {
                    throw new IOException("Model archive expands beyond the import budget");
                }
                raw.put(name, entryBytes.toByteArray());
            }
        }
        String wrapper = wrapperPrefix(raw.keySet());
        Map<ResourceKey, byte[]> files = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : raw.entrySet()) {
            String name = wrapper == null ? entry.getKey() : entry.getKey().substring(wrapper.length() + 1);
            if (name.isEmpty()) {
                continue;
            }
            try {
                ResourceKey key = new ResourceKey(name);
                // 分类器已经把不可寻址的名字丢掉了；这里再按同一份名单过滤一次，保证两边一致。
                if (!entries.isEmpty() && !entries.contains(key)) {
                    continue;
                }
                files.put(key, entry.getValue());
            } catch (IllegalArgumentException unaddressable) {
                YesSteveModel.LOGGER.debug("[SM] Skipping unaddressable archive entry: {}", name);
            }
        }
        return files;
    }

    /**
     * 「哪一条目是要导入的那个模型」：bbmodel 工程是 {@code .bbmodel}，Bedrock 包是
     * {@code *.geo.json} / {@code geometry.json}（与 {@code PackageClassifier} 的判定同口径）。
     */
    private static boolean isProjectEntry(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        String base = lower.substring(lower.lastIndexOf('/') + 1);
        return lower.endsWith(".bbmodel") || lower.endsWith(".geo.json") || base.equals("geometry.json");
    }

    /** 所有条目共享的唯一首段；有根条目或分段不一致时返回 {@code null}（同内核规则）。 */
    private static String wrapperPrefix(Set<String> names) {
        String wrapper = null;
        for (String name : names) {
            int slash = name.indexOf('/');
            if (slash < 0) {
                return null;
            }
            String first = name.substring(0, slash);
            if (wrapper == null) {
                wrapper = first;
            } else if (!wrapper.equals(first)) {
                return null;
            }
        }
        return wrapper;
    }

    private static ImportResult parse(byte[] data, ResourceKey entry, ResourceResolver resolver,
                                      FormatHint hint, String sourceName) throws IOException {
        ImportRequest request = new ImportRequest(
                new ModelSource(identity(sourceName), entry, resolver),
                hint,
                DecodePolicy.localModel(),
                new ResourceBudget(IMPORT_BUDGET_BYTES),
                new CancellationToken());
        try {
            ImportResult imported = new SpmModelParser().importModel(request);
            if (imported.models().isEmpty()) {
                imported.close();
                throw new IOException("Core import produced no model: " + entry.path());
            }
            return imported;
        } catch (ModelImportException rejected) {
            throw new IOException("Core rejected model import: " + entry.path() + " ("
                    + rejected.diagnostic().code() + "): " + rejected.getMessage(), rejected);
        }
    }

    private static String identity(String sourceName) {
        String safe = (sourceName == null || sourceName.isBlank()) ? "model" : sourceName;
        if (safe.length() > 1024) {
            safe = safe.substring(safe.length() - 1024);
        }
        return "core:" + safe;
    }

    /** 条目名归一：只保留文件名段，反斜杠转正斜杠，空名回退 {@code model.bbmodel}。 */
    private static String entryName(String sourceName) {
        String name = sourceName == null ? "" : sourceName.replace('\\', '/').trim();
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        if (name.isEmpty()) {
            return "model.bbmodel";
        }
        // ResourceKey 拒绝控制字符与 ':'，替换而不是抛，保证路径信息缺失时仍能导入内容。
        StringBuilder safe = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            safe.append(Character.isISOControl(c) || c == ':' ? '_' : c);
        }
        return safe.toString();
    }

    private static boolean isZipMagic(byte[] data) {
        return data != null && data.length >= 4 && data[0] == 'P' && data[1] == 'K';
    }

    /** 选中的主模型文档；必须在 {@link #close()} 之前使用。 */
    public ModelDocument document() {
        requireOpen();
        return this.document;
    }

    /** 内核分类结果（判型的唯一真相来源，见类注释）。 */
    public ModelSourceKind kind() {
        requireOpen();
        return this.kind;
    }

    public String modelKey() {
        requireOpen();
        return this.modelKey;
    }

    public String sourceName() {
        requireOpen();
        return this.sourceName;
    }

    public byte[] sourceBytes() {
        requireOpen();
        return this.sourceBytes.clone();
    }

    /** 同一归档里的全部模型文档（诊断、统计用；顺序与内核产出顺序一致）。 */
    public List<ModelDocument> allDocuments() {
        requireOpen();
        return this.allDocuments;
    }

    public ImportResult importResult() {
        requireOpen();
        return this.importResult;
    }

    /** 内核导入摘要（kind + 实测动画能力 + 变体数 + 作者槽名）；旧适配器可能不提供。 */
    public Optional<ModelSummary> summary() {
        requireOpen();
        return this.importResult.summary();
    }

    /**
     * 动画能力：优先取内核摘要里的**实测**结果；摘要缺失时按 bbmodel 动画库的同一套测量重新算
     * （两份实现共用内核的 {@code capabilities(document)}，因此结论不会漂移）。
     */
    public AnimationCapabilities capabilities() {
        requireOpen();
        Optional<ModelSummary> summary = this.importResult.summary();
        if (summary.isPresent()) {
            return summary.get().animation();
        }
        return BbmodelAnimationLibrary.capabilities(this.document);
    }

    /** 读一份逻辑资源（贴图字节等）；不存在或读失败返回 {@code null}。 */
    public byte[] resource(ResourceKey key) {
        requireOpen();
        if (key == null) {
            return null;
        }
        try (InputStream in = this.importResult.resources().open(key)) {
            if (in == null) {
                return null;
            }
            return in.readAllBytes();
        } catch (IOException | RuntimeException unavailable) {
            YesSteveModel.LOGGER.debug("[SM] Core resource unavailable: {}", key.path(), unavailable);
            return null;
        }
    }

    /** 用内核公开的 bbmodel 动画库编译当前文档（无动画时返回空库，不抛）。 */
    public BbmodelAnimationLibrary animationLibrary() {
        requireOpen();
        return BbmodelAnimationLibrary.compile(this.document, animationBudget());
    }

    /** 用内核公开的 bbmodel 控制器库编译当前文档（无控制器时返回空库，不抛）。 */
    public BbmodelControllerLibrary controllerLibrary() {
        requireOpen();
        return BbmodelControllerLibrary.compile(this.document, animationBudget());
    }

    private static ScriptBudget animationBudget() {
        return new ScriptBudget(ANIMATION_BUDGET_STEPS, ANIMATION_BUDGET_DEPTH, new CancellationToken());
    }

    public List<String> diagnostics() {
        requireOpen();
        List<String> notes = new ArrayList<>();
        for (var diagnostic : this.importResult.diagnostics()) {
            notes.add(diagnostic.severity() + ":" + diagnostic.code() + ":" + diagnostic.message());
        }
        return notes;
    }

    @Override
    public void close() {
        if (this.closed) {
            return;
        }
        this.closed = true;
        this.importResult.close();
    }

    private void requireOpen() {
        if (this.closed) {
            throw new IllegalStateException("Core model source is closed");
        }
    }

    /** 诊断排序用的稳定比较器（测试与日志用）。 */
    public static Comparator<String> diagnosticOrder() {
        return Comparator.naturalOrder();
    }
}
