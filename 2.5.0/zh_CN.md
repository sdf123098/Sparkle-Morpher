# Sparkle Morpher 2.5.0

> [English](https://github.com/sdf123098/Sparkle-Morpher/blob/release-notes/2.5.0/en_US.md) | **简体中文**

本文件汇总从 **2.5.0 Alpha 1** 至 **2.5.0 正式版**的全部面向用户变更。

支持构建：Minecraft **1.20.1**（Fabric / Forge 47.3.0）、**1.21.1**（Fabric / NeoForge）、**26.1.2**（Fabric / NeoForge）、**26.2**（Fabric / NeoForge）、**26.3**（Fabric / NeoForge）以及 **26.4.x**（`26.4` 与 `26.4.1`，Fabric / NeoForge）。

[支持构建](#supported-builds) · [新增平台与格式](#platforms-and-formats) · [内核与动画](#core-and-animations) · [云端模型与缓存](#cloud-models-and-cache) · [模型卡片与女仆选择器](#model-cards-and-maid-picker) · [渲染与问题修复](#rendering-and-fixes) · [模组兼容性](#mod-compatibility) · [说明](#notes)

<a id="supported-builds"></a>
## 支持构建

| Minecraft | 加载器 | Java | 文件后缀 |
|---|---|---|---|
| `1.20.1` | Fabric, Forge 47.3.0 | 17 | `fa1.20.1`, `forge1.20.1` |
| `1.21.1` | Fabric, NeoForge | 21 | `fa1.21.1`, `neo1.21.1` |
| `26.1.2` | Fabric, NeoForge | 25 | `fa26.1.x`, `neo26.1.x` |
| `26.2` | Fabric, NeoForge | 25 | `fa26.2`, `neo26.2` |
| `26.3` | Fabric, NeoForge | 25 | `fa26.3`, `neo26.3` |
| `26.4`, `26.4.1` | Fabric, NeoForge | 25 | `fa26.4.x`, `neo26.4.x` |

<a id="platforms-and-formats"></a>
## 新增平台与格式支持

- **新增 Minecraft 1.20.1 支持**：Fabric 与 Forge 47.3.0（JDK 17）正式纳入发行矩阵，共 6 个 MC 版本、12 个加载器目标。
- **完整 MXC 场景、音效与面板写入支持**：支持 `OGG_OPUS` 容器音效重组、作者信息与头像、本地化语言文件、界面前/背景贴图、同 tick 多条 `sound_effects` 无损播放、配置项 `write_program` 执行（`t.value=<v>;<write_program>`），并在桌面端/FCL/SDL 文件选择器中注册 `.mxc` 云端上传。
- **CPM 与 Blockbench 运行时改进**：优化 CPM/bbmodel 运行时支持及透明角标图标显示。
- **Modern CPM 宿主桥接层（仅 Minecraft 26.2）**：新增输入投影、作者/场景单位姿态换算、染色/发光/隐藏骨标记及按实体持有的 `ModernSession` 运行时封装。其他 MC 版本及 `.cpmmodel`/`.cpmproject` 的完整游戏内路由与渲染暂未包含在本次发行中。

<a id="core-and-animations"></a>
## 内核与动画

- **内核升至 `spm-core 1.4.12`**（历经 `1.4.0` → `1.4.4` → `1.4.8` → `1.4.9` → `1.4.11` → `1.4.12`）：所有发行包均内嵌 19 个固定版本的 Core `1.4.12` 模块，包含 `format-cpm` 与 `script-js`。
- **单源内核动画运行时**：Blockbench、Figura 与 v3d 动画直接经由 Core 的 `BbmodelAnimationSource` 求值，不再向宿主数据结构重复烘焙关键帧，在降低内存占用的同时保留无损二进制缓存往返。
- **内存与性能全面优化**：
  - 减少 Molang 物理状态快照、骨骼姿势插值和动画依赖分析过程中的临时对象分配。
  - 新增 Molang 脚本编译缓存，复用控制器编译结果、动画混合缓冲区、稀疏轨道索引及世界丝带物理解算器，追帧时减少临时姿势快照。
  - 同一模型刷新控制器时保留丝带物理状态，并保留映射动画的时间轴位置。
  - 由内核统一进行动画分析，限制分析器内存占用并缩小预取范围。
- **引擎回退循环闭合与控制器接管修复**：
  - 闭合引擎合成循环动作（`run`、`walk`、`swim`/`fly`/`climb`/`climbing`、`idle`）的相位周期（确保 `length * hz` 为整数），消除回绕接缝处的周期性归零重置（修复疾跑时每 `0.70s` 的腿/手臂抽搐）。
  - 当动画控制器已通过 `ctrl.<action>` 转移切换到其他真实片段时，不再用合成动作覆盖原包中的占位片段（保留其 `timeline` 脚本）。

<a id="cloud-models-and-cache"></a>
## 云端模型与磁盘缓存

- **缩略图优先浏览与最新选择优先**：浏览列表仅加载缩略图或占位图，选中模型后重新校验权限并下载；连续切换时优先处理最后一次选择，较早完成的下载不会覆盖当前选择。
- **下载队列管理**：卡片显示实时进度，展开列表可分页查看任务与总速度，支持取消和失败重试；最多同时下载 3 个文件，相同内容共用一次传输。
- **主动与自动缓存分离**：开启磁盘缓存后，主动选择的模型与自动缓存的模型分开保存；模型详情页支持查看缓存、重新下载（保留当前选择）或确认删除。
- **缓存设置**：查看保留数量与占用空间、打开目录、清理无效文件，或分别清空缩略图（独享 128 MiB 预算）、主动模型与自动缓存模型。

<a id="model-cards-and-maid-picker"></a>
## 模型卡片与女仆模型选择器

- **卡片预览与限制模式**：
  - 优先加载当前选中模型，错开本地模型卡片预热以优先响应悬停预览；在解析前跳过过时预览任务，切回仍在内存中的模型时直接复用已装配内容。
  - 统一预览时钟并新增 `CardPreviewLimitMode`。带有效预览动画的本地模型在 4,096 根骨骼以内可使用受限预览（修复普拉娜卡片红条），静态选项明确标注。
  - 修复卡片预览时钟/静止与视口构图问题；Minecraft 1.21.1 卡片渲染遵循模型的界面光照设置。
- **响应式女仆模型选择器**：
  - 本地与云端模型分区展示，预览与应用分离，点击 `×` 恢复女仆原有外观并弹出确认；窄窗口下预览收进弹出面板。
  - 增加缩放控件、触摸预览与缓存缩略图头像（缺失时回退用户图标）；为原先共用图标的操作补齐可区分图标（导入/文件、分类/新建、应用/确认、重新加载/刷新、上移/返回、站点/地球、取消/关闭），并拆分新建文件夹与打开文件夹。
  - 调整女仆手持物定位、剑类识别与钓鱼姿势。
  - 更新全部 15 种支持语言的界面文案。

<a id="rendering-and-fixes"></a>
## 渲染与问题修复

- **统一分页 `TEXEL_BUFFER` GPU 蒙皮（`26.x`）**：OpenGL 与 Vulkan 骨骼存储统一基于官方 Blaze3D/RenderPearl `TEXEL_BUFFER`，统一渲染规则并支持 GLSL 自动展开。
- **一致的背面剔除**：统一世界、HUD 与预览路径中的背面剔除行为。
- **Minecraft 1.21.1 渲染选项**：保持原生 OpenGL（`GpuRenderPath`）为默认 GPU 渲染器，并提供显式开关（`-Dsm.1211.blaze3d=true`）供测试 Blaze3D OpenGL 渲染。
- **游戏内问题修复**：集中修复测试包反馈的渲染、弓/投射物、输入、HUD 与动画追帧问题。

<a id="mod-compatibility"></a>
## 模组兼容性

- 补齐并统一 **17 个模组兼容模块**（`1.20.1`/`1.21.1` 保留原生 `SlashBlade` 桥接，其余为纯反射实现；`TACZ` 覆盖 NeoForge `26.x` 与 Fabric）。
- **移除 OptiFine 支持**。

<a id="notes"></a>
## 说明

- **可选 `.mxc` 字节码解码器**：可选闭源解码器（`spm-local-decoder`）始终独立于外部，不会打入任何公开产物；缺失时，含字节码程序的 `.mxc` 模型包会输出诊断提示。
- 请按游戏版本与加载器选择对应文件（`26.4.x` 覆盖 `26.4` 与 `26.4.1`）。更新前建议备份存档。
