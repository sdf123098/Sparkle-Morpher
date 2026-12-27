package com.micaftic.morpher.client.animation.controller;

import com.micaftic.morpher.util.MathClamp;
import com.micaftic.morpher.client.animation.condition.InnerClassify;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostControllerSlot;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.input.InputStateKey;
import com.micaftic.morpher.client.render.BoneIds;
import com.micaftic.morpher.client.render.ModelBoneView;
import com.micaftic.morpher.client.render.ModelScenePose;
import dev.spm.core.api.skeleton.BoneAliasTable;
import dev.spm.core.api.skeleton.BoneNode;
import dev.spm.core.api.skeleton.BoneSemantic;
import dev.spm.core.api.skeleton.SkeletonBinding;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.List;

public class ImportedVanillaPoseController extends HostControllerSlot<CustomPlayerEntity> {

    private static final float GENERIC_SWING_X = 0.85f;
    private static final float GENERIC_SWING_Y = 0.25f;
    private static final float GENERIC_SWING_Z = 0.15f;
    private static final float GENERIC_SWING_RECOVERY_X = 0.20f;

    // ==================== 矛（原版 *_spear）姿态参数 ====================
    // 仅 bbmodel / figura（VANILLA_HUMANOID）会走本控制器；YSM 与 YSM zip 不经过这里。
    // 单位：弧度。手臂约定 X=0 垂下、+π/2 前平举、+π 竖直朝上；右臂 +Z 外张、-Y 内摆。
    // 为通用性只用 LeftArm/RightArm 两根主臂骨（无小臂/上臂细分骨的模型也适用）。
    // 以下为起始估算值，需进游戏按观感校准。
    // 空闲手持：持矛手自然持握（与普通武器一致、不上抬）
    private static final float SPEAR_HOLD_ARM_X = -0.25f;
    private static final float SPEAR_HOLD_ARM_Z = 0.08f;
    // 冲锋/使用：手臂维持自然持握、不上抬，仅上身略前倾（矛尖平→竖→垂由物品挂点变换负责）
    private static final float SPEAR_USE_BODY_X = 0.12f;
    // 戳刺：在自然持握基础上做小幅前刺（不整臂上抬）+ 上身前倾
    private static final float SPEAR_THRUST_ARM_X = 0.70f;
    private static final float SPEAR_THRUST_BODY_X = 0.15f;

    private final PartTransformProvider head = new PartTransformProvider(BoneSemantic.HEAD);
    private final PartTransformProvider body = new PartTransformProvider(BoneSemantic.BODY);
    private final PartTransformProvider leftArm = new PartTransformProvider(BoneSemantic.LEFT_UPPER_ARM);
    private final PartTransformProvider rightArm = new PartTransformProvider(BoneSemantic.RIGHT_UPPER_ARM);
    private final PartTransformProvider leftForeArm = new PartTransformProvider(BoneSemantic.LEFT_FOREARM);
    private final PartTransformProvider rightForeArm = new PartTransformProvider(BoneSemantic.RIGHT_FOREARM);
    private final PartTransformProvider leftHand = new PartTransformProvider(BoneSemantic.LEFT_HAND);
    private final PartTransformProvider rightHand = new PartTransformProvider(BoneSemantic.RIGHT_HAND);
    private final PartTransformProvider leftLeg = new PartTransformProvider(BoneSemantic.LEFT_UPPER_LEG);
    private final PartTransformProvider rightLeg = new PartTransformProvider(BoneSemantic.RIGHT_UPPER_LEG);
    private final PartTransformProvider leftLowerLeg = new PartTransformProvider(BoneSemantic.LEFT_LOWER_LEG);
    private final PartTransformProvider rightLowerLeg = new PartTransformProvider(BoneSemantic.RIGHT_LOWER_LEG);
    private final PartTransformProvider leftFoot = new PartTransformProvider(BoneSemantic.LEFT_FOOT);
    private final PartTransformProvider rightFoot = new PartTransformProvider(BoneSemantic.RIGHT_FOOT);
    private final boolean fallbackOnly;
    private String currentPose = "idle";

    public ImportedVanillaPoseController(CustomPlayerEntity entity, String name) {
        this(entity, name, false);
    }

    public ImportedVanillaPoseController(CustomPlayerEntity entity, String name, boolean fallbackOnly) {
        super(entity, name, 0.0f, (event, animatable) -> HostPlayState.Decision.STOP);
        this.fallbackOnly = fallbackOnly;
    }

    @Override
    public String getCurrentAnimation() {
        return "[vanilla_pose] " + this.currentPose;
    }

