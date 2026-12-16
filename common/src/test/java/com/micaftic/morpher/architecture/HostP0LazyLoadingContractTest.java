package com.micaftic.morpher.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Guards the host-only lazy-loading floor while the fuller PREVIEW lifecycle lands separately. */
class HostP0LazyLoadingContractTest {
    @Test
    void cardArtworkAndPlaceholderOnlyReadResidentAssemblies() throws IOException {
        String screen = RepoSourceLookup.readSource("com/micaftic/morpher/client/gui/ModernPlayerModelScreen.java");
        assertTrue(screen.contains("private ModelCardArtwork modelCardArtwork(String modelId){\n        var assembly=controller.residentAssemblyOrNull(modelId);"));
        assertTrue(screen.contains("ModelAssembly assembly=this.controller.residentAssemblyOrNull(modelId);"));
        assertTrue(screen.contains("ModelAssembly assembly=this.controller.residentAssemblyOrNull(STATE.selectedModelId);"));
    }

    @Test
    void cloudGridNeverStartsModelPreviewFromRenderLoop() throws IOException {
        String screen = RepoSourceLookup.readSource("com/micaftic/morpher/client/gui/ModernPlayerModelScreen.java");
        int cloudGrid = screen.indexOf("private void renderCloudGrid(");
        int cloudCard = screen.indexOf("private void renderCloudCard(");
        assertTrue(cloudGrid > 0 && cloudCard > cloudGrid);
        assertFalse(screen.substring(cloudGrid, cloudCard).contains("requestCloudPreviews("));
        assertTrue(screen.substring(cloudGrid, cloudCard).contains("CloudThumbnailService.request("));
    }

    @Test
    void bothLoadersExposeNonLoadingResidentRead() throws IOException {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isRegularFile(root.resolve(
                "neoforge/src/main/java/com/micaftic/morpher/client/ClientModelManager.java"))) {
            root = root.getParent();
        }
        if (root == null) {
            throw new IOException("repository root not found from test working directory");
        }
        for (String loader : new String[]{"fabric", "neoforge"}) {
            String manager = Files.readString(root.resolve(Path.of(loader,
                    "src/main/java/com/micaftic/morpher/client/ClientModelManager.java")));
            assertTrue(manager.contains("public static @Nullable ModelAssembly residentAssemblyOrNull(String id)"));
            int start = manager.indexOf("public static @Nullable ModelAssembly residentAssemblyOrNull");
            String method = manager.substring(start, manager.indexOf("\n    }", start));
            assertFalse(method.contains("scheduleCachedModelReload"));
            assertFalse(method.contains("touchModel"));
            assertTrue(method.contains("runtimeResident()"));
        }
    }
}
