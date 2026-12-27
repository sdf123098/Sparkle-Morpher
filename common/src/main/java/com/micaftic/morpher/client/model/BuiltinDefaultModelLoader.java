package com.micaftic.morpher.client.model;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.ClientModelInfo;
import com.micaftic.morpher.client.model.core.CoreModelImporter;
import com.micaftic.morpher.resource.MemoryModelParser;
import com.micaftic.morpher.resource.YSMBinaryDeserializer;
import com.micaftic.morpher.resource.YSMFolderDeserializer;
import com.micaftic.morpher.resource.bundle.ClientModelBundleAssembler;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import com.micaftic.morpher.util.FileTypeUtil;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Format-agnostic loader for the bundled default player model under
 * {@code /assets/sparkle_morpher/builtin/default}.
 *
 * <p>Decouples the builtin default model slot from the legacy {@code ysm.json}-only assumption:
 * any YSM folder, {@code .ysm} binary, {@code .bbmodel}, {@code .zip} (YSM/Bedrock/Figura),
 * {@code .glb}/{@code .gltf}, or {@code .v3d} package can be dropped into {@code builtin/default}
 * and loaded cleanly without changing client code.</p>
 */
public final class BuiltinDefaultModelLoader {

    public static final String DEFAULT_RESOURCE_ROOT = "/assets/sparkle_morpher/builtin/default";
    public static final String BUILTIN_INDEX_RESOURCE = "/assets/sparkle_morpher/builtin/index.txt";

    private static final String[] KNOWN_SINGLE_FILE_CANDIDATES = {
            "default.bbmodel",
            "model.bbmodel",
            "default.ysm",
            "model.ysm",
            "default.zip",
            "model.zip",
            "default.figura",
            "model.figura",
            "default.glb",
            "model.glb",
            "default.gltf",
            "model.gltf",
            "default.v3d",
            "model.v3d"
    };

    private static final String[] SUPPORTED_EXTENSIONS = {
            ".bbmodel", ".ysm", ".zip", ".figura", ".glb", ".gltf", ".v3d"
    };

    private BuiltinDefaultModelLoader() {
    }

    /** Loads the default builtin model from the standard classpath location. */
    public static @Nullable ClientModelInfo loadDefaultModel() {
        return loadFromClasspath(DEFAULT_RESOURCE_ROOT, BUILTIN_INDEX_RESOURCE, FileTypeUtil.DEFAULT_MODEL_ID);
    }

    /**
     * Loads a builtin default model from a classpath resource root.
     *
     * <p>Resolution order:
     * <ol>
     *   <li>YSM folder ({@code <resourceRoot>/ysm.json})</li>
     *   <li>Single-file model listed in {@code indexResource} under {@code default/}</li>
     *   <li>Well-known single-file probe names ({@code default.bbmodel}, {@code default.ysm}, ...)</li>
     * </ol></p>
     */
    public static @Nullable ClientModelInfo loadFromClasspath(
            String resourceRoot,
            @Nullable String indexResource,
            String modelId) {
        String normalizedRoot = resourceRoot.endsWith("/")
                ? resourceRoot.substring(0, resourceRoot.length() - 1)
                : resourceRoot;

        // 1. YSM directory (ysm.json)
        URL ysmUrl = YesSteveModel.class.getResource(normalizedRoot + "/ysm.json");
        if (ysmUrl != null) {
            try {
                Path defaultDir = resolveDirectoryFromProbeUrl(ysmUrl, normalizedRoot, "/ysm.json");
                if (defaultDir != null) {
                    return loadFromYsmDirectory(defaultDir, modelId);
                }
            } catch (Exception e) {
                YesSteveModel.LOGGER.error("[SM] Failed to load builtin default YSM folder from {}", ysmUrl, e);
                return null;
            }
        }

        // 2. Indexed single-file model under default/ (supports arbitrary file names inside JAR/union FS)
        if (indexResource != null) {
            for (String relEntry : findIndexedDefaultModelFiles(indexResource)) {
                String fullResource = normalizedRoot + "/" + relEntry;
                ClientModelInfo loaded = tryLoadClasspathSingleFile(fullResource, relEntry, modelId);
                if (loaded != null) {
                    return loaded;
                }
            }
        }

        // 3. Well-known single-file probe names
        for (String candidate : KNOWN_SINGLE_FILE_CANDIDATES) {
            String fullResource = normalizedRoot + "/" + candidate;
            ClientModelInfo loaded = tryLoadClasspathSingleFile(fullResource, candidate, modelId);
            if (loaded != null) {
                return loaded;
            }
        }

        YesSteveModel.LOGGER.warn("[SM] Builtin default model not found in classpath: {} (client will rely on local models)",
                normalizedRoot);
        return null;
    }