    private void bindBones(List<ModelBoneView> bones) {
        java.util.ArrayList<BoneNode> nodes = new java.util.ArrayList<>(bones.size());
        java.util.HashMap<String, ModelBoneView> byName = new java.util.HashMap<>(bones.size() * 2);
        for (ModelBoneView bone : bones) {
            String name = bone.getName();
            if (name != null && !name.isBlank()) {
                nodes.add(new BoneNode(name, null, 0.0f));
                byName.putIfAbsent(name, bone);
            }
        }
        SkeletonBinding binding = SkeletonBinding.resolve(nodes, null);
        this.head.bind(binding, byName, bones);
        this.body.bind(binding, byName, bones);
        this.leftArm.bind(binding, byName, bones);
        this.rightArm.bind(binding, byName, bones);
        this.leftForeArm.bind(binding, byName, bones);
        this.rightForeArm.bind(binding, byName, bones);
        this.leftHand.bind(binding, byName, bones);
        this.rightHand.bind(binding, byName, bones);
        this.leftLeg.bind(binding, byName, bones);
        this.rightLeg.bind(binding, byName, bones);
        this.leftLowerLeg.bind(binding, byName, bones);
        this.rightLowerLeg.bind(binding, byName, bones);
        this.leftFoot.bind(binding, byName, bones);
        this.rightFoot.bind(binding, byName, bones);
    }

    @Override
    public void applyProceduralPose(HostActionEvent<CustomPlayerEntity> event, ModelScenePose scenePose) {
        Player player = event.getAnimatable().getEntity();
        if (player == null) {
            return;
        }
        bindBones(scenePose.getOrderedBones());
        PoseValues pose = calculatePose(player, event);
        this.currentPose = pose.name;
        if (!this.fallbackOnly) {
            this.head.apply(pose.headX, pose.headY, pose.headZ, scenePose, false);
        }
        this.body.apply(pose.bodyX, pose.bodyY, pose.bodyZ, scenePose, this.fallbackOnly);
        this.leftArm.apply(pose.leftArmX, pose.leftArmY, pose.leftArmZ, scenePose, this.fallbackOnly);
        this.rightArm.apply(pose.rightArmX, pose.rightArmY, pose.rightArmZ, scenePose, this.fallbackOnly);
        this.leftForeArm.apply(pose.leftForeArmX, pose.leftForeArmY, pose.leftForeArmZ, scenePose, this.fallbackOnly);
        this.rightForeArm.apply(pose.rightForeArmX, pose.rightForeArmY, pose.rightForeArmZ, scenePose, this.fallbackOnly);
        this.leftHand.apply(pose.leftHandX, pose.leftHandY, pose.leftHandZ, scenePose, this.fallbackOnly);
        this.rightHand.apply(pose.rightHandX, pose.rightHandY, pose.rightHandZ, scenePose, this.fallbackOnly);
        this.leftLeg.apply(pose.leftLegX, pose.leftLegY, pose.leftLegZ, scenePose, this.fallbackOnly);
        this.rightLeg.apply(pose.rightLegX, pose.rightLegY, pose.rightLegZ, scenePose, this.fallbackOnly);
        this.leftLowerLeg.apply(pose.leftLowerLegX, pose.leftLowerLegY, pose.leftLowerLegZ, scenePose, this.fallbackOnly);
        this.rightLowerLeg.apply(pose.rightLowerLegX, pose.rightLowerLegY, pose.rightLowerLegZ, scenePose, this.fallbackOnly);
        this.leftFoot.apply(pose.leftFootX, pose.leftFootY, pose.leftFootZ, scenePose, this.fallbackOnly);
        this.rightFoot.apply(pose.rightFootX, pose.rightFootY, pose.rightFootZ, scenePose, this.fallbackOnly);
        logPoseDiagnostics(scenePose, pose);
    }

    /**
     * 姿态诊断（每秒最多一条）：谁在驱动手臂、最终落在骨骼上的角度是多少。
     *
     * <p>「挥手方向不对」这类问题必须区分三件事：内置 clip 有没有真的落到骨头上、兜底姿态有没有把它覆盖、
     * 以及最终角度是正是负。日志里这三项一次给全，比截图猜方向可靠。</p>
     */
    private void logPoseDiagnostics(ModelScenePose scenePose, PoseValues pose) {
        // 只在该模型的调试日志被打开时输出：正式发行版默认静默，排查姿态问题时再打开。
        if (!com.micaftic.morpher.YesSteveModel.LOGGER.isDebugEnabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - LAST_DIAGNOSTIC_MS < 1000L) {
            return;
        }
        LAST_DIAGNOSTIC_MS = now;
        String rightArm = describeBone(scenePose, "rightarm");
        String leftArm = describeBone(scenePose, "leftarm");
        String rightLeg = describeBone(scenePose, "rightleg");
        String body = describeBone(scenePose, "body");
        com.micaftic.morpher.YesSteveModel.LOGGER.debug(
                "[SM-POSE] pose={} driven[rightarm]={} fallbackOnly={} rightarm={} leftarm={} rightleg={} body={}",
                pose.name,
                scenePose.isRotationDriven("rightarm"),
                this.fallbackOnly,
                rightArm, leftArm, rightLeg, body);
    }

