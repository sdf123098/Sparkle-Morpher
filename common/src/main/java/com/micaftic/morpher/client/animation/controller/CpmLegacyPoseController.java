package com.micaftic.morpher.client.animation.controller;

import com.micaftic.morpher.util.MathClamp;
import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostControllerSlot;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.input.InputStateKey;
import com.micaftic.morpher.client.model.core.CpmRuntimeTemplate;
import com.micaftic.morpher.client.render.ModelScenePose;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.CancellationToken;
import dev.spm.core.api.ResourceBudget;
import dev.spm.core.format.cpm.LegacySession;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Per-entity native runtime controller for Gamepiaynmo CPM Legacy models.
 *
 * <p>Drives bone transforms, expressions, {@code tickVars}, rotational physics springs, and
 * conditional visibility directly through Core's {@link LegacySession} using vanilla anchor
 * rotations in Core radians—never through Bedrock/YSM fallback clips.</p>
 */
public final class CpmLegacyPoseController extends HostControllerSlot<CustomPlayerEntity> {

    private static final long SESSION_BUDGET_BYTES = 16L << 20;

    private final CpmRuntimeTemplate template;
    private @Nullable LegacySession session;
    private @Nullable ResourceBudget budget;
    private @Nullable BonePose lastPose;
    private long lastTick = -1L;
    private String currentPose = "legacy";
    private boolean failureLogged;

    public CpmLegacyPoseController(CustomPlayerEntity entity, String name, CpmRuntimeTemplate template) {
        super(entity, name, 0.0f, (event, animatable) -> HostPlayState.Decision.STOP);
        this.template = template;
    }

    @Override
    public String getCurrentAnimation() {
        return "[cpm_legacy] " + this.currentPose;
    }

    @Override
    public void applyProceduralPose(HostActionEvent<CustomPlayerEntity> event, ModelScenePose scenePose) {
        Player player = event.getAnimatable().getEntity();
        if (player == null) {
            return;
        }
        double rawTick = event.getCurrentTick();
        if (!Double.isFinite(rawTick) || rawTick < 0.0) {
            rawTick = 0.0;
        }
        long tick = (long) Math.floor(rawTick);
        float eventPartial = event.getPartialTick();
        double partial = Float.isFinite(eventPartial)
                ? MathClamp.clamp(eventPartial, 0.0f, 1.0f)
                : MathClamp.clamp(rawTick - tick, 0.0, 1.0);
        if (this.lastTick >= 0L && tick < this.lastTick) {
            closeSession();
        }
        try {
            LegacySession active = ensureSession();
            ImportedVanillaPoseController.VanillaAnchorPose anchor =
                    ImportedVanillaPoseController.calculateAnchorPose(player, event);
            this.currentPose = anchor.name();
            Map<String, Double> inputs = collectInputs(player, event, tick, partial, anchor);
            BonePose pose = active.sample(tick, partial, inputs, new CancellationToken());
            this.lastTick = tick;
            this.lastPose = pose;
            this.template.applyPose(pose, scenePose);
        } catch (RuntimeException failure) {
            if (!this.failureLogged) {
                this.failureLogged = true;
                YesSteveModel.LOGGER.warn("[SM-CPM] Legacy session evaluation failed for '{}': {}",
                        this.template.document().identity(), failure.toString());
            }
            if (this.lastPose != null) {
                this.template.applyPose(this.lastPose, scenePose);
            }
        }
    }

    private LegacySession ensureSession() {
        if (this.session == null) {
            this.budget = new ResourceBudget(SESSION_BUDGET_BYTES);
            this.session = this.template.openLegacySession(this.budget);
        }
        return this.session;
    }

    private static Map<String, Double> collectInputs(
            Player player,
            HostActionEvent<?> event,
            long tick,
            double partial,
            ImportedVanillaPoseController.VanillaAnchorPose anchor) {
        Map<String, Double> inputs = new HashMap<>(48);
        Vec3 delta = player.getDeltaMovement();
        boolean elytra = player.isFallFlying() || player.getPose() == Pose.FALL_FLYING;
        boolean sneaking = player.getPose() == Pose.CROUCHING || player.isShiftKeyDown();
        boolean onGround = player.onGround();
        boolean inWater = player.isInWater();
        boolean moving = Math.abs(event.getLimbSwingAmount()) > 0.05f
                || (delta.x * delta.x + delta.z * delta.z) > 1.0e-5;
        inputs.put("age", tick + partial);
        inputs.put("partial", partial);
        inputs.put("time", (tick + partial) / 20.0);
        inputs.put("health", (double) player.getHealth());
        inputs.put("max_health", (double) player.getMaxHealth());
        inputs.put("food_level", (double) player.getFoodData().getFoodLevel());
        inputs.put("limb_swing", (double) event.getLimbSwing());
        inputs.put("limb_speed", (double) MathClamp.clamp(event.getLimbSwingAmount(), 0.0f, 1.0f));
        inputs.put("head_yaw", (double) event.getModelData().netHeadYaw);
        inputs.put("head_pitch", (double) event.getModelData().headPitch);
        inputs.put("swing_progress", (double) InputStateKey.getAttackProgress(player, (float) partial));
        inputs.put("pos_x", player.getX());
        inputs.put("pos_y", player.getY());
        inputs.put("pos_z", player.getZ());
        inputs.put("speed_x", delta.x);
        inputs.put("speed_y", delta.y);
        inputs.put("speed_z", delta.z);
        inputs.put("is_first_person", event.isFirstPerson() ? 1.0 : 0.0);
        inputs.put("is_sneaking", sneaking ? 1.0 : 0.0);
        inputs.put("is_crouching", sneaking ? 1.0 : 0.0);
        inputs.put("is_sprinting", player.isSprinting() ? 1.0 : 0.0);
        inputs.put("is_riding", (event.getModelData().isSitting || player.isPassenger()) ? 1.0 : 0.0);
        inputs.put("is_on_ground", onGround ? 1.0 : 0.0);
        inputs.put("is_in_water", inWater ? 1.0 : 0.0);
        inputs.put("is_swimming", player.isSwimming() ? 1.0 : 0.0);
        inputs.put("is_flying", (player.getAbilities().flying || elytra) ? 1.0 : 0.0);
        inputs.put("is_elytra_flying", elytra ? 1.0 : 0.0);
        inputs.put("is_sleeping", player.isSleeping() ? 1.0 : 0.0);
        inputs.put("is_hurt", player.hurtTime > 0 ? 1.0 : 0.0);
        inputs.put("is_wet", player.isInWaterOrRain() ? 1.0 : 0.0);
        inputs.put("is_climbing", player.onClimbable() ? 1.0 : 0.0);
        inputs.put("is_alive", player.isAlive() ? 1.0 : 0.0);
        inputs.put("is_moving", moving ? 1.0 : 0.0);
        inputs.put("is_not_in_air", (onGround || inWater) ? 1.0 : 0.0);
        inputs.put("is_invisible", player.isInvisible() ? 1.0 : 0.0);
        inputs.put("is_burning", player.isOnFire() ? 1.0 : 0.0);
        anchor.putAnchorInputs(inputs);
        return inputs;
    }

    private void closeSession() {
        LegacySession active = this.session;
        this.session = null;
        this.budget = null;
        this.lastPose = null;
        this.lastTick = -1L;
        if (active != null) {
            try {
                active.close();
            } catch (RuntimeException ignored) {
            }
        }
    }

    @Override
    public void reset() {
        super.reset();
        closeSession();
        this.currentPose = "legacy";
        this.failureLogged = false;
    }
}
