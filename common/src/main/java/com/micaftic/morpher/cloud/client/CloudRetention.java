package com.micaftic.morpher.cloud.client;

import com.micaftic.morpher.core.storage.ContentAddressedDiskStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps the browsing path free of file operations. Markers contain only hashes,
 * never account credentials, model names, or server-provided path components. */
final class CloudRetention {
    private final Path root;
    private final java.util.Map<String,String> keys = new java.util.LinkedHashMap<>(256,0.75f,true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String,String> entry) {
            return size() > 512;
        }
    };
    private final Set<String> hashes = ConcurrentHashMap.newKeySet();
    private final java.util.Map<String,Set<String>> owners = new ConcurrentHashMap<>();
    private final Set<String> knownIds = ConcurrentHashMap.newKeySet();

    CloudRetention(Path root) {
        this.root = root;
        try (var paths = Files.walk(root.resolve("selected"), 2)) {
            paths.filter(Files::isRegularFile).forEach(path -> {
                String name = path.getFileName().toString();
                if (name.endsWith(".bin") && ContentAddressedDiskStore.isValidKey(name.substring(0, name.length()-4)))
                    hashes.add(name.substring(0, name.length()-4));
            });
        } catch (IOException ignored) { /* first run */ }
        try (var paths = Files.walk(root.resolve("references"), 2)) {
            paths.filter(Files::isRegularFile).forEach(path -> {
                String id = path.getFileName().toString(), hash = path.getParent().getFileName().toString();
                if (hashes.contains(hash) && ContentAddressedDiskStore.isValidKey(id)) remember(hash, id);
            });
        } catch (IOException ignored) { /* no references yet */ }
    }

    private static String id(String asset) {
        return ContentAddressedDiskStore.sha256Hex(asset.getBytes(StandardCharsets.UTF_8));
    }
    private void remember(String hash, String key) {
        owners.computeIfAbsent(hash, unused -> ConcurrentHashMap.newKeySet()).add(key);
        knownIds.add(key);
    }
    int count() { return hashes.size(); }
    boolean has(String hash) { return hashes.contains(hash); }
    boolean hasPrevious(String asset) {
        synchronized (keys) {
            return knownIds.contains(keys.computeIfAbsent(asset, CloudRetention::id));
        }
    }
    synchronized void add(CloudAssetRef ref) {
        String hash = ref.rawSha256(), key = id(ref.assetId());
        Path folder = root.resolve("references").resolve(hash);
        try {
            Files.createDirectories(folder);
            Path marker = folder.resolve(key);
            if (!Files.exists(marker)) Files.createFile(marker);
            hashes.add(hash);
            remember(hash, key);
        } catch (IOException error) { throw new UncheckedIOException(error); }
    }
    synchronized boolean release(CloudAssetRef ref) {
        String hash = ref.rawSha256(), key = id(ref.assetId());
        var ids = owners.get(hash);
        if (ids == null || !ids.contains(key)) return false;
        try { Files.deleteIfExists(root.resolve("references").resolve(hash).resolve(key)); }
        catch (IOException error) { throw new UncheckedIOException(error); }
        ids.remove(key);
        if (owners.values().stream().noneMatch(values -> values.contains(key))) knownIds.remove(key);
        if (!ids.isEmpty()) return false;
        owners.remove(hash);
        hashes.remove(hash);
        return true;
    }
    synchronized void discard(String hash) {
        var ids = owners.remove(hash);
        hashes.remove(hash);
        if (ids == null) return;
        for (String key : ids) {
            if (owners.values().stream().noneMatch(values -> values.contains(key))) knownIds.remove(key);
            try { Files.deleteIfExists(root.resolve("references").resolve(hash).resolve(key)); }
            catch (IOException error) { throw new UncheckedIOException(error); }
        }
    }
    synchronized void clear() {
        for (var entry : owners.entrySet()) {
            for (String key : entry.getValue()) {
                try { Files.deleteIfExists(root.resolve("references").resolve(entry.getKey()).resolve(key)); }
                catch (IOException error) { throw new UncheckedIOException(error); }
            }
        }
        hashes.clear(); owners.clear(); knownIds.clear();
    }
}
