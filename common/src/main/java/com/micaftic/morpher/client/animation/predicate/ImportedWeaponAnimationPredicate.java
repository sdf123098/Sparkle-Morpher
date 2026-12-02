package com.micaftic.morpher.client.animation.predicate;

import com.micaftic.morpher.client.animation.IAnimationPredicate;
import com.micaftic.morpher.client.animation.condition.InnerClassify;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.entity.IPreviewAnimatable;
import com.micaftic.morpher.client.input.InputStateKey;
import com.micaftic.morpher.core.api.item.WeaponKind;
import dev.spm.core.scene.CodedLoopMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.apache.commons.lang3.StringUtils;

import java.util.Locale;

/**
 * bbmodel / Figura 导入模型（{@code VANILLA_HUMANOID} 档位）的「手持 / 使用 / 挥击」关键帧动作选择器。
 *
 * <p>YSM 原生模型的动作由作者写的 controller JSON 驱动，槽位来自 {@code animationEntries}；
 * 导入模型没有任何 controller JSON，因此历史上这条关键帧动作栈是空的 —— 手上拿弓、拿盾、
 * 吃东西都不会播任何动作，只剩 {@link com.micaftic.morpher.client.animation.controller.ImportedVanillaPoseController}
 * 的程序化兜底姿态。本类给导入模型补上唯一的武器槽，并且按
 * {@code 动作:物品分类} 的命名约定优先选作者化细分动作：</p>
 *
 * <pre>
 * hold_mainhand:bow / hold_mainhand:sword / hold_mainhand:shield ...
 * use_mainhand:bow / use_mainhand:crossbow / use_mainhand:spyglass / use_mainhand:eat ...
 * swing:sword / swing:axe / swing:lance ...
 * </pre>
 *
 * <p>约定缺失时逐级回落到 {@code hold_mainhand} / {@code use_mainhand} / {@code swing_hand}，
 * 所以只写了通用片段的模型行为与之前一致。片段的骨骼名在
 * {@code ModelAssemblyFactory#applyBbmodelActionPreset} 里已按语义骨架重映射到模型实际骨骼。</p>
 */
public class ImportedWeaponAnimationPredicate implements IAnimationPredicate<CustomPlayerEntity> {

    private static final int SWING_START_MARKER = 211;
    private static final int USE_START_MARKER = 212;

    @Override
    public HostPlayState.Decision predicate(HostActionEvent<CustomPlayerEntity> event) {
        CustomPlayerEntity animatable = event.getAnimatable();
        Player player = animatable.getEntity();
        if (player == null || animatable instanceof IPreviewAnimatable) {
            return HostPlayState.Decision.STOP;
        }
        if (!player.isSleeping() && InputStateKey.isAnyHandSwinging(player)) {
            InteractionHand swingingHand = InputStateKey.getSwingingHand(player);
            boolean swingStart = InputStateKey.getSwingTicks(player, event.getPartialTick()) < 1.0f
                    && animatable.getPositionTracker().markProcessed(SWING_START_MARKER);
            if (swingStart) {
                event.getController().stopTransition();
                String swing = selectSwingAnimation(animatable, swingingHand);
                if (swing != null) {
                    return IAnimationPredicate.playAnimationWithLoop(event, swing, CodedLoopMode.PLAY_ONCE);
                }
            }
            return HostPlayState.Decision.CONTINUE;
        }
        InteractionHand usedHand = InputStateKey.getUsedItemHand(player);
        if (InputStateKey.isUsingItem(player, usedHand) && !player.isSleeping()) {
            if (InputStateKey.getTicksUsingItem(player) == 1
                    && animatable.getPositionTracker().markProcessed(USE_START_MARKER)) {
                event.getController().stopTransition();
            }
            String use = selectUseAnimation(animatable, usedHand);
            if (use != null) {
                return IAnimationPredicate.playContinuousAnimation(event, use);
            }
        }
        String hold = selectHoldAnimation(animatable, InteractionHand.MAIN_HAND);
        if (hold != null) {
            return IAnimationPredicate.playContinuousAnimation(event, hold);
        }
        String offhandHold = selectHoldAnimation(animatable, InteractionHand.OFF_HAND);
        if (offhandHold != null) {
            return IAnimationPredicate.playContinuousAnimation(event, offhandHold);
        }
        return HostPlayState.Decision.STOP;
    }

