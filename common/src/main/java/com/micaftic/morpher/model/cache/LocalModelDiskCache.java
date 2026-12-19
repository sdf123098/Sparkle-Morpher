package com.micaftic.morpher.model.cache;

import com.micaftic.morpher.core.security.YSMByteBuf;
import com.micaftic.morpher.core.storage.ContentAddressedDiskStore;
import com.micaftic.morpher.core.storage.ModelStoragePaths;
import com.micaftic.morpher.resource.MemoryModelParser;
import com.micaftic.morpher.resource.YSMBinaryDeserializer;
import com.micaftic.morpher.resource.YSMBinarySerializer;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import io.netty.buffer.ByteBuf;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;

/**
 * Cross-launch LRU disk cache (~2 GiB default) for decoded non-auth local model data
 * and card thumbnails under {@code cache/client/}.
 */
public final class LocalModelDiskCache {

    @FunctionalInterface
    public interface RawModelDecoder {
        RawYsmModel decode() throws Exception;
    }

    public static final long DEFAULT_MAX_BYTES = 2L * 1024L * 1024L * 1024L;
    public static final long MAX_OBJECT_BYTES = 256L * 1024L * 1024L;
    public static final String DECODED = "decoded";
    public static final String THUMBS = "thumbs";

    private static final int DECODED_SERIAL_FORMAT = 32;
    private static final String DECODED_IMPORT_IDENTITY = "ysm-bin-f" + DECODED_SERIAL_FORMAT + "-v1";
    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("sm.localDiskCache", "true"));
    private static final int ENVELOPE_MAGIC = 0x534D4443; // "SMDC"
    private static final int ENVELOPE_VERSION = 1;
    private static final int ENVELOPE_HEADER_BYTES = 4 + 4 + 4 + 32; // magic + version + len + sha256
    private static volatile LocalModelDiskCache shared;

    private final ContentAddressedDiskStore store;

    public LocalModelDiskCache(Path root) {
        this(root, DEFAULT_MAX_BYTES);
    }

    public LocalModelDiskCache(Path root, long maxBytes) {
        this.store = new ContentAddressedDiskStore(root, List.of(DECODED, THUMBS), maxBytes);
    }

    public static boolean isEnabled() {
        return ENABLED;
    }

    /** Returns the shared client cache instance, or {@code null} when disabled or uninitialized. */
    public static LocalModelDiskCache shared() {
        if (!ENABLED) {
            return null;
        }
        final Path root;
        try {
            root = ModelStoragePaths.cacheClient().resolve("disk-cache").toAbsolutePath().normalize();
        } catch (IllegalStateException uninitialized) {
            return null;
        }
        LocalModelDiskCache current = shared;
        if (current != null && current.store.root().equals(root)) {
            return current;
        }
        synchronized (LocalModelDiskCache.class) {
            current = shared;
            if (current == null || !current.store.root().equals(root)) {
                current = new LocalModelDiskCache(root);
                shared = current;
            }
            return current;
        }
    }

    /** Decodes a non-auth model via the cache when available, otherwise calls {@code decoder}. */
    public static RawYsmModel decodeOrRead(LocalModelDiskCache cache, String fileName, byte[] sourceBytes,
                                           RawModelDecoder decoder) throws Exception {
        if (cache == null || sourceBytes == null || sourceBytes.length == 0) {
            return decoder.decode();
        }
        return cache.readOrPopulateDecoded(fileName, sourceBytes, decoder);
    }

    public RawYsmModel readOrPopulateDecoded(String fileName, byte[] sourceBytes, RawModelDecoder decoder) throws Exception {
        String key = decodedKeyForFile(fileName, sourceBytes);
        byte[] cached = readDecoded(key);
        if (cached != null) {
            try {
                return deserializeDecoded(cached);
            } catch (Exception corrupt) {
                removeDecoded(key);
            }
        }
        RawYsmModel decoded = decoder.decode();
        tryWriteDecoded(key, decoded);
        return decoded;
    }

    public void warmDecodedIfMissing(String fileName, byte[] sourceBytes, RawModelDecoder decoder) throws Exception {
        if (sourceBytes == null || sourceBytes.length == 0) {
            return;
        }
        String key = decodedKeyForFile(fileName, sourceBytes);
        if (hasDecoded(key)) {
            return;
        }
        RawYsmModel decoded = decoder.decode();
        tryWriteDecoded(key, decoded);
    }

    private static String decodedKeyForFile(String fileName, byte[] sourceBytes) {
        String kind = fileName == null ? "" : MemoryModelParser.detectKind(fileName).name();
        return decodedKey(sourceBytes, DECODED_IMPORT_IDENTITY + ":" + kind);
    }

    private void tryWriteDecoded(String key, RawYsmModel decoded) {
        if (!isCacheableDecoded(decoded)) {
            return;
        }
        try {
            byte[] serialized = serializeDecoded(decoded);
            if (serialized != null && serialized.length > 0) {
                writeDecoded(key, serialized);
            }
        } catch (RuntimeException ignored) {
            // Disk cache warmup is best-effort; never fail live model decoding.
        }
    }

    private static boolean isCacheableDecoded(RawYsmModel decoded) {
        return decoded != null
                && decoded.mainEntity != null
                && decoded.figuraArchiveBytes == null
                && decoded.coreArchiveBytes == null;
    }

    static byte[] serializeDecoded(RawYsmModel decoded) {
        try (YSMByteBuf serialized = YSMBinarySerializer.serialize(decoded, DECODED_SERIAL_FORMAT, false)) {
            ByteBuf raw = serialized.getRawBuf();
            if (raw.hasArray()) {
                return Arrays.copyOfRange(raw.array(),
                        raw.arrayOffset() + raw.readerIndex(),
                        raw.arrayOffset() + raw.readerIndex() + raw.readableBytes());
            }
            return serialized.toArray();
        }
    }

    static RawYsmModel deserializeDecoded(byte[] payload) throws Exception {
        try (YSMBinaryDeserializer deserializer = new YSMBinaryDeserializer(payload, DECODED_SERIAL_FORMAT)) {
            return deserializer.deserialize();
        }
    }

    /** Deterministic content-addressed cache key combining schema, importer identity and source bytes. */
    public static String decodedKey(byte[] sourceBytes, String importIdentity) {
        String identity = importIdentity == null ? "" : importIdentity;
        String sourceHash = ContentAddressedDiskStore.sha256Hex(sourceBytes);
        return ContentAddressedDiskStore.sha256Hex(("decoded:v1\0" + identity + "\0" + sourceHash)
                .getBytes(StandardCharsets.UTF_8));
    }

    public static String thumbnailKey(String modelId, String variantKey, long revision) {
        return ContentAddressedDiskStore.sha256Hex(("thumb:v1\0" + modelId + "\0" + variantKey + "\0" + revision)
                .getBytes(StandardCharsets.UTF_8));
    }

    public long maxBytes() { return store.maxBytes(); }

    public long residentBytes() { return store.residentBytes(); }

    public int decodedCount() { return store.count(DECODED); }

    public boolean hasDecoded(String key) {
        return store.has(DECODED, key, MAX_OBJECT_BYTES + ENVELOPE_HEADER_BYTES);
    }

    public byte[] readDecoded(String key) {
        return readVerified(DECODED, key, MAX_OBJECT_BYTES);
    }

    public void writeDecoded(String key, byte[] payload) {
        writeVerified(DECODED, key, payload, MAX_OBJECT_BYTES);
    }

    public byte[] readThumbnail(String key) {
        return readVerified(THUMBS, key, 16L * 1024L * 1024L);
    }

    public void writeThumbnail(String key, byte[] payload) {
        writeVerified(THUMBS, key, payload, 16L * 1024L * 1024L);
    }

    public void removeDecoded(String key) {
        store.remove(DECODED, key);
    }

    public void clear() {
        store.clear();
    }

    private byte[] readVerified(String namespace, String key, long maxPayload) {
        byte[] raw = store.read(namespace, key, maxPayload + ENVELOPE_HEADER_BYTES);
        if (raw == null || raw.length < ENVELOPE_HEADER_BYTES) {
            if (raw != null) store.remove(namespace, key);
            return null;
        }
        ByteBuffer buf = ByteBuffer.wrap(raw);
        int magic = buf.getInt();
        int version = buf.getInt();
        int payloadLen = buf.getInt();
        if (magic != ENVELOPE_MAGIC || version != ENVELOPE_VERSION
                || payloadLen < 0 || payloadLen > maxPayload
                || raw.length != ENVELOPE_HEADER_BYTES + payloadLen) {
            store.remove(namespace, key);
            return null;
        }
        byte[] expectedDigest = new byte[32];
        buf.get(expectedDigest);
        byte[] payload = Arrays.copyOfRange(raw, ENVELOPE_HEADER_BYTES, raw.length);
        if (!Arrays.equals(expectedDigest, sha256(payload))) {
            store.remove(namespace, key);
            return null;
        }
        return payload;
    }

    private void writeVerified(String namespace, String key, byte[] payload, long maxPayload) {
        if (payload == null || payload.length == 0 || payload.length > maxPayload) return;
        byte[] digest = sha256(payload);
        byte[] raw = new byte[ENVELOPE_HEADER_BYTES + payload.length];
        ByteBuffer buf = ByteBuffer.wrap(raw);
        buf.putInt(ENVELOPE_MAGIC);
        buf.putInt(ENVELOPE_VERSION);
        buf.putInt(payload.length);
        buf.put(digest);
        buf.put(payload);
        store.write(namespace, key, raw);
    }

    private static byte[] sha256(byte[] payload) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(payload);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 missing", impossible);
        }
    }
}
