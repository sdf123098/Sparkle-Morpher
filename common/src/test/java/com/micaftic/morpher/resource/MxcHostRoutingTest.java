package com.micaftic.morpher.resource;

import com.micaftic.morpher.client.model.core.CoreModelImporter;
import com.micaftic.morpher.client.model.core.CoreModelSource;
import com.micaftic.morpher.core.importing.ImportSource;
import com.micaftic.morpher.core.model.catalog.LocalModelScanner;
import dev.spm.core.api.ModelSourceKind;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MxcHostRoutingTest {
    @Test void localMxcUsesCoreAndPreservesInnerSuffix() {
        String name = "avatar.ysm.MXC";
        assertEquals(LocalModelScanner.Kind.MXC, LocalModelScanner.kindFromFileName(name));
        assertEquals(".mxc", LocalModelScanner.extensionFor(LocalModelScanner.Kind.MXC));
        assertEquals("avatar.ysm", LocalModelScanner.stripImportExtension(name));
        assertEquals(MemoryModelParser.Kind.MXC, MemoryModelParser.detectKind(name));
        assertEquals(ImportSource.Format.MXC, ImportSource.pickedBytes(name).format());
        assertEquals(ModelSourceKind.YSM_V3_CONTAINER, CoreModelSource.classify(new byte[0], name));
        assertEquals(CoreModelSource.HostRoute.KERNEL_AS_IS, CoreModelSource.route(new byte[0], name));
        assertThrows(java.io.IOException.class, () -> CoreModelSource.open(new byte[]{1,2,3}, name));

        // Cloud MXC acceptance check
        var ref = new com.micaftic.morpher.cloud.client.CloudAssetRef("asset-1", 1L, "0".repeat(64));
        var summary = new com.micaftic.morpher.cloud.client.CloudAssetSummary(
                ref, "demo", "mxc", 100L, "private");
        assertEquals("demo.mxc", com.micaftic.morpher.cloud.client.CloudAssetImportName.fileName(summary));
        var selection = new com.micaftic.morpher.cloud.client.CloudPlayerSelection(
                "inst-1", "0".repeat(64), ref, "mxc", "default");
        assertEquals("player-model.mxc", selection.importFileName());
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "SPM_MXC_CORPUS", matches = ".+")
    void publicBuildDegradesMxcBytecodeWithoutCrashing() throws Exception {
        try (var files = java.nio.file.Files.list(java.nio.file.Path.of(System.getenv("SPM_MXC_CORPUS")))) {
            var exports = files.filter(p -> p.toString().endsWith(".mxc")).sorted().toList();
            assertEquals(5, exports.size());
            for (var path : exports) {
                byte[] bytes = java.nio.file.Files.readAllBytes(path);
                var assembly = CoreModelImporter.assemble(bytes, path.getFileName().toString(), null);
                assertNotNull(assembly.raw());
                assertNotNull(assembly.document());
                assertTrue(assembly.document().skeleton().boneCount() > 0);
                assertFalse(assembly.document().materials().isEmpty());
                assertFalse(assembly.raw().mainEntity.animationFiles.isEmpty());
                assertFalse(assembly.raw().mainEntity.animationControllerFiles.isEmpty());
                assertTrue(assembly.diagnostics().stream().anyMatch(d -> d.contains("Semaweave decoder unavailable")),
                        "Public build without optional decoder must surface explicit diagnostic for " + path.getFileName());
            }
        }
    }
}
