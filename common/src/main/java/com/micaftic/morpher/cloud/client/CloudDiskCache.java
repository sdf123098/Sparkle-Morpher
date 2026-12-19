package com.micaftic.morpher.cloud.client;

import com.micaftic.morpher.core.storage.ContentAddressedDiskStore;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Content-addressed byte store for Cloud display payloads.
 *
 * <p>Delegates storage and mtime-LRU eviction across {@code objects/} and {@code thumbs/}
 * namespaces to {@link ContentAddressedDiskStore}.</p>
 */
public final class CloudDiskCache {

    /** Default budget; the configuration file may raise or lower it. */
    public static final long DEFAULT_MAX_BYTES = 512L * 1024L * 1024L;
    public static final long MIN_MAX_BYTES = 64L * 1024L * 1024L;
    public static final long MAX_MAX_BYTES = 8L * 1024L * 1024L * 1024L;
    /** One object is never larger than the display ceiling; keeps a single write bounded. */
    public static final long MAX_OBJECT_BYTES = 256L * 1024L * 1024L;

    static final String OBJECTS = "objects";
    static final String THUMBS = "thumbs";

    private final ContentAddressedDiskStore store;
    private final ContentAddressedDiskStore selected;
    private static final String SAVED = "selected";

    private final CloudRetention index;

    public boolean known(String hash) { return index.has(hash); }
    public boolean hasPrevious(String asset) { return index.hasPrevious(asset); }
    public synchronized void remember(CloudAssetRef ref) {
        if (retained(ref.rawSha256())) index.add(ref);
    }
    public synchronized void forget(CloudAssetRef ref) {
        if (index.release(ref)) selected.remove(ref.rawSha256());
    }
    public long selectedBytes() { return selected.residentBytes(); }
    public int selectedCount() { return index.count(); }
    public boolean retained(String hash) { return selected.has(SAVED, hash, MAX_OBJECT_BYTES); }
    public synchronized void clearSelected() { index.clear(); selected.clear(); }

    /** A selected file has no LRU expiry. Only store verified complete objects. */
    public synchronized void retain(String hash, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_OBJECT_BYTES
                || !CloudAssetCache.sha256(bytes).equals(hash)) throw new IllegalArgumentException("Invalid Cloud payload");
        if (!retained(hash)) selected.write(SAVED, hash, bytes);
        if (!retained(hash)) throw new java.io.UncheckedIOException(new java.io.IOException("Cannot save Cloud model to disk"));
        store.remove(OBJECTS, hash);
    }

    public CloudDiskCache(Path root, long maxBytes) {
        this.store = new ContentAddressedDiskStore(root, List.of(OBJECTS, THUMBS), maxBytes);
        this.index = new CloudRetention(root);
        this.selected = new ContentAddressedDiskStore(root, List.of(SAVED), Long.MAX_VALUE);
    }

    /**
     * The runtime cache, or {@code null} when the feature is switched off. A
     * disabled cache must behave exactly like the previous memory-only build.
     */
    public static CloudDiskCache fromConfig(Path cacheRoot) {
        if (cacheRoot == null) return null;
        if (!com.micaftic.morpher.config.GeneralConfig.safeGet(
                com.micaftic.morpher.config.GeneralConfig.CLOUD_DISK_CACHE, true)) return null;
        long megabytes = DEFAULT_MAX_BYTES / (1024L * 1024L);
        try {
            var configured = com.micaftic.morpher.config.GeneralConfig.CLOUD_DISK_CACHE_MEGABYTES;
            if (configured != null) megabytes = configured.get();
        } catch (RuntimeException unavailable) {
            megabytes = DEFAULT_MAX_BYTES / (1024L * 1024L);
        }
        long bound = Math.max(MIN_MAX_BYTES, Math.min(MAX_MAX_BYTES, megabytes * 1024L * 1024L));
        try {
            return new CloudDiskCache(cacheRoot, bound);
        } catch (RuntimeException unusable) {
            return null;
        }
    }

    public Path root() { return store.root(); }

    public long maxBytes() { return store.maxBytes(); }

    public long residentBytes() { return store.residentBytes(); }

    public int objectCount() { return store.count(OBJECTS); }

    /** Verified original model bytes, or {@code null} when absent or unusable. */
    public byte[] readObject(String sha256) {
        byte[] pinned = selected.read(SAVED, sha256, MAX_OBJECT_BYTES);
        if (pinned != null) {
            if (CloudAssetCache.sha256(pinned).equals(sha256)) return pinned;
            selected.remove(sha256);
        }
        return store.read(OBJECTS, sha256, store.maxBytes());
    }

    /** Card image bytes keyed by the hash of their public path. */
    public byte[] readThumbnail(String key) {
        return store.read(THUMBS, key, CloudThumbnailPolicy.MAX_BYTES);
    }

    public void writeObject(String sha256, byte[] bytes) {
        if (bytes == null || bytes.length > MAX_OBJECT_BYTES) return;
        store.write(OBJECTS, sha256, bytes);
    }

    public void writeThumbnail(String key, byte[] bytes) {
        if (bytes == null || bytes.length > CloudThumbnailPolicy.MAX_BYTES) return;
        store.write(THUMBS, key, bytes);
    }

    /** Drops one object from both namespaces; used when the server revokes a revision. */
    public void remove(String key) {
        store.remove(key);
    }

    /** Empties the store; used when the account or instance changes identity. */
    public void clear() {
        store.clear();
    }

    /** Stable key for a public thumbnail path, so a lookup precedes the download. */
    public static String thumbnailKey(String path) {
        return CloudAssetCache.sha256(String.valueOf(path).toLowerCase(Locale.ROOT)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
