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
import dev.spm.core.runtime.RemakeSession;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Per-entity native runtime controller for Gamepiaynmo CPM Remake models.
 *
 * <p>Executes {@code animation.js} through Core's sandboxed {@link RemakeSession}, combining
 * vanilla anchor rotations (with corrected Core X limb pivots from {@code RemakeAnchors}) and
 * authored spring physics/scripts without Bedrock/YSM fallback clips.</p>
 */
public final class CpmRemakePoseController extends HostControllerSlot<CustomPlayerEntity> {

    private static final long SESSION_BUDGET_BYTES = 16L << 20;

    private final CpmRuntimeTemplate template;
    private @Nullable RemakeSession session;
    private @Nullable ResourceBudget budget;
    private @Nullable BonePose lastPose;
    private long lastTick = -1L;
    private long sampleSeq;
    private String currentPose = "remake";
    private boolean failureLogged;

    public CpmRemakePoseController(CustomPlayerEntity entity, String name, CpmRuntimeTemplate template) {
        super(entity, name, 0.0f, (event, animatable) -> HostPlayState.Decision.STOP);
        this.template = template;
    }

    @Override
    public String getCurrentAnimation() {
        return "[cpm_remake] " + this.currentPose;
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
            RemakeSession active = ensureSession();
            ImportedVanillaPoseController.VanillaAnchorPose anchor =
                    ImportedVanillaPoseController.calculateAnchorPose(player, event);
            this.currentPose = anchor.name();
            Map<String, Double> inputs = collectInputs(player, event, partial, anchor);
            long sampleId = ++this.sampleSeq;
            BonePose pose = active.sample(tick, sampleId, inputs, new CancellationToken()).pose();
            this.lastTick = tick;
            this.lastPose = pose;
            this.template.applyPose(pose, scenePose);
        } catch (RuntimeException failure) {
            if (!this.failureLogged) {
                this.failureLogged = true;
                YesSteveModel.LOGGER.warn("[SM-CPM] Remake session evaluation failed for '{}': {}",
                        this.template.document().identity(), failure.toString());
            }
            if (this.lastPose != null) {
                this.template.applyPose(this.lastPose, scenePose);
            }
        }
    }

    private RemakeSession ensureSession() {
        if (this.session == null) {
            this.budget = new ResourceBudget(SESSION_BUDGET_BYTES);
            this.session = this.template.openRemakeSession(this.budget);
        }
        return this.session;
    }

    private static Map<String, Double> collectInputs(
            Player player,
            HostActionEvent<?> event,
            double partial,
            ImportedVanillaPoseController.VanillaAnchorPose anchor) {
        Map<String, Double> inputs = new HashMap<>(48);
        Vec3 delta = player.getDeltaMovement();
        boolean elytra = player.isFallFlying() || player.getPose() == Pose.FALL_FLYING;
        boolean sneaking = player.getPose() == Pose.CROUCHING || player.isShiftKeyDown();
        boolean mainEmpty = player.getMainHandItem().isEmpty();
        boolean offEmpty = player.getOffhandItem().isEmpty();
        boolean rightMain = player.getMainArm() == net.minecraft.world.entity.HumanoidArm.RIGHT;
        inputs.put("partial", partial);
        inputs.put("health", (double) player.getHealth());
        inputs.put("max_health", (double) player.getMaxHealth());
        inputs.put("limb_swing", (double) event.getLimbSwing());
        inputs.put("anim_speed", (double) MathClamp.clamp(event.getLimbSwingAmount(), 0.0f, 1.0f));
        inputs.put("anim_position", (double) event.getLimbSwing());
        inputs.put("head_yaw", (double) event.getModelData().netHeadYaw);
        inputs.put("head_pitch", (double) event.getModelData().headPitch);
        inputs.put("swing_progress", (double) InputStateKey.getAttackProgress(player, (float) partial));
        inputs.put("pos_x", player.getX());
        inputs.put("pos_y", player.getY());
        inputs.put("pos_z", player.getZ());
        inputs.put("motion_x", delta.x);
        inputs.put("motion_y", delta.y);
        inputs.put("motion_z", delta.z);
        inputs.put("is_on_ground", player.onGround() ? 1.0 : 0.0);
        inputs.put("is_sprinting", player.isSprinting() ? 1.0 : 0.0);
        inputs.put("is_first_person", event.isFirstPerson() ? 1.0 : 0.0);
        inputs.put("is_crouching", sneaking ? 1.0 : 0.0);
        inputs.put("is_sneaking", sneaking ? 1.0 : 0.0);
        inputs.put("is_riding", (event.getModelData().isSitting || player.isPassenger()) ? 1.0 : 0.0);
        inputs.put("is_hurt", player.hurtTime > 0 ? 1.0 : 0.0);
        inputs.put("is_wet", player.isInWaterOrRain() ? 1.0 : 0.0);
        inputs.put("is_in_water", player.isInWater() ? 1.0 : 0.0);
        inputs.put("is_climbing", player.onClimbable() ? 1.0 : 0.0);
        inputs.put("is_invisible", player.isInvisible() ? 1.0 : 0.0);
        inputs.put("pose_swimming", player.isSwimming() ? 1.0 : 0.0);
        inputs.put("pose_sleeping", player.isSleeping() ? 1.0 : 0.0);
        inputs.put("pose_fall_flying", elytra ? 1.0 : 0.0);
        inputs.put("pose_spin_attack", player.isAutoSpinAttack() ? 1.0 : 0.0);
        inputs.put("main_hand_empty", mainEmpty ? 1.0 : 0.0);
        inputs.put("off_hand_empty", offEmpty ? 1.0 : 0.0);
        inputs.put("right_hand_empty", (rightMain ? mainEmpty : offEmpty) ? 1.0 : 0.0);
        inputs.put("left_hand_empty", (rightMain ? offEmpty : mainEmpty) ? 1.0 : 0.0);
        anchor.putAnchorInputs(inputs);
        return inputs;
    }

    private void closeSession() {
        RemakeSession active = this.session;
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
        this.currentPose = "remake";
        this.failureLogged = false;
    }
}
