package com.micaftic.morpher.core.model.catalog;

import com.micaftic.morpher.util.ModelIdUtil;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * LocalModelScanner — discovers model sources in the local model folders.
 *
 * <p>职责：遍历本地模型 baseDir（builtin/custom/auth），发现模型文件夹与模型文件
 * （.ysm/.zip/.bbmodel/.gltf/.glb），归一 modelId 后逐条回调 {@link Sink}。解析与缓存由调用方
 * 在回调内完成——scanner 只负责"发现"，纯 Java 可测。</p>
 *
 * <p>判定规则（与原实现逐字节一致）：</p>
 * <ul>
 *   <li>模型文件夹（注入 detector，如 {@code YSMFolderDeserializer.isModelFolder}）
 *       → {@link Kind#FOLDER}，且 SKIP_SUBTREE（不深入其内部文件）</li>
 *   <li>文件按扩展名 → {@link Kind#YSM}/{@link Kind#ZIP}/{@link Kind#BBMODEL}；未知扩展名忽略</li>
 *   <li>modelId 经 {@link #normalizeModelId} 归一，无效（空/纯符号）跳过</li>
 * </ul>
 */
public final class LocalModelScanner {

    private static final String EXT_MXC = ".mxc";
    private static final String EXT_YSM = ".ysm";
    private static final String EXT_ZIP = ".zip";
    private static final String EXT_BBMODEL = ".bbmodel";
    private static final String EXT_GLTF = ".gltf";
    private static final String EXT_GLB = ".glb";
    /**
     * Figura avatar 导出包（{@code avatar.json} + {@code *.bbmodel} + 贴图 + 脚本），
     * 容器就是 zip，所以和其它 zip 一样按 {@link Kind#ZIP} 交给嗅探器分类。
     * 少了这个扩展名，本地拖入/选择的 {@code .figura} 会被判 UNKNOWN 直接丢掉，
     * 而从云端下载的 {@code .figura} 却能导入 —— 同一格式两种行为。
     */
    private static final String EXT_FIGURA = ".figura";

    private LocalModelScanner() {
    }

    /** 命中的模型来源类型。 */
    public enum Kind {
        FOLDER, YSM, MXC, ZIP, BBMODEL, GLTF, GLB, UNKNOWN
    }

    /** 一次扫描命中：归一后的 modelId + 来源路径 + 类型。 */
    public record Hit(String modelId, Path source, Kind kind) {
    }

    /** 命中回调；抛出的 IOException 会传播给 scan 调用方（单条目失败处理由调用方决定）。 */
    @FunctionalInterface
    public interface Sink {
        void accept(Hit hit) throws IOException;
    }

    /**
     * 遍历 baseDir 发现本地模型来源。
     *
     * @param baseDir             本地模型根目录（不存在时静默返回）
     * @param modelFolderDetector 模型文件夹判定（YSMFolderDeserializer.isModelFolder）
     * @param sink                逐命中回调（深度优先顺序）
     */
    public static void scan(Path baseDir, Predicate<Path> modelFolderDetector, Sink sink) throws IOException {
        if (baseDir == null || !Files.isDirectory(baseDir)) {
            return;
        }
        List<Hit> hits = new ArrayList<>();
        Files.walkFileTree(baseDir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (dir.equals(baseDir)) {
                    return FileVisitResult.CONTINUE;
                }
                if (modelFolderDetector.test(dir)) {
                    String modelId = normalizeModelId(baseDir.relativize(dir).toString().replace('\\', '/'));
                    if (modelId != null) {
                        hits.add(new Hit(modelId, dir, Kind.FOLDER));
                    }
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String fileName = file.getFileName() == null ? "" : file.getFileName().toString();
                Kind kind = kindFromFileName(fileName);
                if (kind == Kind.UNKNOWN) {
                    return FileVisitResult.CONTINUE;
                }
                String modelId = normalizeModelId(baseDir.relativize(file).toString().replace('\\', '/'));
                if (modelId != null) {
                    hits.add(new Hit(modelId, file, kind));
                }
                return FileVisitResult.CONTINUE;
            }
        });
        // FileTreeIterator order is provider/platform dependent; make discovery deterministic
        // so catalog precedence and callers observe the same order on Windows and Linux.
        hits.sort(Comparator.comparing(hit -> baseDir.relativize(hit.source()).toString().replace('\\', '/')));
        for (Hit hit : hits) {
            sink.accept(hit);
        }
    }

    /** 按文件扩展名识别导入类型（大小写不敏感）；未知/null 返回 UNKNOWN。 */
    public static Kind kindFromFileName(@Nullable String fileName) {
        if (fileName == null) {
            return Kind.UNKNOWN;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(EXT_MXC)) return Kind.MXC;
        if (lower.endsWith(EXT_YSM)) {
            return Kind.YSM;
        }
        if (lower.endsWith(EXT_ZIP) || lower.endsWith(EXT_FIGURA)) {
            return Kind.ZIP;
        }
        if (lower.endsWith(EXT_BBMODEL)) {
            return Kind.BBMODEL;
        }
        if (lower.endsWith(EXT_GLTF)) {
            return Kind.GLTF;
        }
        if (lower.endsWith(EXT_GLB)) {
            return Kind.GLB;
        }
        return Kind.UNKNOWN;
    }

    /** 导入类型的扩展名（FOLDER/UNKNOWN 返回空串）。 */
    public static String extensionFor(Kind kind) {
        return switch (kind) {
            case YSM -> EXT_YSM;
            case MXC -> EXT_MXC;
            case ZIP -> EXT_ZIP;
            case BBMODEL -> EXT_BBMODEL;
            case GLTF -> EXT_GLTF;
            case GLB -> EXT_GLB;
            case FOLDER, UNKNOWN -> "";
        };
    }

    /** 去掉导入文件扩展名（.ysm/.zip/.bbmodel/.gltf/.glb/.figura，大小写不敏感）。 */
    public static String stripImportExtension(String modelId) {
        String lower = modelId.toLowerCase(Locale.ROOT);
        for (String extension : new String[]{EXT_YSM, EXT_MXC, EXT_ZIP, EXT_BBMODEL, EXT_GLTF, EXT_GLB, EXT_FIGURA}) {
            if (lower.endsWith(extension)) {
                return modelId.substring(0, modelId.length() - extension.length());
            }
        }
        return modelId;
    }

    /**
     * 扫描用 modelId 归一：去扩展名 → ModelIdUtil 归一化；无效（空 / 含非法字符 / 纯符号）返回 null。
     */
    @Nullable
    public static String normalizeModelId(@Nullable String modelId) {
        String normalized = ModelIdUtil.normalizeImportModelId(stripImportExtension(modelId == null ? "" : modelId));
        if (!ModelIdUtil.isValidModelId(normalized) || !ModelIdUtil.hasLetterOrNumber(normalized)) {
            return null;
        }
        return normalized;
    }
}
