# Sparkle Morpher 2.4.2 / spm-core 1.3.24 Release Notes

> [English](https://github.com/sdf123098/Sparkle-Morpher/blob/release-notes/2.4.2/en_US.md) | **简体中文**

> 覆盖范围：自 2.4.1 正式版（2026-12-09）之后的全部改动（四仓：1.21.1 / 26.1.2 / 26.2 / 26.3）。
> 本条目用于 Modrinth / CurseForge 更新日志；GitHub Release 提供中英双语版。

---

## 中文更新日志

### 一、渲染

- **OpenGL 与 Vulkan 统一走 Blaze3D（26.x）**
  - 26.2 / 26.3 的 OpenGL 后端改由 Blaze3D 绘制：骨骼数据走 uniform texel buffer，记录布局与 Vulkan 的
    SSBO 版逐字节相同，两端共用同一份 `blaze3d_bone_skin` 着色器，发光骨、隐藏骨与半透明两遍语义完全一致。
  - 26.3 在 GL 侧派生一整套 texel 版 OIT 管线（depth-bounds / transmittance / accumulate），半透明模型在
    OIT 阶段同样按 texel 布局读取骨骼矩阵；OIT 管线后缀最终为 `sparkle_morpher_bone_storage`（GL 变体
    `sparkle_morpher_bone_storage_gl`）。
  - 26.1.2 的骨骼记录按字节装入 RGBA8 texel buffer（一个 texel = 一个 float），绘制挂在
    `FeatureRenderDispatcher` 的 solid / translucent 阶段末尾，跟随 MC 自身 pass 生命周期。
- **raw OpenGL 模型直绘路径从全部 26.x 版本移除**
  - 26.1.2、26.2、26.3 均删除 `GpuRenderPath`、`BoneSkinShader`、`GpuMesh`、`GpuMeshBuilder`、`GpuMeshData`、
    `GpuMeshRegistry`、`OpenGlGpuRenderBackend`、`OpenGlModelFeatureRenderer`、loader 侧 `GpuCapability` /
    `GpuMeshDataBuilder` 以及全部 `bone_skin.vsh/.fsh`。
  - `RenderBackendDecision` 去掉 raw GL 分支，GPU 路径只剩 `BLAZE3D_GPU`；Blaze3D 不可用（关闭、兼容模式、
    shader pack 等）时回落 Native SIMD / Java 的 CPU 蒙皮。`-Dsm.preview.gpu` 预览 raw GL 开关随之删除。
  - 26.x 中保留的直接 GL 调用只用于 GUI 模糊后处理（`BlurStack` / `BlurShader`）、启动能力探测与
    Blaze3D 的 GL 能力查询，不参与任何模型/HUD 渲染。
- **HUD 纸娃娃与 GUI 角色预览走 Blaze3D GPU 蒙皮**
  - 26.x 的 HUD 纸娃娃、GUI 角色预览、背包/卡片预览经 PIP `renderToTexture` 提交到 `SubmitNodeStorage`，
    首选 `VulkanModelFeatureRenderer.trySubmit → Blaze3DRenderPath.prepare`，由 `FeatureRenderDispatcher`
    在同一帧的 solid / translucent 阶段或 PIP `RenderPass` 中直接执行 GPU 蒙皮绘制；只有 `prepare` 返回 null
    等失败情形才回落 CPU。
  - 修复 26.2 / 26.3 在 Vulkan 后端上 HUD / GUI 预览回落到 CPU 的问题：`VulkanBoneArena` 新增
    `beginPreviewFrame()` / `endPreviewFrame()`，由 `PictureInPictureRendererMixin` 在 `renderToTexture` 前后
    打开/关闭预览用骨骼帧（已打开的客户端帧直接复用，并发布独立 fence）。HUD 与世界的模型现在使用同一套
    Blaze3D 着色器与发光语义，特莉丝（Trissy）耳侧旋转光环在 HUD 与世界内表现一致。
  - 26.2 / 26.3 的 OpenGL 骨骼缓冲改为网格内 4 槽位轮换：修复此前每次 GL draw 新建骨骼缓冲且从不释放的泄漏，
    同时不删除仍在 GPU 管线中的 buffer。
- **1.21.1 保留 raw OpenGL 路径，补齐发光骨通道并修复光环缺失**
  - `bone_skin.vsh/.fsh` 读取 144 字节骨骼记录尾 vec4 的每骨 glow 标志（`meta.w`），对发光骨强制全亮并对
    柔边 alpha 做 cutout 豁免；`SpmCoreBoneMatrixWriter` 在 float / int 两种尾部布局下都把 glow 标志同时写入
    尾 vec4 的第 3、第 4 分量，Native 与 Java 回退写出路径一致。
  - 修复 native 打包评估器的 int-tail flags 冲突：`INT_TAIL=2` 被直接 OR 进 flags 会落进 pass 位并被解码为
    `PASS_NON_GLOW`，导致所有 `ysmGlow*`（含特莉丝 `ysmGlowhalo*` 光环）骨骼被写成 hidden record、在世界与
    HUD 中都不显示。现在 int tail 以 bit0=0 表示并始终使用 `PASS_ALL`，float tail 仍为 bit0=1。
  - 修复 1.21.1 预览更改 GL 状态后未恢复导致的 HUD 黑块：`GpuRenderPath` 完整快照/回放 program、VAO、
    activeTexture、3 个纹理绑定与 sampler、`blendFuncSeparate`、cull / depth / depthMask / blend。
- **Globals uniform 绑定重构**：改为在 `RenderSystem.bindDefaultUniforms` 单一钩子处确保 Globals 存在，
  删除原先分散的 atlas uniform / 两个 atlas mixin / accessor 文件。

### 二、稳定性与崩溃

- **修复 `At most 4096 Host bindings` 崩溃**：spm-core 的 `MolangBindings` 对
  `values + calls + dynamicCalls` 总数有硬上限，越界即抛异常并导致整帧渲染失败。现在宿主侧从源头限制动态
  call 数量，并在总数仍将越界时裁剪预取绑定，避免整帧失败。
- 该修复在四个版本仓库中一致。

### 三、Cloud 网络

- **传输层重写**：控制请求 6 s × 2 次 + 300 ms 退避（最坏约 12.3 s），传输/上传保持 5 min；只重试丢失的请求
  （超时 / 拒绝 / 重置 / 通道关闭 / 响应截断），不重试 `UnknownHost` / `SSL` 或任何 HTTP 状态，且只重试可重放
  请求（GET/HEAD/PUT/DELETE 或带 `Idempotency-Key` 的 POST）；取消能到达在途交换。
- **退役域名迁移**：`CloudInstanceRegistry` 增加 `micaftic.xyz` / `www.micaftic.xyz`，按 host 匹配（忽略端口、
  尾斜杠、大小写、结尾点）；迁移后写入失败只 WARN，不让注册表加载失败。
- **一键登录真正绑定游戏身份**；`CloudAuthClient` 仅在 challenge 丢失时换新 challenge（上限 2 次）。
- **错误文案**：新增 `error.timeout`（15 语种）；`UnknownHost` / `SSL` 归入 `error.connection`；协议错误拆为
  三个独立 key。

### 四、GUI

- **修复 Cloud 实例页按钮点不到**：命中判定改为「与视口有交集即登记 + 纵向夹取」，半截可见按钮可点击。
- **修复 `cloudFormBusy` 卡死**：所有 return 前正确复位，单次 generation 拒绝不再永久禁用页面。
- **修复 Cloud 详情面板溢出 12–132px**：按容器收窄、label 固定宽、行高跟随字体、卡片标题改为「实例名 +
  状态 · 短 ID」。
- **添加社区实例**：origin 去重、只有真正写入才报告成功、协议/实例不匹配独立文案、6 类非法地址 keyed 校验。
- **图标与 tooltip**：模型标签改用独立图标，四个 tooltip 使用各自 key；新增同排不得出现两个相同图标的断言；
  分页/关闭/撤销/缩略图重试图标归位。
- **恢复 `ModelPickerStyle` 配置生效**（`AUTO` / `CARDS` / `LIST`），并在设置界面提供快速切换。
- **模型卡片动画**：以 `System.nanoTime()` 锚定实时播放，预览不受实测成本上限与自适应下限影响，代价由刷新
  频率承担；贵模型刷新次数更少但每帧动画时间正确。
- **默认模型适配卡片**：仅对 `default` / `misc/2_steve` / `misc/1_alex` 使用较小缩放，不再顶出卡片。

### 五、性能（spm-core 1.3.23 → 1.3.24，ABI rev 5）

- **模型卡片预览**：26.x 的 GUI 预览/卡片统一由 Blaze3D GPU 蒙皮绘制，26.2/26.3 的 Vulkan 预览由 arena
  预览帧保持 GPU 路径，1.21.1 继续使用 `GpuRenderPath` 与常驻堆外 `ByteBufferBuilder`。新增
  `CardAnimationMode`（默认 `HOVER_ONLY`，可选 `SELECTED_AND_HOVER` / `ALL` / `OFF`，15 语种）；
  `CardPreviewRefreshBudget` 引入脏卡片优先、EMA 动态并发上限（4→2→1）、跨帧债务分摊与防饥饿游标；
  `NativeCardPreviewCache` 增加 256px 物理纹理上限与 3ms 单帧截止。
- **预分析与批处理**：`ModelProgramInventory`、`PreanalysisBundle`（有界 LRU + 预绑定布局模板）、
  `ParallelSafetyAnalyzer`、`AnimationBatchEvaluator.evaluateBatch`、同步重复 timeline 去重；宿主接入
  `PreanalysisBundle.Cache` 跨实体与预览卡片复用模型级预分析。
- **蒙皮绑定优化**：缓存 `BindMatrices` / `inverseBind`，消除 `SkinningRenderer` 热路径临时分配
  （64 骨 / 4096 顶点 BDEF −30.5%）；新增 `BoneWeightProbe`；ABI rev 5 保持不变。
- **Lua / Figura 内核扩展**：修复 `event:remove`，补齐 24 项标准 Figura 事件、`HostSnapshot.Builder`、
  `math.map` / `math.shortAngle` / `math.lerpAngle`、`loadstring`、`log`、有界 JSON、`listFiles`、
  `vectors` / `matrices` 扩展、`Animation:sample`、`cosmetic_state`。

### 六、构建与 CI

- 四仓统一接入 Gradle `exclusiveContent` 仓库隔离；`spm-core` 平台矩阵修正 `windows-arm64`；删除死模板
  `ci/ci.yml.template`；glTF 测试套件在双 loader 上运行。
- 新增/恢复的回归门禁：`OptionApplyContractTest`、raw GL 路径已移除契约测试（26.x）、Blaze3D 路径契约测试
  （26.1.2）、int-tail native flags 单测（1.21.1）等，全部随 CI 双 loader 运行。

### 七、兼容性说明

- **1.21.1**：仍使用 raw OpenGL（无 `RenderPipeline` / `CommandEncoder`）；包含本轮发光骨通道、int-tail
  native flags、HUD 预览 GL 状态恢复修复，其余 Cloud / GUI / 卡片 / 稳定性修复同样合入。
- **26.1.2 / 26.2 / 26.3**：仅保留 Blaze3D GPU 路径，raw GL 模型直绘代码与着色器已全部删除；启动参数
  `-Dsm.blaze3d.gl=false` 可关闭 GL 上的 Blaze3D 并回落 CPU 蒙皮。`-Dsm.preview.gpu` 已不存在。
- 26.x 的 `bone_skin.vsh/.fsh` 已全部删除；仅 1.21.1 保留其 raw GL 版本。

### 八、已知问题

- `local_model_selection.json` 在机器硬复位时可能被写成全 NUL：当前会回退到默认模型且不会覆盖损坏文档，
  自愈写入处理未包含在 2.4.2。
