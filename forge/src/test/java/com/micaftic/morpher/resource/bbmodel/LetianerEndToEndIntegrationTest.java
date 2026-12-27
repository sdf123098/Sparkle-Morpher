package com.micaftic.morpher.resource.bbmodel;

import com.micaftic.morpher.client.model.core.CoreGeometryBaker;
import com.micaftic.morpher.client.model.core.CoreModelSource;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.ModelSourceKind;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 可选的真实 Figura ZIP 端到端集成测试；用 {@code -Dspm.letianer.fixture=<fixture 路径>} 启用。
 *
 * <p>宿主 legacy 的 {@code ZipModelSniffer} / {@code BBModelParser} / {@code BBToRawConverter}
 * 已随 A 链拆除删除（见 {@code docs/2026-12-02/PLAN_drop-legacy-bbmodel-chain.md}），
 * 因此这里改由内核唯一解析器（{@link CoreModelSource} → {@code SpmModelParser}）驱动：
 * 判型走 {@link CoreModelSource#classify}，几何走 {@link CoreGeometryBaker#projectGeometry}。
 * 断言口径与拆除前一致（骨数、面数），只是真相来源换了。</p>
 */
class LetianerEndToEndIntegrationTest {

    @Test
    void convertsConfiguredFiguraFixtureEndToEnd() throws IOException {
        String configured = System.getProperty("spm.letianer.fixture");
        assumeTrue(configured != null && !configured.isBlank(),
                "Set -Dspm.letianer.fixture to an authorized Figura ZIP fixture to run this integration test");

        Path zip = Path.of(configured).toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(zip), "Configured Figura ZIP fixture does not exist: " + zip);
        byte[] data = Files.readAllBytes(zip);
        String sourceName = zip.getFileName().toString();

        assertEquals(ModelSourceKind.FIGURA_AVATAR, CoreModelSource.classify(data, sourceName),
                "Core classifier must route the Figura avatar package to the Figura import path");

        try (CoreModelSource source = CoreModelSource.open(data, sourceName)) {
            ModelDocument document = source.document();
            assertNotNull(document, "Core import produced no main document");
            assertFalse(document.meshes().isEmpty(), "Figura avatar has no core meshes");

            RawYsmModel.RawGeometry geometry = CoreGeometryBaker.projectGeometry(document, "letianer");
            assertTrue(geometry.bones.size() >= 6,
                    "Expected at least six bones from the Figura avatar outliner, got " + geometry.bones.size());

            int totalFaces = 0;
            for (RawYsmModel.RawBone bone : geometry.bones) {
                if (bone.cubes == null) {
                    continue;
                }
                for (RawYsmModel.RawCube cube : bone.cubes) {
                    totalFaces += cube.faces.size();
                }
            }
            assertTrue(totalFaces >= 6000, "Expected at least 6000 converted faces, got " + totalFaces);

            boolean hasAnimations = source.animationLibrary() != null
                    || document.metadata().values().containsKey("animations");
            assertTrue(hasAnimations, "No Figura animations were compiled by the core import");
        }
    }
}