    private String selectHoldAnimation(CustomPlayerEntity entity, InteractionHand hand) {
        ItemStack stack = entity.getEntity().getItemInHand(hand);
        if (stack.isEmpty()) {
            return null;
        }
        String prefix = hand == InteractionHand.MAIN_HAND ? "hold_mainhand" : "hold_offhand";
        for (String candidate : itemActionCandidates(prefix, stack)) {
            if (hasAnimation(entity, candidate)) {
                return candidate;
            }
        }
        return hasAnimation(entity, prefix) ? prefix : null;
    }

    private String selectUseAnimation(CustomPlayerEntity entity, InteractionHand hand) {
        ItemStack stack = entity.getEntity().getItemInHand(hand);
        if (stack.isEmpty()) {
            return null;
        }
        String prefix = hand == InteractionHand.MAIN_HAND ? "use_mainhand" : "use_offhand";
        for (String candidate : itemActionCandidates(prefix, stack)) {
            if (hasAnimation(entity, candidate)) {
                return candidate;
            }
        }
        return hasAnimation(entity, prefix) ? prefix : null;
    }

    private String selectSwingAnimation(CustomPlayerEntity entity, InteractionHand hand) {
        ItemStack stack = entity.getEntity().getItemInHand(hand);
        if (!stack.isEmpty()) {
            for (String candidate : itemActionCandidates("swing", stack)) {
                if (hasAnimation(entity, candidate)) {
                    return candidate;
                }
            }
        }
        String handFallback = hand == InteractionHand.MAIN_HAND ? "swing_hand" : "swing_offhand";
        if (hasAnimation(entity, handFallback)) {
            return handFallback;
        }
        if (hand == InteractionHand.MAIN_HAND && hasAnimation(entity, "attack_empty")) {
            return "attack_empty";
        }
        return null;
    }

    /**
     * 按「物品分类 → 使用方式」的顺序给出候选动画名（都带 {@code 动作:分类} 后缀）。
     * 分类来自 {@link InnerClassify#getImportedItemType}（导入模型口径：三叉戟就叫 trident），
     * 使用方式来自 {@code ItemStack.getUseAnimation()}（eat/drink/bow/crossbow/spyglass/block/...），
     * 因此同一个通用片段之外，作者可以只补自己关心的那几类。
     */
    private static java.util.List<String> itemActionCandidates(String prefix, ItemStack stack) {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        WeaponKind weaponKind = InnerClassify.getWeaponKind(stack);
        String itemType = InnerClassify.getImportedItemType(stack);
        if (StringUtils.isNotBlank(itemType)) {
            names.add(prefix + ":" + itemType);
        }
        String useName = stack.getUseAnimation().name().toLowerCase(Locale.ROOT);
        if (StringUtils.isNotBlank(useName) && !"none".equals(useName)) {
            names.add(prefix + ":" + useName);
        }
        // 兼容 YSM 作者化的近义分类：矛/骑枪在三叉戟与长柄武器之间互认。
        if (weaponKind == WeaponKind.TRIDENT) {
            names.add(prefix + ":spear");
            names.add(prefix + ":lance");
        } else if (weaponKind == WeaponKind.SPEAR || weaponKind == WeaponKind.LANCE) {
            names.add(prefix + ":lance");
            names.add(prefix + ":trident");
        }
        return java.util.List.copyOf(names);
    }

    private static boolean hasAnimation(CustomPlayerEntity entity, String animationName) {
        if (StringUtils.isBlank(animationName)) {
            return false;
        }
        ClipSpec animation = entity.getAnimation(animationName);
        return animation != null && !animation.isEmpty();
    }
}
