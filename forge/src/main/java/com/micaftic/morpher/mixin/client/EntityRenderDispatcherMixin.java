package com.micaftic.morpher.mixin.client;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.event.ReplacePlayerRenderEvent;
import com.micaftic.morpher.client.renderer.CustomFishingHookRenderer;
import com.micaftic.morpher.client.renderer.CustomProjectileRenderer;
import com.micaftic.morpher.client.renderer.CustomVehicleRenderer;
import com.micaftic.morpher.client.renderer.MaidEntityRenderer;
import com.micaftic.morpher.client.renderer.ModelPreviewRenderer;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin({EntityRenderDispatcher.class})
public class EntityRenderDispatcherMixin {
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(method = {"render"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;render(Lnet/minecraft/world/entity/Entity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private void render(EntityRenderer renderer, Entity entity, float entityYaw, float partialTicks, PoseStack poseStack, MultiBufferSource multiBufferSource, int packedLight) {
        if (YesSteveModel.isAvailable()) {
            if (entity instanceof Projectile projectile) {
                if (!ConfigPolicies.render().disableProjectileModel()) {
                    boolean show = projectile instanceof FishingHook fishingHook
                            ? CustomFishingHookRenderer.tryRenderCustomHook(fishingHook, entityYaw, partialTicks, poseStack, multiBufferSource, packedLight)
                            : CustomProjectileRenderer.renderProjectile(projectile, entityYaw, partialTicks, poseStack, multiBufferSource, packedLight);
                    if (!show) {
                        return;
                    }
                }
            } else if (entity instanceof Player player) {
                if (ReplacePlayerRenderEvent.onRenderPlayerPre(player, entityYaw, partialTicks, poseStack, multiBufferSource, packedLight)) {
                    return;
                }
            } else {
                if (!MaidEntityRenderer.tryRender(entity, entityYaw, partialTicks, poseStack, multiBufferSource, packedLight)) {
                    return;
                }
                if (!ConfigPolicies.render().disableVehicleModel()) {
                    ModelPreviewRenderer.renderVehicleModel(entity, poseStack, partialTicks);
                    if (!CustomVehicleRenderer.renderVehicle(entity, entityYaw, partialTicks, poseStack, multiBufferSource, packedLight)) {
                        return;
                    }
                }
            }
        }
        renderer.render(entity, entityYaw, partialTicks, poseStack, multiBufferSource, packedLight);
    }
}
