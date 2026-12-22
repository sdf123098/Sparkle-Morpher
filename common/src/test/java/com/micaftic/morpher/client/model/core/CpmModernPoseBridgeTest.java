package com.micaftic.morpher.client.model.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.spm.core.api.BonePose;
import dev.spm.core.runtime.ModernSession;
import dev.spm.core.scene.EulerConventions;
import org.junit.jupiter.api.Test;

final class CpmModernPoseBridgeTest {
    private static BonePose twoBonePose() {
        float[] rotation = {0.5f, 0.0f, 0.0f, 0.5f, 0.25f, -0.125f};
        float[] translation = {-1.0f / 16.0f, 2.0f / 16.0f, -3.0f / 16.0f, 0.0f, 1.0f / 16.0f, -2.0f / 16.0f};
        float[] scale = {1.25f, 0.5f, 2.0f, 1.0f, 0.75f, 1.5f};
        boolean[] ownHidden = {false, true};
        boolean[] childrenHidden = {true, false};
        int[] glow = {0, 255};
        int[] colors = {0x80336699, 0xffffffff};
        return new BonePose(rotation, translation, scale, ownHidden, childrenHidden, glow, colors);
    }

    @Test void scenePoseVectorsKeepCoreRadiansBlocksAndScalesUntouched() {
        var pose = twoBonePose();
        var vectors = CpmModernPoseBridge.toScenePoseVectors(pose);
        assertArrayEquals(pose.rotations(), vectors.rotations());
        assertArrayEquals(pose.translations(), vectors.translations());
        assertArrayEquals(pose.scales(), vectors.scales());
        assertEquals(0.5f, vectors.rotations()[0]);
        assertEquals(-1.0f / 16.0f, vectors.translations()[0]);
        assertEquals(0.0f, vectors.translations()[3]);
        assertEquals(-3.0f / 16.0f, vectors.translations()[2]);
        // A fresh frame wrapper goes through the same raw-vector bridge.
        var fromFrame = CpmModernPoseBridge.toScenePoseVectors(new ModernSession.Frame(pose));
        assertArrayEquals(pose.translations(), fromFrame.translations());

        // Accessors return defensive copies; mutating them or the Core-cloned vectors changes nothing.
        float[] rotation = vectors.rotations();
        float[] translation = vectors.translations();
        float[] scale = vectors.scales();
        rotation[0] = 99f;
        translation[0] = 99f;
        scale[0] = 99f;
        assertEquals(0.5f, vectors.rotations()[0]);
        assertEquals(-1.0f / 16.0f, vectors.translations()[0]);
        assertEquals(1.25f, vectors.scales()[0]);
    }

    @Test void hostAuthorVectorsConvertDegreesAndPixelsForLegacyClipAdapter() {
        var pose = twoBonePose();
        var author = CpmModernPoseBridge.toHostAuthorVectors(new ModernSession.Frame(pose));

        // Single-axis X matches (-deg x, -deg y, +deg z); the actual adapter uses the Euler
        // decomposition helper, which also handles the mixed-axis second bone.
        assertEquals((float) -Math.toDegrees(0.5), author.rotationsDegrees()[0], 1.0e-4f);
        assertEquals(0.0f, author.rotationsDegrees()[1], 0.0f);
        assertEquals(0.0f, author.rotationsDegrees()[2], 0.0f);
        float[] expectedMixed = EulerConventions.toHostStorageDegrees(
                (float) Math.toDegrees(0.5f),
                (float) Math.toDegrees(0.25f),
                (float) Math.toDegrees(-0.125f));
        for (int axis = 0; axis < 3; axis++) {
            assertEquals(expectedMixed[axis], author.rotationsDegrees()[3 + axis], 0.0f);
        }

        // Core X=-1/16 block -> legacy author X=+1 pixel, Y/Z keep sign and scale by 16.
        assertEquals(1.0f, author.translationsPixels()[0], 0.0f);
        assertEquals(2.0f, author.translationsPixels()[1], 0.0f);
        assertEquals(-3.0f, author.translationsPixels()[2], 0.0f);
        assertEquals(0.0f, author.translationsPixels()[3], 0.0f);
        assertEquals(1.0f, author.translationsPixels()[4], 0.0f);
        assertEquals(-2.0f, author.translationsPixels()[5], 0.0f);
        assertArrayEquals(pose.scales(), author.scales());

        // Author output and ScenePose output are deliberately distinct.
        var scene = CpmModernPoseBridge.toScenePoseVectors(pose);
        assertEquals(0.5f, scene.rotations()[0]);
        assertEquals(-1.0f / 16.0f, scene.translations()[0]);
        assertEquals(1.0f, author.translationsPixels()[0], 0.0f);
        assertEquals(-author.translationsPixels()[0], scene.translations()[0] * 16.0f, 0.0f);

        float[] mutationTarget = author.rotationsDegrees();
        mutationTarget[0] = 123f;
        assertEquals((float) -Math.toDegrees(0.5), author.rotationsDegrees()[0], 1.0e-4f);
    }

