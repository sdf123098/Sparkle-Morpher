package com.micaftic.morpher.core.compat.slashblade;

import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.client.renderer.MultiBufferSource;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * SlashBlade custom Wavefront OBJ rendering stays with SlashBlade's own layer pipeline.
 * Kept as a safe cross-loader facade to preserve host renderer call sites.
 */
public final class SlashBladeRenderer {

    private SlashBladeRenderer() {
    }

    public static void renderOnEntity(LivingEntity entity, ModelScenePose model, PoseStack poseStack, MultiBufferSource bufferSource, int packedLight, ItemStack stack, float partialTick) {
    }

    public static void renderRightWaist(ModelScenePose model, PoseStack poseStack, MultiBufferSource bufferSource, int packedLight, ItemStack stack) {
    }
}
