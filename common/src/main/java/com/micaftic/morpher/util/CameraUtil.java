package com.micaftic.morpher.util;

import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.entity.IPreviewAnimatable;
import com.micaftic.morpher.client.render.RenderContext;
import com.micaftic.morpher.client.renderer.ModelPreviewRenderer;
import com.micaftic.morpher.core.compat.oculus.OculusCompat;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

public final class CameraUtil {

    private CameraUtil() {
    }

    public static int getCameraType(HostAnimatable<?> animatable) {
        return getCameraType(animatable != null ? animatable.getEntity() : null);
    }

    public static int getCameraType(Entity entity) {
        if (entity != null
                && entity == Minecraft.getInstance().player
                && entity == Minecraft.getInstance().getCameraEntity()
                && hasCameraContext()) {
            return Minecraft.getInstance().options.getCameraType().ordinal();
        }
        return CameraType.THIRD_PERSON_FRONT.ordinal();
    }

    public static boolean isFirstPerson(HostAnimatable<? extends Entity> animatable) {
        return animatable.getEntity() == Minecraft.getInstance().player
                && animatable.getEntity() == Minecraft.getInstance().getCameraEntity()
                && hasCameraContext()
                && !OculusCompat.isPBRActive()
                && Minecraft.getInstance().options.getCameraType().isFirstPerson();
    }

    /**
     * Whether the pass currently being evaluated is the <em>in-world body</em> pass (plain world render or a
     * first-person body pass) rather than a HUD / GUI-preview / model-preview pass.
     *
     * <p>Head occlusion for the first-person camera is a world-only concern: the camera must not end up
     * inside the model's head while the body is drawn around it. But the very same {@code ModelScenePose}
     * instance is shared with the classic HUD paper doll and the GUI previews, which run <em>after</em> the
     * world in the same frame. A camera-derived {@code setHidden(true)} written during a world pass therefore
     * leaks into those consumers, and the doll loses its head — the symptom reported on macOS with the
     * experimental GPU renderer, where the HUD pass is evaluated in a context the old
     * {@code isAnyPreview()}/{@code isWorldRender()} bookkeeping does not recognise.</p>
     *
     * <p>Physics-domain based, so it does not depend on which of the several pass flags happened to be
     * populated on that platform: {@link RenderContext.PhysicsDomain#WORLD} and
     * {@link RenderContext.PhysicsDomain#FIRST_PERSON} are body passes; {@code PREVIEW} and
     * {@code EXTRA_PLAYER} are not.</p>
     */
    public static boolean isWorldBodyPassScope() {
        try {
            RenderContext.PhysicsDomain domain = RenderContext.physicsDomain();
            return domain == RenderContext.PhysicsDomain.WORLD
                    || domain == RenderContext.PhysicsDomain.FIRST_PERSON;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Whether the local player's head must be hidden <em>for this evaluation</em>: only a first-person
     * camera combined with an in-world body pass. HUD and preview passes must never hide the head.
     */
    public static boolean shouldOccludeHeadForCamera(HostAnimatable<? extends Entity> animatable) {
        return isWorldBodyPassScope() && isFirstPerson(animatable);
    }

    private static boolean hasCameraContext() {
        if (RenderContext.isAnyPreview() || RenderContext.isPaperDoll()) {
            return false;
        }
        return ModelPreviewRenderer.isWorldRender() || ModelPreviewRenderer.isFirstPerson();
    }

    public static boolean isThirdPersonModel(HostAnimatable<?> model) {
        return (model instanceof IPreviewAnimatable) || ModelPreviewRenderer.isPreview();
    }
}
