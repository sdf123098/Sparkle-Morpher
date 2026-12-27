package com.micaftic.morpher.core.storage;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.micaftic.morpher.YesSteveModel;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Persistent list of user-registered custom local model folders.
 * Stored in {@code <config>/sparkle_morpher/local_model_folders.json} via
 * {@link LocalJsonDocumentStore} so corrupt/unreadable files are never overwritten.
 */
public final class LocalModelFoldersStore {
    public static final int SCHEMA_VERSION = 1;
    public static final String FILE_NAME = "local_model_folders.json";
    public static final String EXTERNAL_ID_PREFIX = "ext/";

    public record FolderEntry(String id, String name, String path, boolean enabled, boolean openTab) {
        public FolderEntry withOpenTab(boolean open) {
            return new FolderEntry(id, name, path, enabled, open);
        }

        public FolderEntry withEnabled(boolean isEnabled) {
            return new FolderEntry(id, name, path, isEnabled, openTab);
        }
    }

    public enum ErrorCode {
        BLANK_PATH,
        INVALID_PATH,
        RELATIVE_PATH,
        NOT_FOUND,
        NOT_DIRECTORY,
        FILESYSTEM_ROOT,
        OVERLAPS_MANAGED_DIR,
        DUPLICATE_PATH,
        INVALID_FILE,
        SAVE_FAILED
    }

    public static final class FolderValidationException extends IllegalArgumentException {
        private final ErrorCode code;

        public FolderValidationException(ErrorCode code, String message) {
            super(message);
            this.code = code;
        }

        public FolderValidationException(ErrorCode code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }

        public ErrorCode code() {
            return code;
        }
    }

    private static volatile LocalModelFoldersStore defaultInstance;
    private static volatile Path defaultInstanceRoot;

    private final Path file;
    private final Path builtRoot;
    private final Path customRoot;
    private final Path authRoot;
    private final Path cloudRoot;
    private final Path cacheRoot;

    private boolean loaded;
    private boolean loadFailed;
    @Nullable
    private String lastLoadError;
    private List<FolderEntry> entries = List.of();

    public LocalModelFoldersStore(Path file,
                                  @Nullable Path builtRoot,
                                  @Nullable Path customRoot,
                                  @Nullable Path authRoot,
                                  @Nullable Path cloudRoot,
                                  @Nullable Path cacheRoot) {
        this.file = file.toAbsolutePath().normalize();
        this.builtRoot = builtRoot;
        this.customRoot = customRoot;
        this.authRoot = authRoot;
        this.cloudRoot = cloudRoot;
        this.cacheRoot = cacheRoot;
    }

    public static LocalModelFoldersStore get() {
        Path root = ModelStoragePaths.folder().toAbsolutePath().normalize();
        LocalModelFoldersStore current = defaultInstance;
        if (current != null && root.equals(defaultInstanceRoot)) {
            return current;
        }
        synchronized (LocalModelFoldersStore.class) {
            if (defaultInstance == null || !root.equals(defaultInstanceRoot)) {
                defaultInstanceRoot = root;
                defaultInstance = new LocalModelFoldersStore(
                        root.resolve(FILE_NAME),
                        ModelStoragePaths.built(),
                        ModelStoragePaths.custom(),
                        ModelStoragePaths.auth(),
                        ModelStoragePaths.cloudModels(),
                        ModelStoragePaths.cache());
            }
            return defaultInstance;
        }
    }

    public static String idPrefixFor(String folderId) {
        if (folderId == null || folderId.isBlank()) {
            return "";
        }
        return EXTERNAL_ID_PREFIX + folderId.toLowerCase(Locale.ROOT) + "/";
    }

    public Path file() {
        return file;
    }

    public synchronized boolean isLoadFailed() {
        ensureLoaded();
        return loadFailed;
    }

    @Nullable
    public synchronized String lastLoadError() {
        ensureLoaded();
        return lastLoadError;
    }

    public synchronized List<FolderEntry> list() {
        ensureLoaded();
        return entries;
    }

