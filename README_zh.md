# Sparkle's Morpher (SPM) — 花火火的变身器

> [English](README.md) | **中文** | [日本語](README_ja.md) | [한국어](README_ko.md)

一个**纯客户端 Minecraft 自定义模型模组**。用自定义 3D 模型、贴图、动画与音效装扮角色，在任何 Minecraft 服务器上，与同样安装 SPM 的玩家互相看见彼此的模型。

**只需在客户端安装 SPM，Minecraft 服务器无需安装 SPM、插件或进行改造。** 多人模型共享通过 SPM Cloud 实现：双方连接同一个 Cloud 实例，绑定当前游戏身份，并选择对方有权访问的 Cloud 模型。

**QQ:** 1104823534 | **Discord:** [加入 Discord](https://discord.gg/3KqK7USF39) | **Telegram:** [加入 Telegram](https://t.me/sparklemorpher) | **Patreon:** [cw/Soid211](https://www.patreon.com/cw/Soid211) | **爱发电:** [Micaftic](https://afdian.com/a/Micaftic)

[快速开始](#quick-start) · [多人互相可见](#multiplayer) · [模型格式](#model-formats) · [功能](#features) · [支持的构建](#supported-builds) · [SPM Cloud](#spm-cloud) · [兼容性](#compatibility) · [常见问题](#faq) · [上游仓库与许可](#credits)

<a id="quick-start"></a>
## 快速开始

1. 在 [Releases](https://github.com/sdf123098/Sparkle-Morpher/releases) 下载与你的 **Minecraft 版本和加载器**匹配的构建。支持的构建见下表。
2. 将 SPM `.jar` 放入客户端的 `mods` 文件夹。Fabric 构建还需要 Fabric API；如果所选发行包要求其他依赖，请一并安装。使用对应的 Fabric 或 NeoForge 配置启动 Minecraft。
3. 进入世界或服务器，按 **Alt + Y** 打开模型面板。导入本地模型或选择 Cloud 模型，再选择贴图与设置。按 **Z** 打开动画转盘。按键可在 Minecraft 的控制设置中修改。
4. 如需互相可见，双方选择**同一个 Cloud 实例**，登录并绑定当前游戏身份。选择公开的 Cloud 模型，或上传自己的模型并设为公开。确认隐私模式已关闭。对方的 SPM 客户端会自动下载并渲染有权访问的模型。

使用本地模型无需配置 Cloud。仅在本地导入文件不会自动上传或共享模型。

<a id="multiplayer"></a>
## 在任何服务器上互相看见模型

SPM 的模型共享独立于 Minecraft 服务器的模组配置。无论是原版服、插件服还是模组服，都无需请服主安装 SPM。

| 使用情况 | 显示效果 |
|---|---|
| 双方安装 SPM、连接同一 Cloud、完成游戏身份验证，并使用有权访问的 Cloud 模型 | 各客户端显示对方的自定义模型与贴图；受支持的模型设置及转盘/待机动作也会同步。 |
| 对方没有安装 SPM | 对方看到你的普通 Minecraft 外观。 |
| 模型仅在本地导入 | 可以在本地使用，不会自动通过 Cloud 共享。 |
| 双方使用不同 Cloud、身份未绑定，或无权访问模型 | 解决这些条件之前，双方无法通过 Cloud 共享外观。 |

模型资源与外观更新在 **SPM 客户端和 SPM Cloud** 之间传输。Minecraft 服务器继续处理游戏逻辑。模型替换改变客户端渲染，不改变服务器规则、碰撞箱或权限。

<a id="model-formats"></a>
## 模型格式

| 格式 | 导入支持 |
|---|---|
| `.ysm` | 带有贴图和模型动画的 YSM 模型，由独立自研引擎 [spm-core](https://github.com/AIH-Interactive/spm-core) 解析与驱动（`2.3.2` 及以下版本仍基于 OpenYSM/YSMParser 导入管线）。 |
| `.bbmodel` | Blockbench 项目中的立方体/网格几何、骨骼层级、贴图及受支持的动画。 |
| `.zip` | 按内容识别 YSM 文件夹、Blockbench 模型包、Figura 头像包与 Bedrock 模型包。 |
| Bedrock 几何 | `.geo.json` / `geometry.json`；Bedrock 模型包还可包含 `.animation.json` 文件与 PNG 贴图。 |
| `.gltf` / `.glb` | 本地 glTF 模型导入。请保留 `.gltf` 引用的配套外部资源。 |

Figura 包导入可读取模型、贴图与音效，并通过 [spm-core](https://github.com/AIH-Interactive/spm-core) 内置的有界纯 Java Lua 5.3 运行时执行受支持的 `.lua` 脚本。支持导入某种格式不代表 1:1 覆盖原软件的所有功能。Cloud 上传与共享以所选实例支持的格式为准。

<a id="features"></a>
## 功能

- **自定义外观：** 替换玩家模型、切换贴图，调整模型提供的自定义设置。
- **动画转盘：** 按 Z 选择模型自带动作；受支持的模型可使用动画控制器、`loop` / `once` / `hold` 播放模式及 Molang 表达式。
- **模型音效：** 播放模型自带语音与音效，支持 Opus 音频解码。
- **模型管理：** 从本地文件、目录或 URL 导入，浏览、分组和收藏模型。
- **Cloud 模型库：** 浏览全部模型、最近使用、收藏、我的模型和公开模型；全部模型直接列出可访问模型，无需搜索词。
- **更多模型目标：** 受支持的实体、载具与投射物也可使用自定义模型；具体目标取决于模型及所选构建的联动支持。

<a id="supported-builds"></a>
## 支持的构建

请选择适用于客户端的构建。Fabric 与 NeoForge 分别提供独立发行包。

| 构建 | 加载器 | Minecraft | Git 分支 |
|---|---|---|---|
| Sparkle-Morpher-1.21.1 | Fabric + NeoForge | 1.21.1 | `1.21.1` |
| Sparkle-Morpher-26.1.2 | Fabric + NeoForge | 26.1.2 | `26.1.2` |
| Sparkle-Morpher-26.2 | Fabric + NeoForge | 26.2 | `main` |
| Sparkle-Morpher-26.3 | Fabric + NeoForge | 26.3 | `26.3` |

Minecraft 1.21.1 使用 Java 21，Minecraft 26.1.2 / 26.2 / 26.3 使用 Java 25。具体依赖以对应发行包的要求为准。一起游玩时，请使用 Cloud 协议兼容的构建。

<a id="spm-cloud"></a>
## SPM Cloud：官方或自建

可以使用内置官方 Cloud，也可以连接社区或自建实例。**SPM Cloud 是独立的模型与同步服务，不是 Minecraft 服务端模组。** 希望互相共享外观的玩家需要选择同一个实例。

- 使用游戏账号登录，或使用 Cloud 账号登录后绑定当前游戏身份。可用认证服务与注册方式由 Cloud 运营者决定。
- 已绑定账号可自动恢复登录，失败后会间隔重试；手动退出后暂停自动恢复，重新选择实例后恢复。
- 每个实例的账号、模型和身份绑定相互独立。切换实例不会迁移模型库或身份绑定。
- 私有模型不会自动变为公开。希望在多人游戏中普遍可见时，请使用公开模型；仅选用私有模型不会赋予其他玩家访问权限。

自建部署请参阅独立的 [SPM Cloud Rust 后端](https://github.com/sdf123098/spm-cloud)及其 [English](https://github.com/sdf123098/spm-cloud/blob/main/README.md) / [中文](https://github.com/sdf123098/spm-cloud/blob/main/README_zh.md)搭建说明。支持 Docker Compose、Linux 原生和 Windows 原生部署。自定义认证网关与多个身份提供方由 Cloud 运营者配置；这些配置属于 Cloud 服务，无需改动 Minecraft 服务器。

<a id="compatibility"></a>
## 模组兼容性

SPM 包含 Better Combat、Curios、Create、Iris/Sodium 和皮肤层渲染的联动支持。实际可用性取决于 Minecraft 版本、加载器及其他模组的版本，该列表不保证任意组合均可兼容。使用 SPM 本身无需为了可选联动而安装这些模组。

<a id="faq"></a>
## 命令（2.4.2+）

以下命令全部在客户端执行，只改你自己的显示，不会向服务器发包。
`/ysm` 是 `/spm` 的别名，YSM 用户的老习惯照旧可用。

| 命令 | 作用 |
|---|---|
| `/spm` · `/spm status` | 版本、当前模型、可用/已装配数量、兼容与 API 状态 |
| `/spm version` | SPM 版本与公开 API 版本 |
| `/spm model list` | 列出本地可用模型 id |
| `/spm model info <id>` | 查看某个模型的 clip / 贴图 / 轮盘动画数量 |
| `/spm model set <id> [贴图]` | 给自己换上模型（可选贴图） |
| `/spm model clear` | 清除模型并回退默认模型 |
| `/spm texture list` · `/spm texture set <名称>` | 列出 / 切换当前模型的贴图 |
| `/spm anim list` · `/spm anim play <名称>` · `/spm anim stop` | 列出轮盘动画、播放、停止 |
| `/spm compat` | Punchy! / First-person Model / Carry On 的检测状态 |
| `/spm api` | 已注册的扩展、第一人称手臂 provider 与 `ext.*` Molang 条目 |
| `/spm diag on\|off` | `FirstPersonRenderDiagnostics` 开关 |
| `/spm reload` | 重新扫描本地模型目录 |

## 公开 API（2.4.2+）

`com.micaftic.morpher.api.SpmApi` 是给其他模组用的受支持接入面。对外编译它，在自己的客户端初始化里调用即可；
注册表是 copy-on-write，且每次回调都被隔离——扩展抛异常只会被禁用并记日志，不会打断渲染循环。

- **第一人称手臂** —— `SpmApi.registerArmProvider(...)`，两种受支持形态：
  - *拿走手臂*：`claimsArm` 返回 `true`，SPM 不再画自己的手，原版手臂交给你动画（内置 Punchy! 适配就是这么做的）；
  - *驱动 SPM 的手臂*：`claimsArm` 返回 `false`，往 `FirstPersonArmPose` 里写增量
    （旋转用角度、位移用模型像素）。相机晃动、后坐力这类应该跨模型还生效的动作走这条。
- **Molang** —— `SpmApi.registerMolangVariable("<owner>.<name>", supplier)` 会向模型包暴露
  `ext.<owner>.<name>`；`registerMolangFunction` 暴露 `ext.<owner>.<name>(x)`。
- **生命周期** —— `SpmApi.addModelListener(...)`，拿到 `onModelInstalled` / `onModelCleared`。
- **身份声明** —— `SpmApi.registerExtension(...)`，配合 `SpmApi.apiVersion()` 与
  `SpmApi.isCompatible(required)`，让扩展能在旧版 SPM 上主动拒绝运行。

注册的名字在模型包里立刻可用：`ext.<owner>.<name>`。

## CLI 与 MCP（2.4.2+）

`tools/spm-cli/spmcli.js`（零依赖 Node）用来检查**解密后的**模型工程——也就是 `YSMParser`
产出的 Blockbench 工程——把运行时最容易坏的地方直接列出来：

```bash
node tools/spm-cli/spmcli.js inspect     <工程目录>   # 骨骼 / clip / 控制器 / 悬空引用
node tools/spm-cli/spmcli.js follow      <工程目录>   # 跟随物积分器 clip 检查
node tools/spm-cli/spmcli.js animations  <工程目录>
node tools/spm-cli/spmcli.js controllers <工程目录>
node tools/spm-cli/spmcli.js bones       <工程目录>
node tools/spm-cli/spmcli.js inspect --ysm model.ysm --parser YSMParser.exe
node tools/spm-cli/spmcli.js mcp                     # stdio MCP server
```

MCP server 暴露 `spm_inspect_project`、`spm_follow_report`、`spm_list_bones`、
`spm_list_animations`、`spm_list_controllers`，让助手不开游戏就能回答「这个跟随物为什么不动」。
在 MCP 客户端里按 stdio 挂上：

```json
{ "mcpServers": { "spm": { "command": "node", "args": ["tools/spm-cli/spmcli.js", "mcp"] } } }
```

## 常见问题

### Minecraft 服务器需要安装 SPM 吗？

不需要。在希望显示自定义模型的客户端安装 SPM 即可，Cloud 独立于 Minecraft 服务器处理外观共享。

### 双方都安装了 SPM，为什么仍看不到彼此的模型？

检查双方是否连接同一个 Cloud 实例、已登录、已绑定并验证当前游戏身份，以及是否关闭隐私模式。请选择有权访问的 Cloud 模型，而非仅在本地导入的模型，并检查 Cloud 连接状态。自建实例如果缺少动作同步，还需确认后端支持当前动画协议。

### 不使用 Cloud 也能使用 SPM 吗？

可以在本地使用模型。通过 Cloud 进行多人共享需要正常的 Cloud 连接。Cloud 不可用时，共享与新模型下载可能中断。

### 可以使用外置认证服务吗？

请选择所用 Cloud 实例已启用的认证服务，并验证当前游戏身份。Minecraft 服务器的登录模式本身不会自动生成已验证的 Cloud 身份绑定。

### 不同语言的 README 内容一致吗？

英文、中文、日文和韩文采用相同的章节顺序、安装步骤、多人共享条件与构建表。章节 ID 统一，因此 `#multiplayer` 等链接在各语言中均可使用。阅读任何语言版本，使用要求都相同。

<a id="credits"></a>
## 上游仓库、致谢与许可

### 核心引擎与上游仓库说明

- **核心运行时（`2.4.0+`）：** 基于独立引擎 **[AIH-Interactive/spm-core](https://github.com/AIH-Interactive/spm-core)**（`1.0.0`，MIT）——面向宿主中立的 Java 17 + Rust SIMD 运行时，负责模型解析（`.ysm`、`.bbmodel`、`.geo.json`、`.gltf`/`.glb`、`.figura`、`v3d`）、动画与 Molang 求值、有界纯 Java Lua 5.3 执行以及 CPU/SIMD 骨骼蒙皮计算。
  - `spm-core` 本身按净室方式编写，仅参考了 [YesSteveModel/YesSteveModel](https://github.com/YesSteveModel/YesSteveModel)（Apache-2.0，仅规范参考）、[AndreaFrederica/OhMyYesSteveModel](https://github.com/AndreaFrederica/OhMyYesSteveModel)（Apache-2.0，历史格式规范、算法来源记录与 Apache-2.0 合成测试向量）、[JannisX11/blockbench](https://github.com/JannisX11/blockbench)（GPL-3.0，仅格式与变换规范）、[KhronosGroup/glTF](https://github.com/KhronosGroup/glTF)（CC-BY-4.0，仅规范参考）和 [FiguraMC/Figura](https://github.com/FiguraMC/Figura)（LGPL-2.1 历史版本，仅规范参考）；完整来源清单见 `spm-core` 仓库的 `provenance/allowed-sources.json` 与 `THIRD_PARTY_NOTICES.md`。
- **历史版本说明（`2.3.2` 及以下）：**
  - **[OpenYSM](https://github.com/OpenYSM)**（MIT）——SPM `<= 2.3.2` 所基于的原始上游代码库（自 `2.4.0+` 起，OpenYSM / GeckoLib3 / Molang 相关遗留代码已全量移除并替换为 `spm-core`）。
  - **[OpenYSMDev/YSMParser](https://github.com/OpenYSMDev/YSMParser)**（MIT）与 **[OpenYSMDev/openysm.cpp](https://github.com/OpenYSMDev/openysm.cpp)**（MIT，曾分叉维护于 [sdf123098/openysm.cpp](https://github.com/sdf123098/openysm.cpp)）——`<= 2.3.2` 使用的旧版模型解析器与 C++ 原生加速库，已在 `2.4.0+` 中由 `spm-core` 取代。
- **配套与资源仓库：**
  - 云端后端：**[sdf123098/spm-cloud](https://github.com/sdf123098/spm-cloud)**
  - 默认模型库：**[sdf123098/YSM-Model](https://github.com/sdf123098/YSM-Model)**

### 许可证

SPM 采用 **[MIT 许可证](LICENSE)**。SPM `2.4.0+` 的原创模组代码、界面、GPU/Blaze3D 渲染桥接、Cloud/Peer 客户端、着色器与品牌资源均由本项目以 MIT 发布；核心运行时 [`spm-core`](https://github.com/AIH-Interactive/spm-core) 同样采用 MIT（其 `verification/src/test/resources/ysm/` 下的合成测试向量为上上游 Apache-2.0 原文，单独保留 Apache-2.0）。仓库内 `org.concentus`（Opus/SILK 音频，BSD 3-Clause）与 `org.gagravarr`（Ogg 容器，Apache-2.0）为第三方代码，保留各自原始授权。完整逐组件授权表见 [NOTICE](NOTICE)。模型资源遵循各自作者的许可与使用条款。
