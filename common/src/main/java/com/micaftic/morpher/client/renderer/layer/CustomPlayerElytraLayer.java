package com.micaftic.morpher.client.renderer.layer;

import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.core.compat.cosmeticarmorreworked.CosmeticArmorHelper;
import com.micaftic.morpher.client.renderer.SpmLayerRenderer;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.client.renderer.SpmRenderMath;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.model.ElytraModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemStack;

public class CustomPlayerElytraLayer extends SpmLayerRenderer<CustomPlayerEntity> {

    private static final ResourceLocation WINGS_LOCATION = com.micaftic.morpher.core.api.resource.ResourceApi.nativeId("minecraft", "textures/entity/elytra.png");

    private final ElytraModel<LivingEntity> elytraModel;

    public CustomPlayerElytraLayer(EntityRendererProvider.Context context) {
        this.elytraModel = new ElytraModel<>(context.getModelSet().bakeLayer(ModelLayers.ELYTRA));
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource bufferSource, int packedLightIn, CustomPlayerEntity entityLivingBaseIn, float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
        LivingEntity entity = entityLivingBaseIn.getEntity();
        ItemStack stack = CosmeticArmorHelper.getElytraItem(entity);
        ModelScenePose animatedGeoModel = entityLivingBaseIn.getCurrentModel();
        boolean hasLocator = animatedGeoModel != null && !animatedGeoModel.elytraBones().isEmpty();
        if (!stack.isEmpty() && animatedGeoModel != null && (hasLocator || isImportedPlayerModel(entityLivingBaseIn))) {
            ResourceLocation cloakTextureLocation = WINGS_LOCATION;
            if (entity instanceof AbstractClientPlayer abstractClientPlayer) {
                if (abstractClientPlayer.isElytraLoaded() && abstractClientPlayer.getElytraTextureLocation() != null) {
                    cloakTextureLocation = abstractClientPlayer.getElytraTextureLocation();
                } else if (abstractClientPlayer.isCapeLoaded() && abstractClientPlayer.getCloakTextureLocation() != null && abstractClientPlayer.isModelPartShown(PlayerModelPart.CAPE)) {
                    cloakTextureLocation = abstractClientPlayer.getCloakTextureLocation();
                }
            }
            poseStack.pushPose();
            if (hasLocator) {
                renderElytra(poseStack, animatedGeoModel);
            } else {
                poseStack.translate(0.0d, 0.0d, 0.125d);
            }
            poseStack.translate(0.0d, 1.5d, 0.0d);
            poseStack.mulPose(Axis.ZP.rotationDegrees(180.0f));
            poseStack.scale(2.0f, 2.0f, 2.0f);
            this.elytraModel.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
            this.elytraModel.renderToBuffer(poseStack, ItemRenderer.getArmorFoilBuffer(bufferSource, RenderType.armorCutoutNoCull(cloakTextureLocation), false, stack.hasFoil()), packedLightIn, OverlayTexture.NO_OVERLAY, 1.0f, 1.0f, 1.0f, 1.0f);
            poseStack.popPose();
        }
    }

    public void renderElytra(PoseStack poseStack, ModelScenePose model) {
        SpmRenderMath.prepMatrixForLocator(poseStack, model.elytraBones());
    }

    private static boolean isImportedPlayerModel(CustomPlayerEntity customPlayer) {
        return customPlayer != null
                && customPlayer.getModelAssembly() != null
                && customPlayer.getModelAssembly().getAnimationBundle().isImportedPlayerModel();
    }
}
