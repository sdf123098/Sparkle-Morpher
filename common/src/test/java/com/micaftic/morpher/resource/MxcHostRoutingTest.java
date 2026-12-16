package com.micaftic.morpher.resource;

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
    }
}