    private static volatile long LAST_DIAGNOSTIC_MS = 0L;

    private static String describeBone(ModelScenePose scenePose, String name) {
        ModelBoneView bone = scenePose.getBone(name);
        if (bone == null) {
            return "absent";
        }
        return String.format("(%.1f,%.1f,%.1f)",
                Math.toDegrees(bone.getRotationX()),
                Math.toDegrees(bone.getRotationY()),
                Math.toDegrees(bone.getRotationZ()));
    }

    @Override
    public void reset() {
        super.reset();
        this.currentPose = "idle";
    }

    /** Core-space Euler radian anchor pose for the six vanilla player joints. */
    public record VanillaAnchorPose(
            String name,
            float headX, float headY, float headZ,
            float bodyX, float bodyY, float bodyZ,
            float leftArmX, float leftArmY, float leftArmZ,
            float rightArmX, float rightArmY, float rightArmZ,
            float leftLegX, float leftLegY, float leftLegZ,
            float rightLegX, float rightLegY, float rightLegZ) {

        /** Writes {@code anchor.<bone>.rotation.<axis>} entries in Core radians for CPM sessions. */
        public void putAnchorInputs(java.util.Map<String, Double> out) {
            putJoint(out, "head", headX, headY, headZ);
            putJoint(out, "body", bodyX, bodyY, bodyZ);
            putJoint(out, "left_arm", leftArmX, leftArmY, leftArmZ);
            putJoint(out, "right_arm", rightArmX, rightArmY, rightArmZ);
            putJoint(out, "left_leg", leftLegX, leftLegY, leftLegZ);
            putJoint(out, "right_leg", rightLegX, rightLegY, rightLegZ);
            putJoint(out, "head_overlay", headX, headY, headZ);
            putJoint(out, "body_overlay", bodyX, bodyY, bodyZ);
            putJoint(out, "left_arm_overlay", leftArmX, leftArmY, leftArmZ);
            putJoint(out, "right_arm_overlay", rightArmX, rightArmY, rightArmZ);
            putJoint(out, "left_leg_overlay", leftLegX, leftLegY, leftLegZ);
            putJoint(out, "right_leg_overlay", rightLegX, rightLegY, rightLegZ);
        }

        private static void putJoint(java.util.Map<String, Double> out, String name, float x, float y, float z) {
            String prefix = "anchor." + name + ".rotation.";
            out.put(prefix + "x", (double) x);
            out.put(prefix + "y", (double) y);
            out.put(prefix + "z", (double) z);
        }
    }

    /** Computes the vanilla player joint pose in Core/YSM radians for CPM anchor inputs. */
    public static VanillaAnchorPose calculateAnchorPose(Player player, HostActionEvent<?> event) {
        // CPM sessions consume smooth vanilla PlayerModel.setupAnim anchor angles directly
        // (including attackTime/use/held-item poses). Switching mid-swing to the fallback
        // procedural pose causes visible jitter when waving/attacking.
        VanillaHumanoidPoseSampler.PoseSample vanillaPose = VanillaHumanoidPoseSampler.sample(player, event);
        PoseValues pose = vanillaPose != null ? fromVanillaPose(vanillaPose) : calculatePose(player, event);
        return new VanillaAnchorPose(
                pose.name,
                pose.headX, pose.headY, pose.headZ,
                pose.bodyX, pose.bodyY, pose.bodyZ,
                pose.leftArmX, pose.leftArmY, pose.leftArmZ,
                pose.rightArmX, pose.rightArmY, pose.rightArmZ,
                pose.leftLegX, pose.leftLegY, pose.leftLegZ,
                pose.rightLegX, pose.rightLegY, pose.rightLegZ);
    }