    /**
     * Loads a default model from a filesystem directory containing either a YSM folder ({@code ysm.json})
     * or any supported single-file model ({@code .bbmodel}, {@code .ysm}, {@code .zip}, {@code .glb},
     * {@code .gltf}, {@code .v3d}).
     */
    public static @Nullable ClientModelInfo loadFromDirectory(Path directory, String modelId) throws IOException {
        if (directory == null || !Files.isDirectory(directory)) {
            return null;
        }
        if (Files.isRegularFile(directory.resolve("ysm.json"))) {
            return loadFromYsmDirectory(directory, modelId);
        }
        List<Path> candidates = new ArrayList<>();
        try (Stream<Path> entries = Files.list(directory)) {
            entries.filter(Files::isRegularFile)
                    .filter(p -> isSupportedModelFileName(p.getFileName().toString()))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .forEach(candidates::add);
        }
        for (Path candidate : candidates) {
            byte[] bytes = Files.readAllBytes(candidate);
            ClientModelInfo info = loadFromSingleFileBytes(bytes, candidate.getFileName().toString(), modelId);
            if (info != null) {
                return info;
            }
        }
        return null;
    }

    /** Loads a single-file default model directly from raw bytes and its source file name. */
    public static ClientModelInfo loadFromSingleFileBytes(byte[] bytes, String fileName, String modelId) throws IOException {
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ysm") || lower.endsWith(".zip") || lower.endsWith(".figura")) {
            try {
                RawYsmModel raw = MemoryModelParser.parseLegacy(bytes, fileName);
                return ClientModelBundleAssembler.buildParsedBundle(raw, modelId);
            } catch (Exception legacyFailure) {
                if (lower.endsWith(".ysm")) {
                    // Also accept raw unencrypted YSM binary payloads in builtin/default.
                    try (YSMBinaryDeserializer deserializer = new YSMBinaryDeserializer(bytes, 32)) {
                        RawYsmModel raw = deserializer.deserialize();
                        return ClientModelBundleAssembler.buildParsedBundle(raw, modelId);
                    } catch (Exception ignored) {
                    }
                }
                if (legacyFailure instanceof IOException io) {
                    throw io;
                }
                throw new IOException("Failed to deserialize builtin default model: " + fileName, legacyFailure);
            }
        }
        CoreModelImporter.Assembly assembly = CoreModelImporter.assemble(bytes, fileName, modelId);
        assembly.logDiagnostics(modelId);
        return assembly.bundle();
    }

    private static ClientModelInfo loadFromYsmDirectory(Path directory, String modelId) throws IOException {
        try (YSMFolderDeserializer deserializer = new YSMFolderDeserializer(directory)) {
            RawYsmModel rawModel = deserializer.deserialize();
            return ClientModelBundleAssembler.buildParsedBundle(rawModel, modelId);
        }
    }

    private static @Nullable ClientModelInfo tryLoadClasspathSingleFile(
            String resourcePath,
            String fileName,
            String modelId) {
        try (InputStream in = YesSteveModel.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return null;
            }
            byte[] bytes = in.readAllBytes();
            return loadFromSingleFileBytes(bytes, fileName, modelId);
        } catch (Exception e) {
            YesSteveModel.LOGGER.error("[SM] Failed to load builtin default model file {}", resourcePath, e);
            return null;
        }
    }

    private static List<String> findIndexedDefaultModelFiles(String indexResource) {
        List<String> matches = new ArrayList<>();
        try (InputStream in = YesSteveModel.class.getResourceAsStream(indexResource)) {
            if (in == null) {
                return matches;
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim().replace('\\', '/');
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                        continue;
                    }
                    if (!trimmed.startsWith("default/")) {
                        continue;
                    }
                    String rel = trimmed.substring("default/".length());
                    if (!rel.contains("/") && isSupportedModelFileName(rel)) {
                        matches.add(rel);
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return matches;
    }

    public static boolean isSupportedModelFileName(@Nullable String fileName) {
        if (fileName == null || fileName.isEmpty()) {
            return false;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        for (String ext : SUPPORTED_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable Path resolveDirectoryFromProbeUrl(URL probeUrl, String resourceRoot, String probeFile) throws Exception {
        URI uri = probeUrl.toURI();
        if ("union".equals(uri.getScheme())) {
            // NeoForge module classloader (external launcher, jar in mods/) returns union: URL.
            String urlStr = probeUrl.toString();
            String inner = urlStr.substring("union:".length());
            int bang = inner.indexOf('!');
            if (bang <= 0) {
                YesSteveModel.LOGGER.warn("[SM] Malformed union URL: {} (client will rely on local models)", probeUrl);
                return null;
            }
            String filePart = inner.substring(0, bang).replaceAll("%23\\d+$", "");
            uri = URI.create("jar:file:" + filePart + inner.substring(bang));
        }
        if ("jar".equals(uri.getScheme())) {
            URI dirUri = URI.create(uri.toString().substring(0, uri.toString().length() - probeFile.length()));
            FileSystem jarFs;
            try {
                jarFs = FileSystems.getFileSystem(dirUri);
            } catch (FileSystemNotFoundException e) {
                jarFs = FileSystems.newFileSystem(dirUri, Collections.emptyMap());
            }
            return jarFs.getPath(resourceRoot);
        }
        if ("file".equals(uri.getScheme())) {
            return Paths.get(uri).getParent();
        }
        YesSteveModel.LOGGER.warn("[SM] Unsupported builtin default model resource URL scheme: {} (client will rely on local models)",
                probeUrl);
        return null;
    }
}
