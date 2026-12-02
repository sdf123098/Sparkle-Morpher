package com.micaftic.morpher.client.animation.controller;

import com.micaftic.morpher.client.animation.predicate.ImportedWeaponAnimationPredicate;
import com.micaftic.morpher.client.core.HostControllerSlot;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.model.ModelResourceBundle;
import com.micaftic.morpher.client.model.PlayerModelBundle;

import java.util.function.Consumer;

/**
 * bbmodel / figura 导入模型（{@code VANILLA_HUMANOID} 档位）的动作控制器装配。
 *
 * <p>历史上这里只装了 {@link ImportedVanillaPoseController} 一个程序化姿态控制器，
 * 导致 bbmodel 在世界里只能复刻原版玩家姿态，无法播放关键帧形式的丰富基础动作。</p>
 *
 * <p>现在改为「授权关键帧栈 + vanilla 兜底」的组合：
 * <ul>
 *   <li>{@link PlayerAnimationController#buildControllers} 提供完整的关键帧驱动栈
 *       （main 状态机、hold/use/swing、armor 等），用来播放 bbmodel 专属动作预设
 *       （见 {@code BuiltinBbmodelActionPreset}）中的 fly/elytra/swim/sneak/use 等动作；</li>
 *   <li>{@link #IMPORTED_WEAPON_SLOT} 补上导入模型缺失的武器槽 —— 导入模型没有作者 controller JSON，
 *       动作槽按 {@code animationEntries} 建立，因此上面那套栈对它们里的 hold/use/swing 实际是空的。
 *       本槽用 {@link ImportedWeaponAnimationPredicate} 按 {@code 动作:物品分类} 选片段，
 *       补齐弓 / 弩 / 盾 / 三叉戟 / 长柄 / 工具 / 吃东西 等物品的使用动作；</li>
 *   <li>{@link ImportedVanillaPoseController}（{@code fallbackOnly=true}）作为兜底，
 *       只对没有被关键帧动画驱动的骨骼/状态补上原版姿态。</li>
 * </ul>
 * 手部定位与女仆逻辑仍按 {@code VANILLA_HUMANOID} 处理，不受影响。</p>
 */
public class VanillaHumanoidActionProvider implements PlayerActionProvider {

    /**
     * 导入模型的武器槽键。用独立前缀，避免与 YSM 作者槽位（{@code player.hold_mainhand} 等）撞名：
     * 那些槽位只在模型带 controller JSON 时才存在，导入模型一个都没有。
     */
    private static final String IMPORTED_WEAPON_SLOT = "imported.weapon";

    @Override
    public Consumer<CustomPlayerEntity> buildControllers(PlayerModelBundle modelBundle, ModelResourceBundle resourceBundle) {
        Consumer<CustomPlayerEntity> authored = PlayerAnimationController.buildControllers(modelBundle, resourceBundle);
        return entity -> {
            authored.accept(entity);
            // 通用 2 tick 过渡与 YSM 原生 hold/use 槽一致，避免动作切换时抽帧。
            entity.addAnimationController(new HostControllerSlot<>(entity, IMPORTED_WEAPON_SLOT, 2.0f,
                    new ImportedWeaponAnimationPredicate()));
            entity.addAnimationController(new ImportedVanillaPoseController(
                    entity, UnifiedPlayerActionController.VANILLA_FALLBACK_CONTROLLER_KEY, true));
        };
    }
}