    private static PoseValues calculatePose(Player player, HostActionEvent<?> event) {
        VanillaHumanoidPoseSampler.PoseSample vanillaPose = VanillaHumanoidPoseSampler.sample(player, event);
        if (vanillaPose != null && !shouldUseFallbackHandPose(player)) {
            return fromVanillaPose(vanillaPose);
        }
        PoseValues pose = new PoseValues();
        pose.name = "idle";
        pose.headX = (float) Math.toRadians(event.getModelData().headPitch);
        pose.headY = (float) Math.toRadians(event.getModelData().netHeadYaw);

        float limbSwing = event.getLimbSwing();
        float limbSwingAmount = MathClamp.clamp(event.getLimbSwingAmount(), 0.0f, 1.0f);
        boolean moving = limbSwingAmount > 0.05f;

        if (player.isSwimming()) {
            pose.name = "swim";
            pose.bodyX = (float) Math.toRadians(-10.0f);
            pose.leftArmX = Mth.cos(limbSwing * 0.333f + (float) Math.PI) * 1.1f * limbSwingAmount;
            pose.rightArmX = Mth.cos(limbSwing * 0.333f) * 1.1f * limbSwingAmount;
            pose.leftLegX = Mth.cos(limbSwing * 0.333f) * 0.9f * limbSwingAmount;
            pose.rightLegX = Mth.cos(limbSwing * 0.333f + (float) Math.PI) * 0.9f * limbSwingAmount;
            applyHeldItemPose(player, event, pose);
            return pose;
        }
        if (event.getModelData().isSitting || player.isPassenger()) {
            pose.name = "sit";
            pose.leftArmX = -0.62831855f;
            pose.rightArmX = -0.62831855f;
            pose.leftLegX = -1.4137167f;
            pose.leftLegY = 0.31415927f;
            pose.leftLegZ = 0.07853982f;
            pose.rightLegX = -1.4137167f;
            pose.rightLegY = -0.31415927f;
            pose.rightLegZ = -0.07853982f;
            applyHeldItemPose(player, event, pose);
            return pose;
        }
        if (player.isFallFlying() || player.getPose() == Pose.FALL_FLYING) {
            pose.name = "elytra_fly";
            pose.leftArmX = 0.15f;
            pose.rightArmX = 0.15f;
            pose.leftArmZ = -0.25f;
            pose.rightArmZ = 0.25f;
            applyVanillaLegPose(pose, vanillaPose, limbSwing, limbSwingAmount);
            applyHeldItemPose(player, event, pose);
            return pose;
        }

        pose.leftArmX = Mth.cos(limbSwing * 0.6662f + (float) Math.PI) * 2.0f * limbSwingAmount * 0.5f;
        pose.rightArmX = Mth.cos(limbSwing * 0.6662f) * 2.0f * limbSwingAmount * 0.5f;
        pose.leftLegX = Mth.cos(limbSwing * 0.6662f) * 1.4f * limbSwingAmount;
        pose.rightLegX = Mth.cos(limbSwing * 0.6662f + (float) Math.PI) * 1.4f * limbSwingAmount;

        if (player.getPose() == Pose.CROUCHING) {
            pose.name = moving ? "sneak" : "sneaking";
            pose.bodyX = 0.5f;
            pose.leftArmX += 0.4f;
            pose.rightArmX += 0.4f;
        } else if (player.getAbilities().flying) {
            pose.name = "fly";
            pose.leftArmX = 0.0f;
            pose.rightArmX = 0.0f;
            pose.leftLegX = 0.0f;
            pose.rightLegX = 0.0f;
        } else if (!player.onGround() && !player.isInWater()) {
            pose.name = "jump";
        } else if (player.isSprinting() && moving) {
            pose.name = "run";
            pose.leftArmX *= 1.25f;
            pose.rightArmX *= 1.25f;
            pose.leftLegX *= 1.15f;
            pose.rightLegX *= 1.15f;
        } else if (moving) {
            pose.name = "walk";
        }

        float idleArmSway = Mth.sin(event.getCurrentTick() * 0.067f) * 0.05f;
        pose.leftArmZ += -0.05f + idleArmSway;
        pose.rightArmZ += 0.05f - idleArmSway;
        pose.leftArmX += Mth.sin(event.getCurrentTick() * 0.067f) * 0.05f;
        pose.rightArmX -= Mth.sin(event.getCurrentTick() * 0.067f) * 0.05f;
        applyHeldItemPose(player, event, pose);
        return pose;
    }

    private static boolean shouldUseFallbackHandPose(Player player) {
        if (player.isUsingItem()
                || InputStateKey.isUsingItem(player, InteractionHand.MAIN_HAND)
                || InputStateKey.isUsingItem(player, InteractionHand.OFF_HAND)
                || InputStateKey.isSwinging(player, InteractionHand.MAIN_HAND)
                || InputStateKey.isSwinging(player, InteractionHand.OFF_HAND)) {
            return true;
        }
        return !player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty();
    }

