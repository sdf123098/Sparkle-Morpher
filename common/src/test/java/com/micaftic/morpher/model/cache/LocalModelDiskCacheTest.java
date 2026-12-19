package com.micaftic.morpher.model.cache;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class LocalModelDiskCacheTest {

    @Test
    void defaultsToTwoGibAndKeysIncludeImporterIdentity(@TempDir Path root) {
        assertEquals(2L * 1024L * 1024L * 1024L, LocalModelDiskCache.DEFAULT_MAX_BYTES);
        byte[] src = "sample-model-bytes".getBytes();
        String k1 = LocalModelDiskCache.decodedKey(src, "identity-v1");
        String k2 = LocalModelDiskCache.decodedKey(src, "identity-v2");
        assertNotEquals(k1, k2);
        assertEquals(64, k1.length());
    }

    @Test
    void roundTripsVerifiedPayloadAndRejectsCorruption(@TempDir Path root) throws Exception {
        LocalModelDiskCache cache = new LocalModelDiskCache(root, 4096);
        String key = LocalModelDiskCache.decodedKey("raw".getBytes(), "id-1");
        byte[] payload = "decoded-payload-v1".getBytes();
        cache.writeDecoded(key, payload);
        assertTrue(cache.hasDecoded(key));
        assertArrayEquals(payload, cache.readDecoded(key));

        Path cachedFile = root.resolve("decoded").resolve(key.substring(0, 2)).resolve(key + ".bin");
        byte[] tampered = Files.readAllBytes(cachedFile);
        tampered[tampered.length - 1] ^= 0x55;
        Files.write(cachedFile, tampered);

        assertNull(cache.readDecoded(key));
        assertFalse(Files.exists(cachedFile), "Corrupted entry must be deleted on validation failure");
    }

    @Test
    void evictsLeastRecentlyUsedEntriesUnderByteBudget(@TempDir Path root) throws Exception {
        LocalModelDiskCache cache = new LocalModelDiskCache(root, 180);
        String k1 = LocalModelDiskCache.decodedKey("one".getBytes(), "id");
        String k2 = LocalModelDiskCache.decodedKey("two".getBytes(), "id");
        String k3 = LocalModelDiskCache.decodedKey("three".getBytes(), "id");
        byte[] chunk = new byte[40];
        cache.writeDecoded(k1, chunk);
        Thread.sleep(20);
        cache.writeDecoded(k2, chunk);
        Thread.sleep(20);
        // Touch k1 by reading it so k2 becomes the oldest.
        assertNotNull(cache.readDecoded(k1));
        Thread.sleep(20);
        cache.writeDecoded(k3, chunk);

        assertTrue(cache.hasDecoded(k1), "Recently read k1 should survive LRU eviction");
        assertTrue(cache.hasDecoded(k3), "Newly written k3 must exist");
        assertFalse(cache.hasDecoded(k2), "Oldest untouched k2 must be evicted when over budget");
        assertTrue(cache.residentBytes() <= cache.maxBytes());
    }

    @Test
    void populatesDecodedBinaryEnvelopeAndReusesDiskHitWithoutReDecoding(@TempDir Path root) throws Exception {
        LocalModelDiskCache cache = new LocalModelDiskCache(root, 4L * 1024L * 1024L);
        com.micaftic.morpher.resource.pojo.RawYsmModel raw = new com.micaftic.morpher.resource.pojo.RawYsmModel();
        raw.formatVersion = 32;
        raw.metadata.name = "disk-cached-demo";
        raw.mainEntity.mainModel = new com.micaftic.morpher.resource.pojo.RawYsmModel.RawGeometry();
        raw.mainEntity.mainModel.modelType = 1;
        raw.mainEntity.mainModel.identifier = "geometry.demo";
        byte[] srcBytes = "synthetic-ysm-bytes".getBytes();
        int[] decodeCalls = {0};

        com.micaftic.morpher.resource.pojo.RawYsmModel first = cache.readOrPopulateDecoded("demo.ysm", srcBytes, () -> {
            decodeCalls[0]++;
            return raw;
        });
        assertEquals(1, decodeCalls[0]);
        assertEquals("disk-cached-demo", first.metadata.name);

        LocalModelDiskCache reloaded = new LocalModelDiskCache(root, 4L * 1024L * 1024L);
        com.micaftic.morpher.resource.pojo.RawYsmModel second = reloaded.readOrPopulateDecoded("demo.ysm", srcBytes, () -> {
            decodeCalls[0]++;
            return raw;
        });
        assertEquals(1, decodeCalls[0], "Second launch must decode from LocalModelDiskCache instead of source bytes");
        assertEquals("disk-cached-demo", second.metadata.name);
        assertNotNull(second.mainEntity.mainModel);
        assertEquals("geometry.demo", second.mainEntity.mainModel.identifier);
    }
}