    @Test void tintAndGlowReadersDecodeCorePackedConvention() {
        var pose = twoBonePose();
        assertEquals(0x80336699, CpmModernPoseBridge.tintRgba(pose, 0));
        // 0xAABBGGRR little-endian memory: red 0x99, green 0x66, blue 0x33, alpha 0x80.
        assertArrayEquals(new float[]{0x99 / 255.0f, 0x66 / 255.0f, 0x33 / 255.0f, 0x80 / 255.0f},
                CpmModernPoseBridge.tintRgbaFloat(pose, 0), 1.0e-7f);
        assertArrayEquals(new float[]{0x99 / 255.0f, 0x66 / 255.0f, 0x33 / 255.0f},
                CpmModernPoseBridge.tintRgbFloat(pose, 0), 1.0e-7f);
        assertArrayEquals(new float[]{1f, 1f, 1f, 1f},
                CpmModernPoseBridge.tintRgbaFloat(pose, 1), 0.0f);
        assertFalse(CpmModernPoseBridge.tintHidesOwnBone(pose, 0));
        assertFalse(CpmModernPoseBridge.tintHidesOwnBone(pose, 1));
        var invisibleTint = new BonePose(new float[3], new float[3], new float[]{1, 1, 1},
                new boolean[]{false}, new boolean[]{false}, new int[]{255}, new int[]{0x00ffffff});
        assertTrue(CpmModernPoseBridge.tintHidesOwnBone(invisibleTint, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> CpmModernPoseBridge.tintRgba(pose, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> CpmModernPoseBridge.tintRgba(pose, -1));

        assertEquals(0, CpmModernPoseBridge.glowLevel(pose, 0));
        assertEquals(255, CpmModernPoseBridge.glowLevel(pose, 1));
        assertFalse(CpmModernPoseBridge.glowFollowsHostLight(pose, 0));
        assertTrue(CpmModernPoseBridge.glowFollowsHostLight(pose, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> CpmModernPoseBridge.glowLevel(pose, 2));
    }

    @Test void glowSlotMappingMatchesModelScenePoseEncoding() {
        assertEquals(1.0f, CpmModernPoseBridge.sceneAbsPivotGlowSlot(0, false));
        assertEquals(1.0f, CpmModernPoseBridge.sceneAbsPivotGlowSlot(0, true));
        assertEquals(6.0f, CpmModernPoseBridge.sceneAbsPivotGlowSlot(5, true));
        assertEquals(0.0f, CpmModernPoseBridge.sceneAbsPivotGlowSlot(15, true));
        assertEquals(16.0f, CpmModernPoseBridge.sceneAbsPivotGlowSlot(15, false));
        assertEquals(0.0f, CpmModernPoseBridge.sceneAbsPivotGlowSlot(255, false));
        assertEquals(-1.0f, CpmModernPoseBridge.sceneAbsPivotGlowSlot(255, true));
        assertThrows(IllegalArgumentException.class, () -> CpmModernPoseBridge.sceneAbsPivotGlowSlot(16, false));
    }
}