    private static PoseValues fromVanillaPose(VanillaHumanoidPoseSampler.PoseSample vanillaPose) {
        PoseValues pose = new PoseValues();
        pose.name = "vanilla";
        // Vanilla ModelPart uses (X_left, Y_down, Z_back); Core/YSM uses (X_right=-X, Y_up=-Y, Z_back=+Z).
        // Under the 180-degree Z rotation diag(-1, -1, +1), Rx and Ry negate while Rz is preserved.
        pose.headX = toStoragePitch(vanillaPose.head.xRot);
        pose.headY = -vanillaPose.head.yRot;
        pose.headZ = vanillaPose.head.zRot;
        pose.bodyX = toStoragePitch(vanillaPose.body.xRot);
        pose.bodyY = -vanillaPose.body.yRot;
        pose.bodyZ = vanillaPose.body.zRot;
        pose.leftArmX = toStoragePitch(vanillaPose.leftArm.xRot);
        pose.leftArmY = -vanillaPose.leftArm.yRot;
        pose.leftArmZ = vanillaPose.leftArm.zRot;
        pose.rightArmX = toStoragePitch(vanillaPose.rightArm.xRot);
        pose.rightArmY = -vanillaPose.rightArm.yRot;
        pose.rightArmZ = vanillaPose.rightArm.zRot;
        pose.leftLegX = toStoragePitch(vanillaPose.leftLeg.xRot);
        pose.leftLegY = -vanillaPose.leftLeg.yRot;
        pose.leftLegZ = vanillaPose.leftLeg.zRot;
        pose.rightLegX = toStoragePitch(vanillaPose.rightLeg.xRot);
        pose.rightLegY = -vanillaPose.rightLeg.yRot;
        pose.rightLegZ = vanillaPose.rightLeg.zRot;
        return pose;
    }

    /**
     * 鞘翅飞行时腿部遵循原版机制：优先直接采用原版 {@code PlayerModel.setupAnim} 计算出的腿部旋转
     * （与空手路径完全同源，基于行走速度 {@code limbSwingAmount} 摆动，站定时归零）；
     * 仅当原版采样不可用（反射失败）时，退回到原版同款的行走摆动公式。
     * 这样无论手上是否持物（如烟花），腿部表现都与空手时一致，而不是被写死为固定角度。
     */
    private static void applyVanillaLegPose(PoseValues pose, VanillaHumanoidPoseSampler.PoseSample vanillaPose,
                                            float limbSwing, float limbSwingAmount) {
        if (vanillaPose != null) {
            pose.leftLegX = toStoragePitch(vanillaPose.leftLeg.xRot);
            pose.leftLegY = -vanillaPose.leftLeg.yRot;
            pose.leftLegZ = vanillaPose.leftLeg.zRot;
            pose.rightLegX = toStoragePitch(vanillaPose.rightLeg.xRot);
            pose.rightLegY = -vanillaPose.rightLeg.yRot;
            pose.rightLegZ = vanillaPose.rightLeg.zRot;
            return;
        }
        pose.leftLegX = toStoragePitch(Mth.cos(limbSwing * 0.6662f) * 1.4f * limbSwingAmount);
        pose.rightLegX = toStoragePitch(Mth.cos(limbSwing * 0.6662f + (float) Math.PI) * 1.4f * limbSwingAmount);
    }

    private static void applyHeldItemPose(Player player, HostActionEvent<?> event, PoseValues pose) {
        applyPassiveHoldPose(player, pose, InteractionHand.MAIN_HAND);
        applyPassiveHoldPose(player, pose, InteractionHand.OFF_HAND);
        InteractionHand useHand = getActiveUseHand(player);
        if (useHand != null) {
            applyUsePose(player, event, pose, useHand);
            return;
        }
        applySwingPose(player, event, pose);
    }

    @Nullable
    private static InteractionHand getActiveUseHand(Player player) {
        if (player.isUsingItem()) {
            return player.getUsedItemHand();
        }
        if (InputStateKey.isUsingItem(player, InteractionHand.OFF_HAND)) {
            return InteractionHand.OFF_HAND;
        }
        if (shouldIgnoreSyntheticMainHandUse(player)) {
            return null;
        }
        if (InputStateKey.isUsingItem(player, InteractionHand.MAIN_HAND)) {
            return InteractionHand.MAIN_HAND;
        }
        return null;
    }

    private static boolean shouldIgnoreSyntheticMainHandUse(Player player) {
        if (!InputStateKey.isLocalPlayerEntity(player) || !InputStateKey.isUsingItem(player, InteractionHand.MAIN_HAND)) {
            return false;
        }
        ItemStack offhand = player.getOffhandItem();
        if (offhand.isEmpty()) {
            return false;
        }
        return isToolOrWeapon(InnerClassify.getImportedItemType(player.getMainHandItem()));
    }

