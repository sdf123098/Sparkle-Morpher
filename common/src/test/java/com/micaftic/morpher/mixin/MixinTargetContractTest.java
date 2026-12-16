package com.micaftic.morpher.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.social.EntityPortraitWidget;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class MixinTargetContractTest {
    @Test
    void guiPreviewAndHandMixinTargetsExistInMc26_4() {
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
    }
}
