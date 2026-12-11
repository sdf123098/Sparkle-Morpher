# Sparkle's Morpher (SPM) — スパークルの変身器

> [English](README.md) | [中文](README_zh.md) | **日本語** | [한국어](README_ko.md)

**クライアント専用の Minecraft カスタムモデル MOD** です。カスタム 3D モデル、テクスチャ、アニメーション、効果音でキャラクターを着飾り、どの Minecraft サーバーでも、SPM を導入したプレイヤー同士でお互いのモデルを表示できます。

**SPM はクライアントに導入するだけで使えます。Minecraft サーバーへの SPM やプラグインの導入、設定変更は不要です。** マルチプレイのモデル共有には SPM Cloud を使用します。双方が同じ Cloud インスタンスに接続し、現在のゲームアカウントの本人確認と連携を行い、相手がアクセスできる Cloud モデルを選択してください。

**QQ:** 1104823534 | **Discord:** [Discord に参加](https://discord.gg/3KqK7USF39) | **Telegram:** [Telegram に参加](https://t.me/sparklemorpher) | **Patreon:** [cw/Soid211](https://www.patreon.com/cw/Soid211) | **Afdian:** [Micaftic](https://afdian.com/a/Micaftic)

[クイックスタート](#quick-start) · [マルチプレイ](#multiplayer) · [モデル形式](#model-formats) · [機能](#features) · [対応ビルド](#supported-builds) · [SPM Cloud](#spm-cloud) · [互換性](#compatibility) · [よくある質問](#faq) · [上流リポジトリ・謝辞](#credits)

<a id="quick-start"></a>
## クイックスタート

1. [Releases](https://github.com/sdf123098/Sparkle-Morpher/releases) から、**Minecraft のバージョンとローダー**に合うビルドをダウンロードします。対応ビルドは下の表を参照してください。
2. SPM の `.jar` をクライアントの `mods` フォルダーに入れます。Fabric ビルドには Fabric API も必要です。選んだリリースが追加の依存 MOD を要求する場合は、それらも導入してください。対応する Fabric または NeoForge のプロファイルで Minecraft を起動します。
3. ワールドまたはサーバーに入り、**Alt + Y** でモデルパネルを開きます。ローカルモデルをインポートするか Cloud モデルを選び、テクスチャや設定を選択します。**Z** でアニメーションホイールを開きます。キー割り当ては Minecraft の操作設定で変更できます。
4. 外観を共有するには、双方が**同じ Cloud インスタンス**を選び、ログインして現在のゲームアカウントを連携します。公開 Cloud モデルを選ぶか、自分のモデルをアップロードして公開してください。プライバシーモードが無効であることも確認します。相手の SPM クライアントが、アクセス可能なモデルを自動でダウンロードして表示します。

ローカルモデルの使用には Cloud の設定は不要です。ローカルへのインポートだけでは、モデルは自動でアップロード・共有されません。

<a id="multiplayer"></a>
## どのサーバーでもお互いのモデルを表示

SPM のモデル共有は Minecraft サーバーの MOD 構成から独立しています。バニラサーバー、プラグインサーバー、MOD サーバーのいずれでも、管理者に SPM の導入を依頼する必要はありません。

| 利用状況 | 表示結果 |
|---|---|
| 双方が SPM を導入し、同じ Cloud を使用し、ゲームアカウントの本人確認を完了して、アクセス可能な Cloud モデルを使用 | 各クライアントに相手のカスタムモデルとテクスチャが表示されます。対応するモデル設定やホイール/待機アクションも同期します。 |
| 相手が SPM を導入していない | 相手には通常の Minecraft の外観が表示されます。 |
| モデルをローカルにだけインポートした | ローカルで使用できますが、Cloud で自動共有されません。 |
| 異なる Cloud を使用、ゲームアカウントが未連携、またはモデルへのアクセス権がない | これらの条件を解決するまで、Cloud による外観共有は利用できません。 |

モデルリソースと外観の更新は **SPM クライアントと SPM Cloud** の間で送受信されます。Minecraft サーバーは引き続きゲーム処理を担当します。モデルの置き換えはクライアントの描画を変更するもので、サーバーのルール、当たり判定、権限は変更しません。

<a id="model-formats"></a>
## モデル形式

| 形式 | インポート対応 |
|---|---|
| `.ysm` | テクスチャとモデル付属アニメーションを含む YSM モデル。独立エンジン [spm-core](https://github.com/AIH-Interactive/spm-core) により解析・評価されます（`2.3.2` 以前のバージョンは OpenYSM/YSMParser ベース）。 |
| `.bbmodel` | Blockbench プロジェクトのキューブ/メッシュ、ボーン階層、テクスチャ、対応するアニメーション。 |
| `.zip` | 内容から YSM フォルダー、Blockbench モデルパック、Figura アバターパック、Bedrock モデルパックを判別します。 |
| Bedrock ジオメトリ | `.geo.json` / `geometry.json`。Bedrock パックには `.animation.json` ファイルや PNG テクスチャも含められます。 |
| `.gltf` / `.glb` | glTF モデルのローカルインポート。`.gltf` が参照する外部リソースも一緒に保存してください。 |

Figura パックではモデル・テクスチャ・音声を読み込み、[spm-core](https://github.com/AIH-Interactive/spm-core) の制限付き純 Java Lua 5.3 ランタイムで対応する `.lua` スクリプトを実行できます。形式のインポートに対応していても、元のアプリケーションの全機能を 1:1 で再現するとは限りません。Cloud へのアップロードと共有は、選択したインスタンスが対応する形式に依存します。

<a id="features"></a>
## 機能

- **カスタム外観：** プレイヤーモデルの置き換え、テクスチャの切り替え、モデルが提供する設定の調整。
- **アニメーションホイール：** Z でモデル付属アクションを選択。対応モデルではアニメーションコントローラー、`loop` / `once` / `hold` 再生、Molang 式を利用できます。
- **モデル音声：** モデル付属のボイスや効果音を再生。Opus 音声のデコードに対応します。
- **モデル管理：** ローカルファイル、フォルダー、URL からのインポート、モデルの閲覧、グループ分け、お気に入り登録。
- **Cloud モデルライブラリ：** 全モデル、最近使用、お気に入り、自分のモデル、公開モデルを閲覧できます。全モデルでは検索語なしでアクセス可能なモデルを一覧表示します。
- **追加のモデル対象：** 対応するエンティティ、乗り物、投射物にもカスタムモデルを使用できます。利用できる対象は、モデルと選択したビルドの連携機能に依存します。

<a id="supported-builds"></a>
## 対応ビルド

クライアントに合ったビルドを選んでください。Fabric と NeoForge は別々の配布ファイルです。

| ビルド | ローダー | Minecraft | Git ブランチ |
|---|---|---|---|
| Sparkle-Morpher-1.21.1 | Fabric + NeoForge | 1.21.1 | `1.21.1` |
| Sparkle-Morpher-26.1.2 | Fabric + NeoForge | 26.1.2 | `26.1.2` |
| Sparkle-Morpher-26.2 | Fabric + NeoForge | 26.2 | `main` |
| Sparkle-Morpher-26.3 | Fabric + NeoForge | 26.3 | `26.3` |

Minecraft 1.21.1 には Java 21、Minecraft 26.1.2 / 26.2 / 26.3 には Java 25 を使用します。依存関係は各リリースの要件に従ってください。一緒に遊ぶ場合は、Cloud プロトコルに互換性のあるビルドを使用してください。

<a id="spm-cloud"></a>
## SPM Cloud：公式またはセルフホスト

内蔵の公式 Cloud、またはコミュニティ/セルフホストのインスタンスに接続できます。**SPM Cloud は独立したモデル・同期サービスであり、Minecraft サーバー用 MOD ではありません。** 外観を共有したいプレイヤーは同じインスタンスを選んでください。

- ゲームアカウントでログインするか、Cloud アカウントでログインして現在のゲームアカウントを連携します。利用可能な認証サービスと登録方法は Cloud 運営者が管理します。
- 連携済みアカウントはログインを自動復元し、失敗時には間隔を空けて再試行できます。手動でログアウトすると、インスタンスを再選択するまで自動復元は停止します。
- アカウント、モデル、ゲームアカウントの連携はインスタンスごとに独立しています。インスタンスを切り替えてもライブラリや連携は移行しません。
- 非公開モデルが自動で公開されることはありません。一般的なマルチプレイで表示するには公開モデルを使用してください。非公開モデルを選ぶだけでは、他のプレイヤーにアクセス権は付与されません。

セルフホストについては、独立した [SPM Cloud Rust バックエンド](https://github.com/sdf123098/spm-cloud)と [English](https://github.com/sdf123098/spm-cloud/blob/main/README.md) / [中文](https://github.com/sdf123098/spm-cloud/blob/main/README_zh.md)のセットアップガイドを参照してください。Docker Compose、Linux ネイティブ、Windows ネイティブでの運用に対応します。カスタム認証ゲートウェイや複数の認証サービスは Cloud 運営者が設定します。これらは Cloud サービス側の設定であり、Minecraft サーバーの変更は不要です。

<a id="compatibility"></a>
## MOD 互換性

SPM には Better Combat、Curios、Create、Iris/Sodium、スキンレイヤー描画との連携があります。利用可否は Minecraft のバージョン、ローダー、他の MOD のバージョンに依存し、すべての組み合わせを保証するものではありません。SPM を使うためだけに、これらの任意連携 MOD を導入する必要はありません。

<a id="faq"></a>
## コマンド (2.4.2+)

すべてクライアント側で完結し、サーバーには何も送信しません。`/ysm` は `/spm` の別名です。

| コマンド | 内容 |
|---|---|
| `/spm` · `/spm status` | バージョン、現在のモデル、利用可能/読込済み数、互換・API 状態 |
| `/spm version` | SPM と公開 API のバージョン |
| `/spm model list` · `/spm model info <id>` · `/spm model set <id> [texture]` · `/spm model clear` | モデルの一覧・詳細・適用・解除 |
| `/spm texture list` · `/spm texture set <name>` | 現在のモデルのテクスチャ一覧・切り替え |
| `/spm anim list` · `/spm anim play <name>` · `/spm anim stop` | ルーレットアニメーションの一覧・再生・停止 |
| `/spm compat` | Punchy! / First-person Model / Carry On の検出状態 |
| `/spm api` | 登録済み拡張・アームプロバイダ・`ext.*` Molang の一覧 |
| `/spm diag on\|off` · `/spm reload` | 診断ログの切替・モデル再読み込み |

## 公開 API (2.4.2+)

`com.micaftic.morpher.api.SpmApi` が他 Mod 向けの正式な接続面です。クライアント初期化で呼び出してください。

- **一人称の腕** — `SpmApi.registerArmProvider(...)`。`claimsArm` が `true` なら SPM は独自の手を描かず、
  バニラの腕をあなたの Mod がアニメーションします（内蔵の Punchy! アダプタがこの方式）。
  `false` を返して `FirstPersonArmPose` に差分（回転は度、位置はモデルピクセル）を書き込めば、
  SPM の腕の上にカメラ揺れやリコイルを重ねられます。
- **Molang** — `registerMolangVariable("<owner>.<name>", supplier)` で `ext.<owner>.<name>`、
  `registerMolangFunction` で `ext.<owner>.<name>(x)` をモデルパックに公開します。
- **ライフサイクル** — `addModelListener(...)` で `onModelInstalled` / `onModelCleared`。
- **識別** — `registerExtension(...)` と `apiVersion()` / `isCompatible(required)`。

例外を投げた拡張はそのセッションだけ無効化され、レンダリングループは壊れません。

## CLI と MCP (2.4.2+)

`tools/spm-cli/spmcli.js`（依存なし Node）は復号済みのモデルプロジェクトを検査します。

```bash
node tools/spm-cli/spmcli.js inspect     <project-dir>
node tools/spm-cli/spmcli.js follow      <project-dir>   # 追従パーツの clip 検査
node tools/spm-cli/spmcli.js animations|controllers|bones <project-dir>
node tools/spm-cli/spmcli.js inspect --ysm model.ysm --parser YSMParser.exe
node tools/spm-cli/spmcli.js mcp                         # stdio MCP サーバー
```

MCP サーバーは `spm_inspect_project` / `spm_follow_report` / `spm_list_bones` /
`spm_list_animations` / `spm_list_controllers` を公開します。MCP クライアントには
`{"mcpServers":{"spm":{"command":"node","args":["tools/spm-cli/spmcli.js","mcp"]}}}` で登録できます。

## よくある質問

### Minecraft サーバーにも SPM が必要ですか？

不要です。カスタムモデルを表示したいクライアントに SPM を導入してください。Cloud が Minecraft サーバーから独立して外観共有を処理します。

### 双方が SPM を導入したのに、お互いのモデルが見えません。

同じ Cloud インスタンスへの接続、ログイン、現在のゲームアカウントの連携と本人確認、プライバシーモードの無効化を確認してください。ローカルにだけインポートしたモデルではなく、アクセス可能な Cloud モデルを使用し、Cloud の接続状態も確認します。セルフホストでアクションが同期しない場合は、バックエンドが現在のアニメーションプロトコルに対応しているかも確認してください。

### Cloud なしでも SPM を使えますか？

ローカルモデルは使用できます。Cloud によるマルチプレイ共有には正常な Cloud 接続が必要です。Cloud の停止時には、共有や新しいモデルのダウンロードが中断することがあります。

### 外部認証サービスを使えますか？

選択した Cloud インスタンスで有効な認証サービスを使い、現在のゲームアカウントの本人確認を行ってください。Minecraft サーバーのログイン方式だけでは、認証済みの Cloud 連携は作成されません。

### README の翻訳は同じ内容ですか？

英語、中国語、日本語、韓国語で、章の順序、導入手順、マルチプレイ共有の条件、ビルド一覧を統一しています。章 ID も共通なので、`#multiplayer` などのリンクはどの言語でも使用できます。どの翻訳を読んでも利用条件は同じです。

<a id="credits"></a>
## 上流リポジトリ・謝辞・ライセンス

### コアエンジンおよび上流ベース

- **コアランタイム（`2.4.0+`）：** 独立エンジン **[AIH-Interactive/spm-core](https://github.com/AIH-Interactive/spm-core)**（`1.0.0`、MIT）を採用。ホスト非依存の Java 17 + Rust SIMD ランタイムとして、モデル解析（`.ysm`、`.bbmodel`、`.geo.json`、`.gltf`/`.glb`、`.figura`、`v3d`）、アニメーション・Molang 評価、制限付き純 Java Lua 5.3 実行、CPU/SIMD スキニングを担います。
  - `spm-core` 自体はクリーンルーム実装であり、[YesSteveModel/YesSteveModel](https://github.com/YesSteveModel/YesSteveModel)（Apache-2.0、仕様参照のみ）、[AndreaFrederica/OhMyYesSteveModel](https://github.com/AndreaFrederica/OhMyYesSteveModel)（Apache-2.0、旧形式仕様・アルゴリズム由来記録・Apache-2.0 テストベクター）、[JannisX11/blockbench](https://github.com/JannisX11/blockbench)（GPL-3.0、仕様参照のみ）、[KhronosGroup/glTF](https://github.com/KhronosGroup/glTF)（CC-BY-4.0、仕様参照のみ）、[FiguraMC/Figura](https://github.com/FiguraMC/Figura)（LGPL-2.1 過去リビジョン、仕様参照のみ）の仕様を参照しています（詳細は `spm-core` 内の `provenance/allowed-sources.json` および `THIRD_PARTY_NOTICES.md` を参照）。
- **旧バージョンの上流系統（`2.3.2` 以下）：**
  - **[OpenYSM](https://github.com/OpenYSM)**（MIT）—— `<= 2.3.2` の基盤となったオリジナルの Minecraft カスタムモデル MOD コードベース（`2.4.0+` では OpenYSM / GeckoLib3 / Molang 関連の旧コードは完全に削除され、`spm-core` へ置き換えられました）。
  - **[OpenYSMDev/YSMParser](https://github.com/OpenYSMDev/YSMParser)**（MIT）および **[OpenYSMDev/openysm.cpp](https://github.com/OpenYSMDev/openysm.cpp)**（MIT、旧フォーク [sdf123098/openysm.cpp](https://github.com/sdf123098/openysm.cpp)）—— `<= 2.3.2` で使用していた旧パーサーおよび C++ ネイティブ高速化ライブラリ（`2.4.0+` では `spm-core` に移行）。
- **関連・リソースリポジトリ：**
  - Cloud バックエンド：**[sdf123098/spm-cloud](https://github.com/sdf123098/spm-cloud)**
  - デフォルトモデルライブラリ：**[sdf123098/YSM-Model](https://github.com/sdf123098/YSM-Model)**

### ライセンス

SPM は **[MIT ライセンス](LICENSE)** で提供されます。SPM `2.4.0+` の独自コード、UI、GPU/Blaze3D ブリッジ、Cloud/Peer クライアント、シェーダー、ブランド素材はすべて MIT です。コアランタイム [`spm-core`](https://github.com/AIH-Interactive/spm-core) も MIT です（`verification/src/test/resources/ysm/` 配下の合成テストベクターのみ上流 Apache-2.0 の原文として Apache-2.0 を維持）。本リポジトリに同梱される `org.concentus`（Opus/SILK 音声、BSD 3-Clause）と `org.gagravarr`（Ogg コンテナ、Apache-2.0）はサードパーティコードであり、それぞれの上流ライセンスを保持します。コンポーネント別の対応表は [NOTICE](NOTICE) を参照してください。モデルリソースには各作者のライセンスと利用条件が適用されます。
