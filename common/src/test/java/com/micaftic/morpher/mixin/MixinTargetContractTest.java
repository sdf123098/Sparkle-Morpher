package com.micaftic.morpher.mixin;

import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.social.EntityPortraitWidget;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class MixinTargetContractTest {
    @Test
    void guiPreviewHandAndWorldMixinTargetsExistInMc26_4() {
        assertDoesNotThrow(() -> EntityPortraitWidget.class.getDeclaredMethod(
                "extractEntityInInventoryFollowsMouse",
                GuiGraphicsExtractor.class, int.class, int.class, int.class, int.class,
                float.class, float.class, Entity.class));
        assertDoesNotThrow(() -> EntityPortraitWidget.class.getDeclaredMethod(
                "extractEntityInInventoryFollowsMouse",
                GuiGraphicsExtractor.class, int.class, int.class, int.class, int.class,
                float.class, float.class, float.class, EntityRenderState.class));
        assertDoesNotThrow(() -> AvatarRenderer.class.getDeclaredMethod(
                "submitRightHand",
                PoseStack.class, SubmitNodeCollector.class, int.class, Identifier.class, boolean.class));
        assertDoesNotThrow(() -> AvatarRenderer.class.getDeclaredMethod(
                "submitLeftHand",
                PoseStack.class, SubmitNodeCollector.class, int.class, Identifier.class, boolean.class));
        assertDoesNotThrow(() -> LevelRenderer.class.getDeclaredMethod(
                "render",
                GraphicsResourceAllocator.class, boolean.class, CameraRenderState.class,
                GpuBufferSlice.class, boolean.class));
    }
}
