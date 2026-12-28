# Sparkle Morpher 2.5.0

> **English** | [简体中文](https://github.com/sdf123098/Sparkle-Morpher/blob/release-notes/2.5.0/zh_CN.md)

Complete release notes covering all user-facing changes from **2.5.0 Alpha 1** through **2.5.0**.

Supported builds: Minecraft **1.20.1** (Fabric / Forge 47.3.0), **1.21.1** (Fabric / NeoForge), **26.1.2** (Fabric / NeoForge), **26.2** (Fabric / NeoForge), **26.3** (Fabric / NeoForge), and **26.4.x** (`26.4` & `26.4.1`, Fabric / NeoForge).

[Supported builds](#supported-builds) · [Platforms & formats](#platforms-and-formats) · [Core & animations](#core-and-animations) · [Cloud models & cache](#cloud-models-and-cache) · [Model cards & maid picker](#model-cards-and-maid-picker) · [Rendering & fixes](#rendering-and-fixes) · [Mod compatibility](#mod-compatibility) · [Notes](#notes)

<a id="supported-builds"></a>
## Supported builds

| Minecraft | Loaders | Java | Package suffix |
|---|---|---|---|
| `1.20.1` | Fabric, Forge 47.3.0 | 17 | `fa1.20.1`, `forge1.20.1` |
| `1.21.1` | Fabric, NeoForge | 21 | `fa1.21.1`, `neo1.21.1` |
| `26.1.2` | Fabric, NeoForge | 25 | `fa26.1.x`, `neo26.1.x` |
| `26.2` | Fabric, NeoForge | 25 | `fa26.2`, `neo26.2` |
| `26.3` | Fabric, NeoForge | 25 | `fa26.3`, `neo26.3` |
| `26.4`, `26.4.1` | Fabric, NeoForge | 25 | `fa26.4.x`, `neo26.4.x` |

<a id="platforms-and-formats"></a>
## New platform & format support

- **Minecraft 1.20.1 added**: Fabric and Forge 47.3.0 (JDK 17) are now supported alongside the five existing versions (12 loader targets in total).
- **Complete MXC scene, audio & config support**: Added `OGG_OPUS` container sound reassembly, author metadata/avatars, localized language files, GUI foreground/background textures, lossless same-tick multiple `sound_effects`, config `write_program` execution (`t.value=<v>;<write_program>`), and `.mxc` cloud upload registration across desktop, FCL, and SDL file pickers.
- **CPM & Blockbench runtime improvements**: Refined CPM/bbmodel runtime integration and transparent icon badges.
- **Modern CPM bridge (Minecraft 26.2 only)**: Added the host-side CPM Modern contract bridge (input projection, author/scene-unit pose conversion, tint/glow/hidden-bone flags, and per-entity `ModernSession` runtime wrapper). Other MC versions and full in-game `.cpmmodel`/`.cpmproject` routing/rendering are not part of this release yet.

<a id="core-and-animations"></a>
## Core runtime & animations

- **Upgraded to `spm-core 1.4.12`** (from `1.4.0` → `1.4.4` → `1.4.8` → `1.4.9` → `1.4.11` → `1.4.12`): Every artifact embeds all 19 pinned Core `1.4.12` modules, including `format-cpm` and `script-js`.
- **Single-source Core animation runtime**: Blockbench, Figura, and v3d animations evaluate directly through Core's `BbmodelAnimationSource` without baking duplicate keyframes back into host payloads, reducing memory usage while preserving lossless binary cache round-trips.
- **Lower memory & CPU overhead**:
  - Reduced allocations in Molang physics state snapshots, pose interpolation, and animation dependency analysis.
  - Added Molang script compile caching, reused compiled animation controller definitions, blending buffers, sparse track indexes, and world ribbon physics solvers; fewer temporary pose snapshots during catch-up frames.
  - Preserved ribbon physics state during same-model controller refreshes, and preserved timeline positions on mapped animations.
  - Moved animation analysis into Core with bounded memory and more selective prefetching.
- **Engine fallback loop closure & controller-managed actions fix**:
  - Closed looping phase cycles (`length * hz` as exact integers) for generated `run`, `walk`, `swim`/`fly`/`climb`/`climbing`, and `idle` fallback clips so wrapping back to `t = 0` never snaps limbs back to zero (fixes periodic 0.70 s leg/arm twitching during sprinting).
  - Host fallback no longer overwrites authored placeholder clips (e.g. empty `run` clips carrying `timeline` scripts) when an animation controller transition on `ctrl.<action>` already drives an alternate clip.

<a id="cloud-models-and-cache"></a>
## Cloud models & disk cache

- **Thumbnail-first browsing & prioritized selection**: Browse lists load only thumbnails/placeholders without downloading full models. Selecting a model re-checks access permissions and prioritizes the latest choice so late downloads never overwrite a newer selection.
- **Download queue**: Cards show live progress; expanding the download list provides pagination, transfer speed, cancellation, and retries. Up to 3 downloads run concurrently, and identical files share a single transfer.
- **Separated disk cache**: With disk caching enabled, manually chosen models are stored separately from automatically cached models. Model details let you inspect, refresh (preserving selection), or confirm deletion of cached copies.
- **Cache settings**: View retained counts and disk usage, open the cache folder, clean invalid files, or clear thumbnails (dedicated 128 MiB budget), manual models, and auto-cached models separately.

<a id="model-cards-and-maid-picker"></a>
## Model cards & maid model picker

- **Card previews & limits**:
  - Prioritized selected models over background previews, staggering local card warm-up in favor of hovered previews, dropping obsolete preview tasks before parsing, and reusing in-memory assemblies when switching back.
  - Unified preview clock and added `CardPreviewLimitMode`. Local models with a valid preview animation support limited preview up to 4,096 bones (fixes red bars on Plana's card); static option is explicitly labeled.
  - Fixed card preview clock/stillness and viewport framing; on Minecraft 1.21.1, cards respect the model's GUI lighting setting.
- **Responsive maid model picker**:
  - Separate local and cloud sections, separated preview and apply actions, confirmation dialog when restoring the original appearance (`×` button), and pop-out preview panel on narrow windows.
  - Added zoom control, touch-friendly previews, cached model thumbnail avatars (falling back to the user icon), and distinct icons for previously shared glyphs (import/file, category/create, apply/check, reload/refresh, up/back, sites/globe, cancel/close). Separated new-folder from open-folder.
  - Adjusted held-item positioning, sword detection, and fishing poses on maid models.
  - Updated translations across all 15 supported languages.

<a id="rendering-and-fixes"></a>
## Rendering & bug fixes

- **Unified paged `TEXEL_BUFFER` GPU skinning (`26.x`)**: Unified OpenGL and Vulkan bone storage on official Blaze3D/RenderPearl `TEXEL_BUFFER`, unified render rules, and added GLSL auto-expansion.
- **Consistent backface culling**: Kept backface culling behavior aligned across world, HUD, and preview rendering paths.
- **Minecraft 1.21.1 renderer option**: Preserved raw GL (`GpuRenderPath`) as the default GPU renderer while offering an opt-in switch (`-Dsm.1211.blaze3d=true`) to test Blaze3D OpenGL rendering.
- **Gameplay & HUD fixes**: Resolved reported issues covering rendering, bow/projectile animations, input handling, HUD rendering, and animation catch-up.

<a id="mod-compatibility"></a>
## Mod compatibility

- Aligned and completed **17 mod compatibility modules** across supported Minecraft versions (retaining the native `SlashBlade` bridge on `1.20.1`/`1.21.1` and pure-reflection bridges elsewhere; `TACZ` support updated across NeoForge `26.x` and Fabric).
- **Removed OptiFine support**.

<a id="notes"></a>
## Notes

- **Optional `.mxc` bytecode decoder**: The optional proprietary Semaweave decoder (`spm-local-decoder`) is external and never bundled in public artifacts; `.mxc` packs using bytecode programs emit diagnostics when it is absent.
- Choose the JAR matching your Minecraft version and loader (`26.4.x` covers `26.4` and `26.4.1`). Back up your worlds before updating.
