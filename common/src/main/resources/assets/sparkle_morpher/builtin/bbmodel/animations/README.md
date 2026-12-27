# bbmodel 专属动作动画预设

这个目录存放 **bbmodel / figura 导入模型专用** 的内建动作动画，由 `BuiltinBbmodelActionPreset` 加载。

与 YSM 原生预设（`builtin/default/` 与 `builtin/external_ysm/`）**完全隔离**：
不同目录、不同加载器、不同缓存，内容互不复用。

## 骨骼命名

动画以 **vanilla 玩家骨骼** 作者化，使用如下规范名（大小写不敏感，运行时会归一化）：

`Head` / `Body`（含 `waist`/`torso`/`upperbody` 同义名）/ `LeftArm` / `RightArm` /
`LeftLeg` / `RightLeg`，可选 `LeftForeArm` / `RightForeArm` / `LeftHand` / `RightHand` /
`LeftItem`(→手部定位) / `RightItem`。

注入时 `ModelAssemblyFactory` 会通过 `SemanticSkeleton` 把这些规范名重映射到目标模型的实际骨骼名。

## 文件

- `main.animation.json` — 基础游戏动作（状态驱动）。动画名必须与 `AnimationRegister`
  的状态名一致：`idle` / `walk` / `run` / `fly` / `elytra_fly` / `swim` / `swim_stand` /
  `sneak` / `sneaking` / `jump` / `sleep` / `riptide` / `death` / `attacked` / `climb` /
  `climbing` / `ladder_up` / `ladder_down` / `ladder_stillness`。另含物品动作：
  通用兜底 `hold_mainhand` / `hold_offhand` / `use_mainhand` / `use_offhand` /
  `swing_hand` / `swing_offhand` / `attack_empty`，以及按物品细分的
  `动作:分类` 片段（见下节「物品动作命名」）。模型自带动画优先，`computeIfAbsent` 不覆盖。

### 物品动作命名（`动作:分类`）

`ImportedWeaponAnimationPredicate`（第三人称主模型）与
`FirstPersonWeaponAnimationPredicate`（第一人称 `fp.arm`）都按同一约定选片段：
先试 `动作:分类`，缺失再逐级回落到通用名。

| 动作前缀 | 何时播放 | 分类来源 |
|---|---|---|
| `hold_mainhand` / `hold_offhand` | 手上持续持有物品 | `InnerClassify.getImportedItemType` |
| `use_mainhand` / `use_offhand` | 正在使用物品（拉弓、举盾、吃、喝、望远镜…） | 上面同上 + `ItemStack.getUseAnimation()` 小写 |
| `swing` | 挥手攻击（单次） | 同上 |

当前覆盖的分类：

- 持有：`bow` `crossbow` `shield` `sword` `axe` `pickaxe` `shovel` `hoe` `mace`
  `fishing_rod` `lance` `trident` `spear` `throwable_potion`
- 使用：`bow` `crossbow` `block`(盾) `eat` `drink` `spyglass` `brush` `toot`
  `lance` `trident` `spear` `mace`
- 挥击：`sword` `axe` `pickaxe` `shovel` `hoe` `mace` `lance` `trident` `spear`

新增分类只需往 JSON 里加同名片段（或 `generate` 脚本里补一条），选片逻辑会自动命中；
模型自带同名片段优先，不会被预设覆盖。
- `fp.arm.animation.json` — 第一人称手臂动画（进入 `fp_arm` 条目，注入 arm 表）：
  `parallel0-7` 并行槽 + 武器手臂兜底 `hold_mainhand` / `hold_offhand` /
  `use_mainhand` / `use_offhand` / `swing_hand` / `swing_offhand` / `attack_empty`，
  由第一人称自动武器槽（`fp.arm.weapon`，仅 bbmodel/figura 生效）按动作播放。
- `extra.animation.json` — 通用轮盘表情（`extra0` / `extra1` / ...）。

## 重要设计

- 使用 `computeIfAbsent` 注入，**不覆盖** 模型自带同名动画。
- **未作者化的状态会自动回退到 vanilla 姿态兜底**（`ImportedVanillaPoseController`
  fallbackOnly），因此本预设只增不减，不会让任何状态相较改动前倒退。
- 物品的 hold/use/swing 由本预设提供：通用兜底 + 按物品细分的 `动作:分类` 片段
  （主模型侧由 `ImportedWeaponAnimationPredicate` 选片，第一人称由
  `FirstPersonWeaponAnimationPredicate` 在 `fp.arm` 表里选片），模型未定义对应动画时生效。

## 现状

- **状态动画 + 物品动作全量覆盖**：`main.animation.json` 共 88 个片段
  （25 个状态 + 63 个物品 hold/use/swing 及其通用兜底），`fp.arm.animation.json`
  79 个片段（并行槽 + 第一人称通用与按物品细分的武器手臂动画）。
  Fabric 与 NeoForge 两份 `main.animation.json` 内容逐字节一致（历史上 NeoForge
  只有 15 个片段的起步占位版，已并入 Fabric 的并集）。
- `walk` / `swim` / `sneak` / `sleep` / `ride` / `swing_hand` 改编自 Mojang 原版
  Bedrock 玩家动画（`tools/convert_vanilla_animations.py` 烘焙 Molang 为数值帧）；
  `idle` 改编自 Blockbench Workshop 免费模型（`tools/convert_bbmodel_animations.py`，
  cc-by 署名见 `CREDITS.md`）；其余 13 个状态（run/jump/fly/elytra_fly/attacked/death/
  climb/climbing/ladder_*/riptide/swim_stand/sneaking）为自研精修版
  （`tools/refine_placeholder_animations.py`，参考 Minecraft 原版玩家动作）。
- 丰富、精修的动作可由社区/原创内容逐步替换（替换同名 JSON 即可）。
