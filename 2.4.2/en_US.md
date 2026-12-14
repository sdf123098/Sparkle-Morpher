# Sparkle Morpher 2.4.2 / spm-core 1.3.24 Release Notes

> **English** | [简体中文](https://github.com/sdf123098/Sparkle-Morpher/blob/release-notes/2.4.2/zh_CN.md)

## English Changelog

### 1. Rendering

- **OpenGL and Vulkan now share Blaze3D on 26.x**
  - On 26.2 / 26.3 the OpenGL backend renders through Blaze3D: bone data uses a uniform texel buffer whose record
    layout is byte-identical to the Vulkan SSBO version, and both backends share one `blaze3d_bone_skin` shader
    with identical glowing-bone, hidden-bone and two-pass translucency semantics.
  - 26.3 derives a full texel-based OIT pipeline set (depth-bounds / transmittance / accumulate) on GL; the OIT
    pipeline suffix is `sparkle_morpher_bone_storage` (GL variant `sparkle_morpher_bone_storage_gl`).
  - 26.1.2 packs bone records as bytes into an RGBA8 texel buffer (one texel = one float) and issues draws from
    the tail of `FeatureRenderDispatcher`'s solid / translucent phases, following Minecraft's own pass lifetime.
- **Raw OpenGL model rendering removed from every 26.x version**
  - 26.1.2, 26.2 and 26.3 no longer contain `GpuRenderPath`, `BoneSkinShader`, `GpuMesh`, `GpuMeshBuilder`,
    `GpuMeshData`, `GpuMeshRegistry`, `OpenGlGpuRenderBackend`, `OpenGlModelFeatureRenderer`, the loader-side
    `GpuCapability` / `GpuMeshDataBuilder` or any `bone_skin.vsh/.fsh`.
  - `RenderBackendDecision` has only the `BLAZE3D_GPU` GPU branch; when Blaze3D is unavailable (disabled,
    compatibility mode, shader pack, etc.) it falls back to Native SIMD / Java CPU skinning. The raw preview
    switch `-Dsm.preview.gpu` is gone as well.
  - Direct GL use left on 26.x is limited to GUI blur post-processing (`BlurStack` / `BlurShader`), the startup
    capability probe and Blaze3D's own GL capability queries; none of it renders models or HUD.
- **HUD paper doll and GUI previews use Blaze3D GPU skinning**
  - On 26.x, HUD dolls, GUI previews and inventory/card previews submit through PIP `renderToTexture` into the
    `SubmitNodeStorage` and first try `VulkanModelFeatureRenderer.trySubmit → Blaze3DRenderPath.prepare`, which
    draws GPU-skinned geometry in the same frame's solid/translucent phase or the PIP `RenderPass`. CPU skinning
    is used only when `prepare` returns null.
  - Fixed HUD / GUI previews falling back to CPU on the Vulkan backend of 26.2 / 26.3: `VulkanBoneArena` gained
    `beginPreviewFrame()` / `endPreviewFrame()`, and `PictureInPictureRendererMixin` brackets `renderToTexture`
    with them. An already-open client frame is reused; a preview-opened frame publishes its own fence. HUD and
    world now share Blaze3D shader/glow semantics, so Trissy's spinning halo matches between HUD and world.
  - 26.2 / 26.3 GL bone buffers now rotate through four slots per mesh, fixing a leak where every GL draw created
    a bone buffer that was never released, without deleting buffers still in flight.
- **1.21.1 keeps raw OpenGL and gets a complete glowing-bone path**
  - `bone_skin.vsh/.fsh` read the per-bone glow flag from the tail vec4 (`meta.w`), force glowing bones to full
    bright and exempt their soft alpha edges from strict cutout; `SpmCoreBoneMatrixWriter` writes the glow flag
    into both the 3rd and 4th tail slots for float and int layouts, on both the native and Java paths.
  - Fixed the native packed evaluator int-tail flag collision: OR-ing `INT_TAIL=2` into the flags set the pass
    bits and decoded as `PASS_NON_GLOW`, writing every `ysmGlow*` bone (including Trissy's `ysmGlowhalo*` halo)
    as a hidden record in world and HUD. Int tail is now encoded as bit0=0 with `PASS_ALL`; float tail stays bit0=1.
  - Fixed the 1.21.1 preview GL state leak that painted later HUD quads black: `GpuRenderPath` snapshots and
    restores program, VAO, activeTexture, three texture bindings and samplers, `blendFuncSeparate`, cull, depth,
    depthMask and blend.
- **Globals uniform binding refactor**: a single hook at `RenderSystem.bindDefaultUniforms` ensures Globals exist,
  replacing the scattered atlas uniform / two atlas mixins / accessor files.

### 2. Stability

- **Fixed the `At most 4096 Host bindings` crash**: spm-core's `MolangBindings` has a hard cap on
  `values + calls + dynamicCalls` and threw while constructing, taking down the whole render frame. The host now
  bounds dynamic call sites at the source and trims prefetch bindings instead of failing the frame.
- The fix ships identically in all four version repos.

### 3. Cloud networking

- Transport rewritten: control requests retry 6 s × 2 with 300 ms backoff (worst case ≈12.3 s), transfers keep
  the 5 min budget. Only lost requests are retried (timeout / refused / reset / channel closed / truncated
  response); `UnknownHost`, `SSL` and HTTP statuses are not retried. Only replayable requests (GET/HEAD/PUT/DELETE
  or POST with `Idempotency-Key`) are retried, and cancellation reaches the in-flight exchange.
- Retired host migration adds `micaftic.xyz` / `www.micaftic.xyz`; matching is per host (port, trailing slash,
  case and trailing dot ignored) and a failed rewrite only warns instead of failing registry load.
- One-click sign-in binds the game identity; challenges are reissued only when lost (max 2).
- Error strings: new `error.timeout` (15 locales); `UnknownHost` / `SSL` map to `error.connection`; protocol
  errors split into three keys.

### 4. GUI

- Cloud instance page: hit-testing now registers any intersection with the viewport plus a vertical clamp, so
  half-visible buttons are clickable at 960×450 / 720×320 / 480×240 and similar sizes.
- Fixed `cloudFormBusy` permanently disabling the page after one generation-rejected response.
- Fixed the cloud detail panel overflowing by 12–132 px: container-relative width, fixed label width, font-relative
  row height, and card titles shown as "instance name + status · short id".
- Add-community-instance: origin dedupe, no fake success, keyed validation for six classes of invalid addresses.
- Icons and tooltips: the model tab has its own icon, four tooltips have dedicated keys, and a contract assertion
  rejects two identical icons in one row; pagination / close / undo / thumbnail-retry icons are fixed.
- `ModelPickerStyle` (`AUTO` / `CARDS` / `LIST`) is honoured again and exposed in Settings.
- Card animation: anchored on `System.nanoTime()`; previews bypass the measured-cost cap and adaptive floor, paying
  cost in refresh rate instead of playback speed.
- Built-in default model fits its card: only `default` / `misc/2_steve` / `misc/1_alex` use the smaller scale.

### 5. Performance (spm-core 1.3.23 → 1.3.24, ABI rev 5)

- Model card previews on 26.x are all Blaze3D GPU-skinned; Vulkan previews on 26.2/26.3 keep the GPU path via the
  arena preview frame, while 1.21.1 keeps `GpuRenderPath` with persistent off-heap `ByteBufferBuilder`s. New
  `CardAnimationMode` (`HOVER_ONLY` default / `SELECTED_AND_HOVER` / `ALL` / `OFF`, 15 locales);
  `CardPreviewRefreshBudget` gained dirty-first admission, EMA dynamic concurrency (4→2→1), cross-frame debt
  spreading and an anti-starvation cursor; `NativeCardPreviewCache` caps physical textures at 256 px with a 3 ms
  frame deadline.
- Preanalysis and batching: `ModelProgramInventory`, `PreanalysisBundle` (bounded LRU + pre-bound layout
  templates), `ParallelSafetyAnalyzer`, `AnimationBatchEvaluator.evaluateBatch` and duplicate-timeline dedupe;
  the host reuses model-level preanalysis across entities and preview cards through `PreanalysisBundle.Cache`.
- Skinning: cached `BindMatrices` / `inverseBind`, zero-allocation hot paths (−30.5% on 64-bone / 4096-vertex
  BDEF), `BoneWeightProbe`; ABI stays rev 5.
- Lua / Figura: `event:remove` fixed, 24 standard Figura events, `HostSnapshot.Builder`, `math.map` /
  `math.shortAngle` / `math.lerpAngle`, `loadstring`, `log`, bounded JSON, `listFiles`, `vectors` / `matrices`
  extensions, `Animation:sample`, `cosmetic_state`.

### 6. Build & CI

- Gradle `exclusiveContent` repository isolation across all four repos; `spm-core` platform matrix fixed for
  `windows-arm64`; the obsolete `ci/ci.yml.template` removed; glTF suites run on both loaders.
- Regression gates added/restored: `OptionApplyContractTest`, the raw-GL-path-removed contract test (26.x), the
  Blaze3D path contract test (26.1.2) and the int-tail native flags unit test (1.21.1), all run on both loaders in CI.

### 7. Compatibility

- **1.21.1** stays on raw OpenGL (no `RenderPipeline` / `CommandEncoder`) and receives the glowing-bone channel,
  int-tail native flags and HUD preview GL-state fixes; Cloud / GUI / card / stability fixes are included as usual.
- **26.1.2 / 26.2 / 26.3** keep only the Blaze3D GPU path; raw GL model rendering code and shaders are fully
  removed. `-Dsm.blaze3d.gl=false` disables Blaze3D on GL and falls back to CPU skinning. `-Dsm.preview.gpu` no
  longer exists.
- `bone_skin.vsh/.fsh` are removed from all 26.x versions; only 1.21.1 keeps its raw GL copies.

### 8. Known issues

- `local_model_selection.json` can be written as all-NUL on a hard machine reset: the client falls back to the
  default model and refuses to overwrite the unreadable document; self-healing writes are not part of 2.4.2.
