package com.micaftic.morpher.client.animation.controller;

import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.model.ModelResourceBundle;
import com.micaftic.morpher.client.model.PlayerModelBundle;
import com.micaftic.morpher.client.model.core.CpmRuntimeTemplate;

import java.util.function.Consumer;

/**
 * Dedicated action controller provider for Gamepiaynmo CPM Legacy &amp; Remake models.
 *
 * <p>Installs the native {@link CpmLegacyPoseController} ({@code LegacySession}) or
 * {@link CpmRemakePoseController} ({@code RemakeSession}) instead of routing CPM models through
 * Bedrock/YSM clip stacks or {@code BuiltinBbmodelActionPreset}.</p>
 */
public final class CpmActionProvider implements PlayerActionProvider {

    public static final String CPM_LEGACY_CONTROLLER_KEY = "player.cpm_legacy";
    public static final String CPM_REMAKE_CONTROLLER_KEY = "player.cpm_remake";

    @Override
    public Consumer<CustomPlayerEntity> buildControllers(PlayerModelBundle modelBundle, ModelResourceBundle resourceBundle) {
        CpmRuntimeTemplate template = modelBundle.getCpmRuntimeTemplate();
        if (template == null) {
            // Safe fallback only if a bundle was somehow constructed without its template.
            return entity -> entity.addAnimationController(new ImportedVanillaPoseController(
                    entity, UnifiedPlayerActionController.VANILLA_POSE_CONTROLLER_KEY, false));
        }
        if (template.series() == CpmRuntimeTemplate.Series.LEGACY) {
            return entity -> entity.addAnimationController(
                    new CpmLegacyPoseController(entity, CPM_LEGACY_CONTROLLER_KEY, template));
        }
        return entity -> entity.addAnimationController(
                new CpmRemakePoseController(entity, CPM_REMAKE_CONTROLLER_KEY, template));
    }
}
