package com.micaftic.morpher.core.gpu.blaze3d;

import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.core.gpu.OpenGlGpuRenderBackend;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Blaze3DRenderOptInTest {

    private static final String BLAZE3D_PROPERTY = "sm.1211.blaze3d";

    @AfterEach
    void resetOverrides() {
        ConfigPolicies.setExperimentalBlaze3DRendererOverride(null);
        System.clearProperty(BLAZE3D_PROPERTY);
    }

    @Test
    void rawGlRemainsDefaultWhenOptInFlagIsUnset() {
        ConfigPolicies.setExperimentalBlaze3DRendererOverride(null);
        System.clearProperty(BLAZE3D_PROPERTY);
        assertFalse(ConfigPolicies.isExperimentalBlaze3DRenderer());
        assertEquals("rawgl", OpenGlGpuRenderBackend.activeMode());
    }

    @Test
    void optInPropertyAndOverrideSelectBlaze3dOpenGlAndHeadlessReturnsFalse() {
        System.setProperty(BLAZE3D_PROPERTY, "true");
        assertTrue(ConfigPolicies.isExperimentalBlaze3DRenderer());
        assertEquals("blaze3d-opengl", OpenGlGpuRenderBackend.activeMode());

        System.clearProperty(BLAZE3D_PROPERTY);
        ConfigPolicies.setExperimentalBlaze3DRendererOverride(Boolean.TRUE);
        assertTrue(ConfigPolicies.isExperimentalBlaze3DRenderer());
        assertEquals("blaze3d-opengl", OpenGlGpuRenderBackend.activeMode());

        assertFalse(Blaze3DOpenGlRenderBackend.INSTANCE.tryRender(null));
    }
}