    public synchronized Optional<FolderEntry> find(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        ensureLoaded();
        for (FolderEntry entry : entries) {
            if (entry.id().equals(id)) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    public synchronized void reload() {
        loaded = false;
        ensureLoaded();
    }

    public synchronized FolderEntry add(@Nullable String displayName, String rawPath) throws IOException {
        ensureLoaded();
        if (loadFailed) {
            throw new FolderValidationException(ErrorCode.INVALID_FILE,
                    lastLoadError == null ? "Existing folder config is unreadable" : lastLoadError);
        }
        Path realPath = validateFolderPath(rawPath, builtRoot, customRoot, authRoot, cloudRoot, cacheRoot);
        String realPathStr = realPath.toString();
        for (FolderEntry existing : entries) {
            Path existingResolved = resolveComparable(existing.path());
            if (existingResolved != null && existingResolved.equals(realPath)) {
                throw new FolderValidationException(ErrorCode.DUPLICATE_PATH,
                        "Folder is already added: " + realPathStr);
            }
        }
        Set<String> existingIds = new LinkedHashSet<>();
        for (FolderEntry existing : entries) {
            existingIds.add(existing.id());
        }
        Path baseNamePath = realPath.getFileName();
        String fallbackName = baseNamePath == null ? "folder" : baseNamePath.toString();
        String name = (displayName == null || displayName.isBlank()) ? fallbackName : displayName.trim();
        String id = generateSlug(fallbackName, existingIds);
        FolderEntry created = new FolderEntry(id, name, realPathStr, true, true);
        ArrayList<FolderEntry> next = new ArrayList<>(entries);
        next.add(created);
        save(next);
        entries = List.copyOf(next);
        return created;
    }

    public synchronized boolean remove(String folderId) throws IOException {
        ensureLoaded();
        if (loadFailed) {
            throw new FolderValidationException(ErrorCode.INVALID_FILE,
                    lastLoadError == null ? "Existing folder config is unreadable" : lastLoadError);
        }
        ArrayList<FolderEntry> next = new ArrayList<>(entries.size());
        boolean removed = false;
        for (FolderEntry entry : entries) {
            if (entry.id().equals(folderId)) {
                removed = true;
            } else {
                next.add(entry);
            }
        }
        if (!removed) {
            return false;
        }
        save(next);
        entries = List.copyOf(next);
        return true;
    }

    public synchronized void setTabOpen(String folderId, boolean open) throws IOException {
        ensureLoaded();
        if (loadFailed) {
            throw new FolderValidationException(ErrorCode.INVALID_FILE,
                    lastLoadError == null ? "Existing folder config is unreadable" : lastLoadError);
        }
        ArrayList<FolderEntry> next = new ArrayList<>(entries.size());
        boolean changed = false;
        for (FolderEntry entry : entries) {
            if (entry.id().equals(folderId) && entry.openTab() != open) {
                next.add(entry.withOpenTab(open));
                changed = true;
            } else {
                next.add(entry);
            }
        }
        if (!changed) {
            return;
        }
        save(next);
        entries = List.copyOf(next);
    }

    /**
     * Validates a user-supplied custom model folder path.
     * Returns the canonical {@link Path#toRealPath(java.nio.file.LinkOption...) real path} on success.
     */
    public static Path validateFolderPath(String rawPath,
                                          @Nullable Path builtRoot,
                                          @Nullable Path customRoot,
                                          @Nullable Path authRoot,
                                          @Nullable Path cloudRoot,
                                          @Nullable Path cacheRoot) {
        if (rawPath == null || rawPath.isBlank()) {
            throw new FolderValidationException(ErrorCode.BLANK_PATH, "Folder path cannot be blank");
        }
        String trimmed = rawPath.trim();
        Path parsed;
        try {
            parsed = Path.of(trimmed);
        } catch (InvalidPathException e) {
            throw new FolderValidationException(ErrorCode.INVALID_PATH, "Invalid folder path: " + trimmed, e);
        }
        if (!parsed.isAbsolute()) {
            throw new FolderValidationException(ErrorCode.RELATIVE_PATH, "Folder path must be absolute: " + trimmed);
        }
        if (!Files.exists(parsed)) {
            throw new FolderValidationException(ErrorCode.NOT_FOUND, "Folder does not exist: " + trimmed);
        }
        if (!Files.isDirectory(parsed)) {
            throw new FolderValidationException(ErrorCode.NOT_DIRECTORY, "Path is not a directory: " + trimmed);
        }
        Path real;
        try {
            real = parsed.toRealPath();
        } catch (IOException e) {
            throw new FolderValidationException(ErrorCode.NOT_FOUND, "Cannot resolve folder path: " + trimmed, e);
        }
        Path fsRoot = real.getRoot();
        if (real.getParent() == null || (fsRoot != null && real.equals(fsRoot))) {
            throw new FolderValidationException(ErrorCode.FILESYSTEM_ROOT,
                    "Filesystem root cannot be added as a model folder: " + real);
        }
        for (Path managed : new Path[]{builtRoot, customRoot, authRoot, cloudRoot, cacheRoot}) {
            if (managed == null) {
                continue;
            }
            Path resolvedManaged = resolveComparable(managed);
            if (resolvedManaged == null) {
                continue;
            }
            if (real.equals(resolvedManaged) || real.startsWith(resolvedManaged) || resolvedManaged.startsWith(real)) {
                throw new FolderValidationException(ErrorCode.OVERLAPS_MANAGED_DIR,
                        "Folder overlaps managed storage directory: " + resolvedManaged);
            }
        }
        return real;
    }

    /**
     * Generates a deterministic unique ASCII slug from a folder basename.
     */
    public static String generateSlug(@Nullable String baseName, Set<String> existingIds) {
        String lower = baseName == null ? "" : baseName.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(Math.min(40, lower.length()));
        boolean lastDash = false;
        for (int i = 0; i < lower.length() && sb.length() < 40; i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_') {
                sb.append(c);
                lastDash = false;
            } else if (c == '-' || !lastDash) {
                if (sb.length() > 0 && !lastDash) {
                    sb.append('-');
                    lastDash = true;
                }
            }
        }
        String slug = sb.toString();
        while (slug.endsWith("-") || slug.endsWith("_")) {
            slug = slug.substring(0, slug.length() - 1);
        }
        while (slug.startsWith("-") || slug.startsWith("_")) {
            slug = slug.substring(1);
        }
        if (slug.isEmpty()) {
            slug = "folder";
        }
        if (!existingIds.contains(slug)) {
            return slug;
        }
        for (int suffix = 2; suffix < 10_000; suffix++) {
            String candidate = slug + "-" + suffix;
            if (!existingIds.contains(candidate)) {
                return candidate;
            }
        }
        return slug + "-" + System.currentTimeMillis();
    }

    private void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            JsonObject root = LocalJsonDocumentStore.readObject(file);
            if (root.size() == 0 && !Files.exists(file)) {
                entries = List.of();
                loadFailed = false;
                lastLoadError = null;
                return;
            }
            if (root.has("schema_version")) {
                JsonElement versionEl = root.get("schema_version");
                if (!versionEl.isJsonPrimitive() || !versionEl.getAsJsonPrimitive().isNumber()
                        || versionEl.getAsInt() != SCHEMA_VERSION) {
                    throw new IOException("Unsupported schema_version in " + file.getFileName());
                }
            }
            ArrayList<FolderEntry> parsed = new ArrayList<>();
            Set<String> seenIds = new LinkedHashSet<>();
            if (root.has("folders")) {
                JsonElement foldersEl = root.get("folders");
                if (!foldersEl.isJsonArray()) {
                    throw new IOException("'folders' must be an array in " + file.getFileName());
                }
                JsonArray arr = foldersEl.getAsJsonArray();
                for (JsonElement el : arr) {
                    if (!el.isJsonObject()) {
                        throw new IOException("Folder entry must be an object in " + file.getFileName());
                    }
                    JsonObject obj = el.getAsJsonObject();
                    String id = stringOrNull(obj, "id");
                    String name = stringOrNull(obj, "name");
                    String path = stringOrNull(obj, "path");
                    if (id == null || id.isBlank() || path == null || path.isBlank()) {
                        throw new IOException("Folder entry missing required id or path");
                    }
                    id = id.toLowerCase(Locale.ROOT);
                    if (!seenIds.add(id)) {
                        throw new IOException("Duplicate folder id in config: " + id);
                    }
                    boolean enabled = !obj.has("enabled") || (obj.get("enabled").isJsonPrimitive() && obj.get("enabled").getAsBoolean());
                    boolean openTab = !obj.has("openTab") || (obj.get("openTab").isJsonPrimitive() && obj.get("openTab").getAsBoolean());
                    if (name == null || name.isBlank()) {
                        Path fileName = Path.of(path).getFileName();
                        name = fileName == null ? id : fileName.toString();
                    }
                    parsed.add(new FolderEntry(id, name, path, enabled, openTab));
                }
            }
            entries = List.copyOf(parsed);
            loadFailed = false;
            lastLoadError = null;
        } catch (IOException | RuntimeException e) {
            entries = List.of();
            loadFailed = true;
            lastLoadError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            YesSteveModel.LOGGER.warn("[SM] Failed to load {}; refusing to overwrite file", file, e);
        }
    }

    private void save(List<FolderEntry> list) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", SCHEMA_VERSION);
        JsonArray arr = new JsonArray();
        for (FolderEntry entry : list) {
            JsonObject obj = new JsonObject();
            obj.addProperty("id", entry.id());
            obj.addProperty("name", entry.name());
            obj.addProperty("path", entry.path());
            obj.addProperty("enabled", entry.enabled());
            obj.addProperty("openTab", entry.openTab());
            arr.add(obj);
        }
        root.add("folders", arr);
        LocalJsonDocumentStore.saveObject(file, root);
    }

    @Nullable
    private static String stringOrNull(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive() || !obj.get(key).getAsJsonPrimitive().isString()) {
            return null;
        }
        return obj.get(key).getAsString();
    }

    @Nullable
    private static Path resolveComparable(String path) {
        try {
            return resolveComparable(Path.of(path));
        } catch (InvalidPathException e) {
            return null;
        }
    }

    @Nullable
    private static Path resolveComparable(Path path) {
        try {
            return Files.exists(path) ? path.toRealPath() : path.toAbsolutePath().normalize();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }
}
