package com.micaftic.morpher.client.event;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.api.FirstPersonArmContext;
import com.micaftic.morpher.api.SpmApiRegistry;
import com.micaftic.morpher.capability.PlayerCapability;
import com.micaftic.morpher.client.diagnostics.FirstPersonRenderDiagnostics;
import com.micaftic.morpher.client.diagnostics.FirstPersonRenderDiagnostics.Outcome;
import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.client.renderer.RendererManager;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.core.compat.punchy.PunchyCompat;
import com.micaftic.morpher.client.render.BuiltModel;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;

public class ReplacePlayerHandRenderEvent {

    private ReplacePlayerHandRenderEvent() {
    }

    public static boolean onRenderArm(Player player, HumanoidArm arm, PoseStack poseStack, SubmitNodeCollector collector, int packedLight) {
        if (!YesSteveModel.isAvailable()) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_MOD_UNAVAILABLE, null, null, null);
            return false;
        }
        if (ConfigPolicies.render().disableSelfModel()) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_SELF_MODEL_DISABLED, null, null, null);
            return false;
        }
        if (ConfigPolicies.render().disableSelfHands()) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_SELF_HANDS_DISABLED, null, null, null);
            return false;
        }
        // Punchy! (punchy-fpa) exists to animate exactly the vanilla first-person arm that this hook
        // replaces, and it has no API to hand that animation back. Taking the arm over would silently
        // delete its whole feature, so the external mod keeps the arm unless the pack owner explicitly
        // says the external first-person animation must be ignored (DisableExternalFirstPersonAnim).
        if (PunchyCompat.isLoaded() && !ConfigPolicies.render().disableExternalFirstPersonAnimation()) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_VETOED_BY_EVENT, "punchy", null, null);
            return false;
        }
        if (!(player instanceof LocalPlayer localPlayer)) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_NOT_LOCAL_PLAYER, null, null, null);
            return false;
        }
        PlayerCapability capability = PlayerCapability.get(localPlayer).orElse(null);
        if (capability == null) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_NO_CAPABILITY, null, null, null);
            return false;
        }
        // Third-party first-person animation mods take the arm through the public API instead of
        // cancelling SPM from a mixin; a claim means "leave the vanilla arm alone this frame".
        if (SpmApiRegistry.claimsArm(new FirstPersonArmContext(
                localPlayer, arm, capability.getModelId(),
                Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false), false))) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_VETOED_BY_EVENT, capability.getModelId(), "api-claim", null);
            return false;
        }        if (!capability.isModelActive()) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_MODEL_INACTIVE, capability.getModelId(), null, null);
            return false;
        }
        ModelAssembly assembly = capability.getModelAssembly();
        if (assembly == null) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_NO_ASSEMBLY, capability.getModelId(), null, null);
            return false;
        }
        if (assembly.isGltf()) {
            boolean rendered = renderHand(localPlayer, assembly, capability, arm, poseStack, collector, packedLight);
            if (rendered) {
                FirstPersonRenderDiagnostics.report(arm, Outcome.REPLACED_GLTF, capability.getModelId(), "gltf", null);
            }
            return rendered;
        }
        if (assembly.getAnimationBundle() == null) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_NO_ANIMATION_BUNDLE, capability.getModelId(), "spm", null);
            return false;
        }
        boolean armBoneExists = hasArmBone(arm, assembly.getAnimationBundle().getArmModel());
        if (!armBoneExists) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.SKIPPED_NO_ARM_BONE, capability.getModelId(), "spm", false);
            return false;
        }
        boolean rendered = renderHand(localPlayer, assembly, capability, arm, poseStack, collector, packedLight);
        if (rendered) {
            FirstPersonRenderDiagnostics.report(arm, Outcome.REPLACED, capability.getModelId(), "spm", true);
        }
        return rendered;
    }

    /**
     * Only cancels the vanilla arm when the custom arm was actually submitted; a failure here must
     * leave the vanilla arm visible rather than blanking the hand region.
     */
    private static boolean renderHand(LocalPlayer localPlayer, ModelAssembly assembly, PlayerCapability capability,
                                      HumanoidArm arm, PoseStack poseStack, SubmitNodeCollector collector, int packedLight) {
        try {
            return RendererManager.getHandRenderer().renderHandItem(localPlayer, assembly, capability, arm,
                    poseStack, collector, packedLight,
                    Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
        } catch (Exception e) {
            YesSteveModel.LOGGER.warn("Failed to render custom hand model for arm {}, falling back to vanilla", arm, e);
            FirstPersonRenderDiagnostics.report(arm, Outcome.FAILED_EXCEPTION, capability.getModelId(),
                    assembly.isGltf() ? "gltf" : "spm", null);
            return false;
        }
    }

    private static boolean hasArmBone(HumanoidArm humanoidArm, BuiltModel meshData) {
        if (humanoidArm == HumanoidArm.LEFT) {
            return meshData.hasCustomLeftHand;
        }
        return meshData.hasCustomRightHand;
    }
}
