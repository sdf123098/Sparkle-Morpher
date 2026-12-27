package com.micaftic.morpher.core.model.catalog;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CpmFolderDetectorTest {

    @TempDir
    Path tempDir;

    private static void write(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }

    @Test
    void detectsLegacyCpmByModelIdAndByBones() throws IOException {
        Path byModelId = tempDir.resolve("legacy-default");
        write(byModelId.resolve("model.json"), """
                {"modelId":"default","modelName":"Default Player"}
                """);
        assertTrue(CpmFolderDetector.isCpmModelFolder(byModelId));
        assertEquals("Default Player", CpmFolderDetector.sniffName(byModelId));

        Path byBones = tempDir.resolve("legacy-bones");
        write(byBones.resolve("model.json"), """
                {"bones":[{"id":"head_c","parent":"head","boxes":[]}]}
                """);
        assertTrue(CpmFolderDetector.isCpmModelFolder(byBones));
    }

    @Test
    void detectsRemakeCpmWithCommentsAndPreservesUrls() throws IOException {
        Path remake = tempDir.resolve("asada-shino");
        write(remake.resolve("model.json"), """
                {
                  "name": "Asada Shino",
                  "url": "http://cpmmod.top/model/asada_shino",
                  "note": "escaped \\"//not a comment\\" tail\\\\", // trailing comment
                  // "default_scale": 1.333333,
                  "skeleton": { "type": "biped" },
                  "parts": [{ "name": "main_model", "texture": "asada_shino" }]
                }
                """);
        assertTrue(CpmFolderDetector.isCpmModelFolder(remake));
        assertEquals("Asada Shino", CpmFolderDetector.sniffName(remake));

        Path accessory = tempDir.resolve("remake-accessory");
        write(accessory.resolve("model.json"), """
                {"accessory": true, "parts": [{"name": "hat.json"}]}
                """);
        assertTrue(CpmFolderDetector.isCpmModelFolder(accessory));

        Path rootTexture = tempDir.resolve("remake-texture");
        write(rootTexture.resolve("model.json"), """
                {"texture": "skin.png", "parts": [{"name": "body.json"}]}
                """);
        assertTrue(CpmFolderDetector.isCpmModelFolder(rootTexture));
    }

    @Test
    void stripLineCommentsLeavesStringsAndEscapesIntact() {
        String input = "{\"url\":\"http://example.com/a//b\",\"q\":\"\\\"//keep\\\"\",\"e\":\"end\\\\\"} // drop\n\"ok\"";
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        CpmFolderDetector.stripLineComments(bytes);
        String stripped = new String(bytes, StandardCharsets.UTF_8);
        assertTrue(stripped.contains("\"http://example.com/a//b\""));
        assertTrue(stripped.contains("\"\\\"//keep\\\"\""));
        assertTrue(stripped.contains("\"end\\\\\""));
        assertFalse(stripped.contains("drop"));
        assertTrue(stripped.endsWith("\n\"ok\""));
    }

    @Test
    void detectsBomBlockCommentsAndTrailingCommasAndDirectExternalFolder() throws IOException {
        Path direct = tempDir.resolve("direct-cpm");
        write(direct.resolve("model.json"), "\uFEFF" + """
                {
                  /* block comment with // inside */
                  "name": "Direct CPM",
                  "skeleton": { "type": "biped", },
                  "parts": [
                    { "name": "main_model", "texture": "skin", },
                  ],
                }
                """);
        assertTrue(CpmFolderDetector.isCpmModelFolder(direct));
        assertEquals("Direct CPM", CpmFolderDetector.sniffName(direct));

        LocalModelCatalog catalog = new LocalModelCatalog(64L << 20);
        Map<String, LocalModelCatalog.Entry> entries = new LinkedHashMap<>();
        LocalModelCatalog.ScanResult res = catalog.scan(direct, false, CpmFolderDetector::isCpmModelFolder,
                "folder1", "ext/folder1/", Map.of(), entries);
        assertTrue(res.foundAny());
        assertEquals(1, entries.size());
        assertTrue(entries.containsKey("ext/folder1/direct-cpm"));
    }

    @Test
    void sniffNamePrefersInfoJsonThenModelNameThenName() throws IOException {
        Path withInfo = tempDir.resolve("with-info");
        write(withInfo.resolve("info.json"), """
                {"id": 1, "name": "Info Name"}
                """);
        write(withInfo.resolve("model.json"), """
                {"modelId": "x", "modelName": "Model Name"}
                """);
        assertEquals("Info Name", CpmFolderDetector.sniffName(withInfo));

        Path withModelName = tempDir.resolve("with-model-name");
        write(withModelName.resolve("model.json"), """
                {"modelId": "x", "modelName": "Legacy Display", "name": "Fallback Name"}
                """);
        assertEquals("Legacy Display", CpmFolderDetector.sniffName(withModelName));
        assertEquals("Legacy Display", LocalModelCatalog.sniffName(withModelName));

        Path withName = tempDir.resolve("with-name");
        write(withName.resolve("model.json"), """
                {
                  // comment before name
                  "name": "Remake Display",
                  "skeleton": {"type": "biped"},
                  "parts": [{"name": "a.json"}]
                }
                """);
        assertEquals("Remake Display", LocalModelCatalog.sniffName(withName));
    }

    @Test
    void rejectsNonCpmAndDefersToYsmFolders() throws IOException {
        Path ysm = tempDir.resolve("ysm-pack");
        write(ysm.resolve("ysm.json"), "{\"metadata\":{\"name\":\"YSM\"}}");
        write(ysm.resolve("model.json"), "{\"modelId\":\"should-ignore\"}");
        assertFalse(CpmFolderDetector.isCpmModelFolder(ysm));

        Path ysmLegacy = tempDir.resolve("ysm-legacy");
        write(ysmLegacy.resolve("main.json"), "{}");
        write(ysmLegacy.resolve("arm.json"), "{}");
        write(ysmLegacy.resolve("model.json"), "{\"modelId\":\"should-ignore\"}");
        assertFalse(CpmFolderDetector.isCpmModelFolder(ysmLegacy));

        Path bedrock = tempDir.resolve("bedrock");
        write(bedrock.resolve("model.json"), """
                {"format_version":"1.12.0","minecraft:geometry":[],"bones":[{"name":"root"}]}
                """);
        assertFalse(CpmFolderDetector.isCpmModelFolder(bedrock));

        Path emptyBones = tempDir.resolve("empty-bones");
        write(emptyBones.resolve("model.json"), "{\"bones\":[]}");
        assertFalse(CpmFolderDetector.isCpmModelFolder(emptyBones));

        Path emptyParts = tempDir.resolve("empty-parts");
        write(emptyParts.resolve("model.json"), "{\"parts\":[],\"skeleton\":{}}");
        assertFalse(CpmFolderDetector.isCpmModelFolder(emptyParts));

        Path randomJson = tempDir.resolve("random");
        write(randomJson.resolve("model.json"), "{\"foo\":\"bar\"}");
        assertFalse(CpmFolderDetector.isCpmModelFolder(randomJson));

        Path malformed = tempDir.resolve("malformed");
        write(malformed.resolve("model.json"), "{not json");
        assertFalse(CpmFolderDetector.isCpmModelFolder(malformed));

        Path missing = tempDir.resolve("empty-dir");
        Files.createDirectories(missing);
        assertFalse(CpmFolderDetector.isCpmModelFolder(missing));
        assertNull(CpmFolderDetector.sniffName(missing));
    }

    @Test
    void localModelCatalogSkipsSidecarBbmodelInsideRemakeFolder() throws IOException {
        Path root = tempDir.resolve("models");
        Path remake = root.resolve("192-zoroark");
        write(remake.resolve("model.json"), """
                {
                  "name": "Zoroark",
                  "skeleton": {"type": "biped"},
                  "parts": [{"name": "zoroark.geo", "texture": "zoroark_tex"}]
                }
                """);
        write(remake.resolve("zoroark.geo.json"), "{}");
        write(remake.resolve("zoroark.bbmodel"), "{\"name\":\"sidecar\"}");

        Path nestedLegacy = root.resolve("12-Rubik").resolve("'s Cube");
        write(nestedLegacy.resolve("model.json"), """
                {"modelId":"rubik","modelName":"Rubik's Cube","bones":[{"id":"root","boxes":[]}]}
                """);

        Map<String, LocalModelCatalog.Entry> catalog = new LinkedHashMap<>();
        new LocalModelCatalog().scan(root, false, CpmFolderDetector::isCpmModelFolder,
                "folder-1", "ext/folder-1/", Map.of(), catalog);

        assertEquals(2, catalog.size(), "Expected only the two CPM folders, not sidecar .bbmodel: " + catalog.keySet());
        assertTrue(catalog.containsKey("ext/folder-1/192-zoroark"));
        assertTrue(catalog.containsKey("ext/folder-1/12-rubik/'s cube"));
        assertEquals("Zoroark", catalog.get("ext/folder-1/192-zoroark").displayName);
        assertEquals("folder-1", catalog.get("ext/folder-1/192-zoroark").sourceFolderId);
        assertEquals("Rubik's Cube", catalog.get("ext/folder-1/12-rubik/'s cube").displayName);
    }

    @Test
    void rejectsOversizedModelJson() throws IOException {
        Path oversized = tempDir.resolve("huge");
        String padding = " ".repeat((int) CpmFolderDetector.MAX_MODEL_JSON_BYTES + 16);
        write(oversized.resolve("model.json"), "{\"modelId\":\"big\"}" + padding);
        assertFalse(CpmFolderDetector.isCpmModelFolder(oversized));
    }
}
