package com.micaftic.morpher.core.storage;

import com.micaftic.morpher.core.storage.LocalModelFoldersStore.ErrorCode;
import com.micaftic.morpher.core.storage.LocalModelFoldersStore.FolderEntry;
import com.micaftic.morpher.core.storage.LocalModelFoldersStore.FolderValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LocalModelFoldersStoreTest {

    @TempDir
    Path tempDir;

    private LocalModelFoldersStore newStore(Path configDir) {
        return new LocalModelFoldersStore(
                configDir.resolve(LocalModelFoldersStore.FILE_NAME),
                configDir.resolve("built"),
                configDir.resolve("custom"),
                configDir.resolve("auth"),
                configDir.resolve("cloud_models"),
                configDir.resolve("cache"));
    }

    @Test
    void addReloadToggleTabAndRemoveRoundTrip() throws Exception {
        Path configDir = tempDir.resolve("config");
        Path extA = Files.createDirectories(tempDir.resolve("My Models"));
        Path extB = Files.createDirectories(tempDir.resolve("中文目录"));

        LocalModelFoldersStore store = newStore(configDir);
        assertTrue(store.list().isEmpty());

        FolderEntry addedA = store.add("", extA.toString());
        assertEquals("my-models", addedA.id());
        assertEquals("My Models", addedA.name());
        assertEquals(extA.toRealPath().toString(), addedA.path());
        assertTrue(addedA.enabled());
        assertTrue(addedA.openTab());

        FolderEntry addedB = store.add("Custom B", extB.toString());
        assertEquals("folder", addedB.id());
        assertEquals("Custom B", addedB.name());

        store.setTabOpen(addedA.id(), false);

        // Reload from disk in a fresh instance
        LocalModelFoldersStore reloaded = newStore(configDir);
        List<FolderEntry> entries = reloaded.list();
        assertEquals(2, entries.size());
        assertEquals(addedA.id(), entries.get(0).id());
        assertFalse(entries.get(0).openTab());
        assertEquals(addedB.id(), entries.get(1).id());
        assertTrue(entries.get(1).openTab());

        assertTrue(reloaded.remove(addedA.id()));
        assertFalse(reloaded.remove("missing"));
        assertEquals(1, newStore(configDir).list().size());
    }

    @Test
    void validationRejectsInvalidPaths() throws Exception {
        Path configDir = tempDir.resolve("config");
        Path built = Files.createDirectories(configDir.resolve("built"));
        Path custom = Files.createDirectories(configDir.resolve("custom"));
        Path customSub = Files.createDirectories(custom.resolve("sub"));
        Path auth = Files.createDirectories(configDir.resolve("auth"));
        Path cloud = Files.createDirectories(configDir.resolve("cloud_models"));
        Path cache = Files.createDirectories(configDir.resolve("cache"));
        Path regularFile = tempDir.resolve("file.txt");
        Files.writeString(regularFile, "x", StandardCharsets.UTF_8);
        Path missing = tempDir.resolve("does-not-exist");
        Path fsRoot = tempDir.toAbsolutePath().getRoot();

        LocalModelFoldersStore store = newStore(configDir);

        assertCode(ErrorCode.BLANK_PATH, () -> store.add("", "   "));
        assertCode(ErrorCode.RELATIVE_PATH, () -> store.add("", "relative/folder"));
        assertCode(ErrorCode.NOT_FOUND, () -> store.add("", missing.toString()));
        assertCode(ErrorCode.NOT_DIRECTORY, () -> store.add("", regularFile.toString()));
        if (fsRoot != null) {
            assertCode(ErrorCode.FILESYSTEM_ROOT, () -> store.add("", fsRoot.toString()));
        }
        assertCode(ErrorCode.OVERLAPS_MANAGED_DIR, () -> store.add("", built.toString()));
        assertCode(ErrorCode.OVERLAPS_MANAGED_DIR, () -> store.add("", custom.toString()));
        assertCode(ErrorCode.OVERLAPS_MANAGED_DIR, () -> store.add("", customSub.toString()));
        assertCode(ErrorCode.OVERLAPS_MANAGED_DIR, () -> store.add("", auth.toString()));
        assertCode(ErrorCode.OVERLAPS_MANAGED_DIR, () -> store.add("", cloud.toString()));
        assertCode(ErrorCode.OVERLAPS_MANAGED_DIR, () -> store.add("", cache.toString()));
        // Ancestor of managed directories
        assertCode(ErrorCode.OVERLAPS_MANAGED_DIR, () -> store.add("", configDir.toString()));

        // Duplicate real path
        Path ext = Files.createDirectories(tempDir.resolve("models-dup"));
        store.add("One", ext.toString());
        assertCode(ErrorCode.DUPLICATE_PATH, () -> store.add("Two", ext.toString()));
    }

    @Test
    void corruptJsonIsNeverOverwritten() throws Exception {
        Path configDir = tempDir.resolve("config");
        Files.createDirectories(configDir);
        Path file = configDir.resolve(LocalModelFoldersStore.FILE_NAME);
        byte[] corrupt = "{not valid json".getBytes(StandardCharsets.UTF_8);
        Files.write(file, corrupt);

        Path ext = Files.createDirectories(tempDir.resolve("safe-dir"));
        LocalModelFoldersStore store = newStore(configDir);
        assertTrue(store.list().isEmpty());
        assertTrue(store.isLoadFailed());

        assertCode(ErrorCode.INVALID_FILE, () -> store.add("Test", ext.toString()));
        assertCode(ErrorCode.INVALID_FILE, () -> store.remove("anything"));
        assertCode(ErrorCode.INVALID_FILE, () -> store.setTabOpen("anything", false));
        assertArrayEquals(corrupt, Files.readAllBytes(file));
    }

    @Test
    void slugGenerationHandlesCollisions() {
        assertEquals("pack-a", LocalModelFoldersStore.generateSlug("Pack A!", Set.of()));
        assertEquals("pack-a-2", LocalModelFoldersStore.generateSlug("Pack A!", Set.of("pack-a")));
        assertEquals("folder", LocalModelFoldersStore.generateSlug("模型合集", Set.of()));
        assertEquals("folder-2", LocalModelFoldersStore.generateSlug("模型合集", Set.of("folder")));
    }

    private static void assertCode(ErrorCode expected, ThrowingRunnable action) {
        FolderValidationException ex = assertThrows(FolderValidationException.class, action::run);
        assertEquals(expected, ex.code());
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws IOException;
    }
}