    private static void applyPassiveHoldPose(Player player, PoseValues pose, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty()) {
            return;
        }
        String itemType = InnerClassify.getImportedItemType(stack);
        HumanoidArm arm = armForHand(player, hand);
        if ("bow".equals(itemType)) {
            setArm(pose, arm, toStoragePitch(-0.2f), 0.0f, 0.0f);
            return;
        }
        if ("crossbow".equals(itemType) && stack.getItem() instanceof CrossbowItem && CrossbowItem.isCharged(stack)) {
            setArm(pose, arm, toStoragePitch(-0.85f), arm == HumanoidArm.RIGHT ? -0.25f : 0.25f, arm == HumanoidArm.RIGHT ? 0.1f : -0.1f);
            return;
        }
        if ("shield".equals(itemType)) {
            setArm(pose, arm, toStoragePitch(-0.65f), arm == HumanoidArm.RIGHT ? -0.25f : 0.25f, 0.0f);
            return;
        }
        if ("spear".equals(itemType)) {
            applySpearHoldPose(pose, arm);
            return;
        }
        if (isToolOrWeapon(itemType)) {
            addArm(pose, arm, toStoragePitch(-0.25f), 0.0f, arm == HumanoidArm.RIGHT ? 0.08f : -0.08f);
        }
    }

    /**
     * 原版姿态角（{@code ModelPart.xRot} 语义：正 = 向后/向下）→ 宿主存储角（正 = 向前/向下看）。
     *
     * <p>两者只差一个俯仰符号：宿主的 {@code ModelScenePose} 用 {@code Rz·Ry·Rx} 合成，
     * 手臂 X 为正即“前平举”（见本类顶部的手臂约定），而原版 {@code xRot} 为正恰恰是向后摆。
     * 之前这里直接抄原版数字，于是「手持盾/武器」的手臂被摆到身后——用户看到的“手臂朝后”。</p>
     */
    private static float toStoragePitch(float vanillaPitch) {
        return -vanillaPitch;
    }

    private static void applyUsePose(Player player, HostActionEvent<?> event, PoseValues pose, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty()) {
            return;
        }
        String itemType = InnerClassify.getImportedItemType(stack);
        HumanoidArm arm = armForHand(player, hand);
        HumanoidArm other = arm.getOpposite();
        if ("bow".equals(itemType)) {
            pose.name = "use_bow";
            setArm(pose, arm, 1.5708f + pose.headX, pose.headY + (arm == HumanoidArm.RIGHT ? -0.1f : 0.1f), arm == HumanoidArm.RIGHT ? 0.1f : -0.1f);
            setArm(pose, other, 1.4708f + pose.headX, pose.headY + (other == HumanoidArm.RIGHT ? -0.4f : 0.4f), other == HumanoidArm.RIGHT ? 0.25f : -0.25f);
            return;
        }
        if ("crossbow".equals(itemType)) {
            pose.name = "use_crossbow";
            float pull = MathClamp.clamp(InputStateKey.getTicksUsingItem(player, event.getPartialTick()) / 20.0f, 0.0f, 1.0f);
            setArm(pose, arm, 1.2f + pose.headX, pose.headY + (arm == HumanoidArm.RIGHT ? -0.35f : 0.35f), arm == HumanoidArm.RIGHT ? 0.15f : -0.15f);
            setArm(pose, other, 0.95f + pose.headX, pose.headY + (other == HumanoidArm.RIGHT ? -0.65f : 0.65f) * pull, other == HumanoidArm.RIGHT ? 0.25f : -0.25f);
            return;
        }
        if ("shield".equals(itemType)) {
            pose.name = "block";
            setArm(pose, arm, 1.15f, arm == HumanoidArm.RIGHT ? -0.35f : 0.35f, 0.0f);
            return;
        }
        if ("spear".equals(itemType)) {
            pose.name = "use_spear";
            applySpearUsePose(pose, arm);
            return;
        }
        if ("trident".equals(itemType)) {
            pose.name = "use_trident";
            setArm(pose, arm, 3.1416f + pose.headX, pose.headY + (arm == HumanoidArm.RIGHT ? -0.1f : 0.1f), 0.0f);
            addForeArm(pose, arm, 0.1f, 0.0f, 0.0f);
            return;
        }
        if ("lance".equals(itemType)) {
            pose.name = "use_lance";
            setArm(pose, arm, 2.35f, arm == HumanoidArm.RIGHT ? -0.35f : 0.35f, arm == HumanoidArm.RIGHT ? 0.05f : -0.05f);
            addForeArm(pose, arm, 0.15f, 0.0f, 0.0f);
            return;
        }
        if (isToolOrWeapon(itemType)) {
            pose.name = "use_item";
            applyGenericUsePose(player, event, pose, arm);
            return;
        }
        pose.name = "use_item";
        applyGenericUsePose(player, event, pose, arm);
    }

    private static void applyGenericUsePose(Player player, HostActionEvent<?> event, PoseValues pose, HumanoidArm arm) {
        float ticks = InputStateKey.getTicksUsingItem(player, event.getPartialTick());
        float progress = MathClamp.clamp(ticks / 10.0f, 0.0f, 1.0f);
        float reach = player.isUsingItem() ? 1.0f : Mth.sin(progress * (float) Math.PI);
        applyGenericSwingPose(pose, arm, reach, Mth.sin(progress * (float) Math.PI));
    }

    private static void applySwingPose(Player player, HostActionEvent<?> event, PoseValues pose) {
        InteractionHand hand = getActiveSwingingHand(player);
        if (hand == null) {
            return;
        }
        float attack = getSwingProgress(player, hand, event.getPartialTick());
        if (attack <= 0.0f) {
            return;
        }
        HumanoidArm arm = armForHand(player, hand);
        float swing = Mth.sin(Mth.sqrt(attack) * (float) Math.PI);
        float recovery = Mth.sin(attack * (float) Math.PI);
        if ("spear".equals(InnerClassify.getImportedItemType(player.getItemInHand(hand)))) {
            applySpearThrustPose(pose, arm, swing);
            return;
        }
        pose.name = "swing";
        applyGenericSwingPose(pose, arm, swing, recovery);
    }

    private static void applyGenericSwingPose(PoseValues pose, HumanoidArm arm, float swing, float recovery) {
        addArm(pose, arm,
                GENERIC_SWING_X * swing + GENERIC_SWING_RECOVERY_X * recovery,
                arm == HumanoidArm.RIGHT ? GENERIC_SWING_Y * swing : -GENERIC_SWING_Y * swing,
                arm == HumanoidArm.RIGHT ? GENERIC_SWING_Z * swing : -GENERIC_SWING_Z * swing);
    }

    // 空闲手持：持矛手自然持握、手臂不上抬（保留行走摆动），与普通武器一致。只用主臂骨，通用。
    private static void applySpearHoldPose(PoseValues pose, HumanoidArm arm) {
        addArm(pose, arm, SPEAR_HOLD_ARM_X, 0.0f, arm == HumanoidArm.RIGHT ? SPEAR_HOLD_ARM_Z : -SPEAR_HOLD_ARM_Z);
    }

    // 冲锋/使用：手臂维持自然持握、不上抬；矛尖平→竖→垂由 CustomPlayerItemInHandLayer 的矛使用变换负责。
    private static void applySpearUsePose(PoseValues pose, HumanoidArm arm) {
        setArm(pose, arm, SPEAR_HOLD_ARM_X, 0.0f, arm == HumanoidArm.RIGHT ? SPEAR_HOLD_ARM_Z : -SPEAR_HOLD_ARM_Z);
        pose.bodyX += SPEAR_USE_BODY_X;
    }

    // 戳刺：在自然持握基础上做小幅前刺，不整臂上抬。
    private static void applySpearThrustPose(PoseValues pose, HumanoidArm arm, float swing) {
        float ext = MathClamp.clamp(swing, 0.0f, 1.0f);
        pose.name = "thrust_spear";
        setArm(pose, arm, SPEAR_HOLD_ARM_X + SPEAR_THRUST_ARM_X * ext, 0.0f,
                arm == HumanoidArm.RIGHT ? SPEAR_HOLD_ARM_Z : -SPEAR_HOLD_ARM_Z);
        pose.bodyX += SPEAR_THRUST_BODY_X * ext;
    }

    @Nullable
    private static InteractionHand getActiveSwingingHand(Player player) {
        InteractionHand hand = InputStateKey.getSwingingHand(player);
        if (InputStateKey.isSwinging(player, hand)) {
            return hand;
        }
        if (InputStateKey.isSwinging(player, InteractionHand.OFF_HAND)) {
            return InteractionHand.OFF_HAND;
        }
        if (InputStateKey.isSwinging(player, InteractionHand.MAIN_HAND)) {
            return InteractionHand.MAIN_HAND;
        }
        return null;
    }

    private static float getSwingProgress(Player player, InteractionHand hand, float partialTick) {
        if (InputStateKey.isLocalPlayerEntity(player) && hand == InteractionHand.MAIN_HAND) {
            return InputStateKey.getAttackProgress(player, partialTick);
        }
        float attack = InputStateKey.getAttackProgress(player, partialTick);
        if (attack > 0.0f && (InputStateKey.getSwingingHand(player) == hand
                || (!InputStateKey.isLocalPlayerEntity(player) && hand == InteractionHand.MAIN_HAND))) {
            return attack;
        }
        if (InputStateKey.isSwinging(player, hand)) {
            return MathClamp.clamp(InputStateKey.getSwingTicks(player, partialTick) / 6.0f, 0.0f, 1.0f);
        }
        return 0.0f;
    }

    private static boolean isToolOrWeapon(String itemType) {
        return "sword".equals(itemType)
                || "axe".equals(itemType)
                || "pickaxe".equals(itemType)
                || "shovel".equals(itemType)
                || "hoe".equals(itemType)
                || "trident".equals(itemType)
                || "lance".equals(itemType)
                || "mace".equals(itemType);
    }

    private static HumanoidArm armForHand(Player player, InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
    }

    private static void setArm(PoseValues pose, HumanoidArm arm, float x, float y, float z) {
        if (arm == HumanoidArm.LEFT) {
            pose.leftArmX = x;
            pose.leftArmY = y;
            pose.leftArmZ = z;
        } else {
            pose.rightArmX = x;
            pose.rightArmY = y;
            pose.rightArmZ = z;
        }
    }

    private static void addArm(PoseValues pose, HumanoidArm arm, float x, float y, float z) {
        if (arm == HumanoidArm.LEFT) {
            pose.leftArmX += x;
            pose.leftArmY += y;
            pose.leftArmZ += z;
        } else {
            pose.rightArmX += x;
            pose.rightArmY += y;
            pose.rightArmZ += z;
        }
    }

    private static void addForeArm(PoseValues pose, HumanoidArm arm, float x, float y, float z) {
        if (arm == HumanoidArm.LEFT) {
            pose.leftForeArmX += x;
            pose.leftForeArmY += y;
            pose.leftForeArmZ += z;
        } else {
            pose.rightForeArmX += x;
            pose.rightForeArmY += y;
            pose.rightForeArmZ += z;
        }
    }

    private static void addBodyYaw(PoseValues pose, float y) {
        pose.bodyY += y;
    }

    private static final class PartTransformProvider {
        private final BoneSemantic semantic;
        private final int[] candidateIds;
        private final String[] candidateNames;
        private @Nullable ModelBoneView target;

        private PartTransformProvider(BoneSemantic semantic) {
            this.semantic = semantic;
            List<String> aliases = BoneAliasTable.aliasesFor(semantic);
            this.candidateNames = aliases.toArray(new String[0]);
            this.candidateIds = new int[this.candidateNames.length];
            for (int i = 0; i < this.candidateNames.length; i++) {
                this.candidateIds[i] = BoneIds.id(this.candidateNames[i]);
            }
        }

        private void bind(SkeletonBinding binding, java.util.Map<String, ModelBoneView> byName, List<ModelBoneView> bones) {
            String boundName = binding.targetOf(this.semantic);
            if (boundName != null) {
                ModelBoneView resolved = byName.get(boundName);
                if (resolved != null) {
                    this.target = resolved;
                    return;
                }
            }
            this.target = null;
            for (int i = 0; i < this.candidateIds.length; i++) {
                int candidateId = this.candidateIds[i];
                String candidateName = this.candidateNames[i];
                for (ModelBoneView bone : bones) {
                    if (bone.getBoneId() == candidateId || BoneAliasTable.normalize(bone.getName()).equals(candidateName)) {
                        this.target = bone;
                        return;
                    }
                }
            }
        }

        private void apply(float x, float y, float z, ModelScenePose scenePose, boolean fallbackOnly) {
            ModelBoneView bone = this.target;
            if (bone == null) {
                return;
            }
            if (fallbackOnly && scenePose.isRotationDriven(bone.getName())) {
                return;
            }
            // Core/Bedrock standard places left limbs at -X and right limbs at +X.
            // If an imported model places a limb on the opposite X side, mirror Y/Z so
            // abduction (e.g. elytra flying arms) always splays outward instead of inward.
            float expectedSide = -this.semantic.presetSide();
            float pivotX = bone.getPivotX();
            float actualSide = pivotX == 0.0f ? 0.0f : Math.signum(pivotX);
            float lateralSign = (expectedSide != 0.0f && actualSide != 0.0f && expectedSide * actualSide < 0.0f)
                    ? -1.0f : 1.0f;
            Vector3f init = bone.getInitialRotation();
            bone.setRotation(init.x + x, init.y + y * lateralSign, init.z + z * lateralSign);
        }
    }

    private static final class PoseValues {
        private String name;
        private float headX;
        private float headY;
        private float headZ;
        private float bodyX;
        private float bodyY;
        private float bodyZ;
        private float leftArmX;
        private float leftArmY;
        private float leftArmZ;
        private float leftForeArmX;
        private float leftForeArmY;
        private float leftForeArmZ;
        private float leftHandX;
        private float leftHandY;
        private float leftHandZ;
        private float rightArmX;
        private float rightArmY;
        private float rightArmZ;
        private float rightForeArmX;
        private float rightForeArmY;
        private float rightForeArmZ;
        private float rightHandX;
        private float rightHandY;
        private float rightHandZ;
        private float leftLegX;
        private float leftLegY;
        private float leftLegZ;
        private float leftLowerLegX;
        private float leftLowerLegY;
        private float leftLowerLegZ;
        private float leftFootX;
        private float leftFootY;
        private float leftFootZ;
        private float rightLegX;
        private float rightLegY;
        private float rightLegZ;
        private float rightLowerLegX;
        private float rightLowerLegY;
        private float rightLowerLegZ;
        private float rightFootX;
        private float rightFootY;
        private float rightFootZ;
    }
}
