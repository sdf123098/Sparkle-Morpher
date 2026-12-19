package com.micaftic.morpher.core.storage;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Thread-safe, content-addressed byte store with modification-time LRU eviction across
 * one or more subdirectories sharing a single byte budget.
 */
public final class ContentAddressedDiskStore {

    private static final Pattern KEY = Pattern.compile("[0-9a-f]{64}");

    private final Path root;
    private final List<String> namespaces;
    private final long maxBytes;
    private long totalBytes;

    public ContentAddressedDiskStore(Path root, Collection<String> namespaces, long maxBytes) {
        if (root == null) throw new IllegalArgumentException("Cache root is required");
        if (namespaces == null || namespaces.isEmpty()) throw new IllegalArgumentException("At least one namespace is required");
        if (maxBytes < 1L) throw new IllegalArgumentException("Cache budget must be positive");
        this.root = root.toAbsolutePath().normalize();
        this.namespaces = List.copyOf(namespaces);
        this.maxBytes = maxBytes;
        this.totalBytes = rescan();
    }

    public Path root() { return root; }

    public long maxBytes() { return maxBytes; }

    public synchronized long residentBytes() { return totalBytes; }

    public synchronized int count(String namespace) {
        if (!namespaces.contains(namespace)) return 0;
        try (Stream<Path> paths = Files.walk(root.resolve(namespace))) {
            return (int) paths.filter(path -> path.getFileName().toString().endsWith(".bin")).count();
        } catch (IOException empty) {
            return 0;
        }
    }

    public boolean has(String namespace, String key, long limit) {
        if (!isValidKey(key) || !namespaces.contains(namespace)) return false;
        Path file = pathFor(namespace, key);
        try {
            if (!Files.isRegularFile(file)) return false;
            long size = Files.size(file);
            return size > 0L && size <= limit;
        } catch (IOException ignored) {
            return false;
        }
    }

    public byte[] read(String namespace, String key, long limit) {
        if (!isValidKey(key) || !namespaces.contains(namespace)) return null;
        Path file = pathFor(namespace, key);
        try {
            if (!Files.isRegularFile(file)) return null;
            long size = Files.size(file);
            if (size <= 0L || size > limit) {
                synchronized (this) {
                    if (Files.deleteIfExists(file)) totalBytes = Math.max(0L, totalBytes - size);
                }
                return null;
            }
            byte[] bytes = Files.readAllBytes(file);
            touch(file);
            return bytes;
        } catch (IOException unreadable) {
            return null;
        }
    }

    public void write(String namespace, String key, byte[] bytes) {
        if (!isValidKey(key) || !namespaces.contains(namespace) || bytes == null || bytes.length == 0) return;
        synchronized (this) {
            Path file = pathFor(namespace, key);
            if (Files.isRegularFile(file)) {
                touch(file);
                return;
            }
            evictToFit(bytes.length);
            Path directory = file.getParent();
            Path staging = null;
            try {
                Files.createDirectories(directory);
                staging = Files.createTempFile(directory, key.substring(0, 12) + "-", ".tmp");
                Files.write(staging, bytes);
                move(staging, file);
                staging = null;
                totalBytes += bytes.length;
                touch(file);
            } catch (IOException unwritable) {
                // Disk cache writes are best-effort and never break model loading.
            } finally {
                if (staging != null) {
                    try { Files.deleteIfExists(staging); } catch (IOException ignored) { }
                }
            }
        }
    }

    public synchronized void remove(String key) {
        if (!isValidKey(key)) return;
        for (String namespace : namespaces) {
            Path file = pathFor(namespace, key);
            try {
                long size = Files.size(file);
                if (Files.deleteIfExists(file)) totalBytes = Math.max(0L, totalBytes - size);
            } catch (IOException ignored) {
            }
        }
    }

    public synchronized void remove(String namespace, String key) {
        if (!isValidKey(key) || !namespaces.contains(namespace)) return;
        Path file = pathFor(namespace, key);
        try {
            long size = Files.size(file);
            if (Files.deleteIfExists(file)) totalBytes = Math.max(0L, totalBytes - size);
        } catch (IOException ignored) {
        }
    }

    public synchronized void clear() {
        for (String namespace : namespaces) {
            deleteTree(root.resolve(namespace));
        }
        totalBytes = 0L;
    }

    public static boolean isValidKey(String key) {
        return key != null && KEY.matcher(key).matches();
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                out.append(Character.forDigit((b >>> 4) & 0xF, 16));
                out.append(Character.forDigit(b & 0xF, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 missing", impossible);
        }
    }

    private Path pathFor(String namespace, String key) {
        return root.resolve(namespace).resolve(key.substring(0, 2)).resolve(key + ".bin");
    }

    private void evictToFit(long incoming) {
        if (totalBytes + incoming <= maxBytes) return;
        List<Candidate> candidates = new ArrayList<>();
        for (String namespace : namespaces) {
            try (Stream<Path> paths = Files.walk(root.resolve(namespace))) {
                for (Path path : paths.filter(Files::isRegularFile).toList()) {
                    try {
                        candidates.add(new Candidate(path, Files.size(path), Files.getLastModifiedTime(path)));
                    } catch (IOException ignored) { }
                }
            } catch (IOException ignored) { }
        }
        candidates.sort(Comparator.comparing(c -> c.modified));
        for (Candidate candidate : candidates) {
            if (totalBytes + incoming <= maxBytes) return;
            try {
                if (Files.deleteIfExists(candidate.path)) totalBytes = Math.max(0L, totalBytes - candidate.size);
            } catch (IOException ignored) { }
        }
    }

    private long rescan() {
        long total = 0L;
        for (String namespace : namespaces) {
            try (Stream<Path> paths = Files.walk(root.resolve(namespace))) {
                for (Path path : paths.filter(Files::isRegularFile).toList()) {
                    try { total += Files.size(path); } catch (IOException ignored) { }
                }
            } catch (IOException ignored) { }
        }
        return total;
    }

    private static void move(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException fallback) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void touch(Path file) {
        try {
            Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException ignored) {
        }
    }

    private static void deleteTree(Path directory) {
        if (directory == null || !Files.exists(directory)) return;
        try (Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try { Files.deleteIfExists(path); } catch (IOException ignored) { }
            });
        } catch (IOException ignored) { }
    }

    private static final class Candidate {
        final Path path;
        final long size;
        final FileTime modified;

        Candidate(Path path, long size, FileTime modified) {
            this.path = path;
            this.size = size;
            this.modified = modified;
        }
    }
}
