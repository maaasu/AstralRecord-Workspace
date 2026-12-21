# 00.meta（運用メタ情報）

`40_filebase/` 配下のディレクトリ採番と分類基準を定めます。読み込みパスの正本は [`config.yml`](../config.yml)、共通の作業規則は [作業ルール](../docs/作業ルール.md) を参照します。

## 基本方針

- 並び順と分類は **2桁の番号プレフィックス + ドット** で統一します（例: `10.features.item`）。
- 番号は帯域で役割を分離します。
  - `00`: `meta`（運用メタ情報）
  - `05–69`: `features`（機能単位のコンテンツマスタ。例: `05.features.mail`, `09.features.guide`, `10.features.item`, `20.features.class`, `40.features.mob`, `65.features.dungeon`）
  - `70–90`: `shared`（複数機能から参照される共通定義。例: `70.shared.buff`, `75.shared.status`, `76.shared.tag`, `80.shared.loot`, `85.shared.recipe`, `90.shared.progression_preset`）
  - `95`: `design`（実行時に読み込まない設計用データ。例: `95.design.game_flow`）

## 追加時の判定

- 機能追加の単位で増やすコンテンツか → `features`（`05–69`）
- 複数の機能・カテゴリから共通参照する定義か → `shared`（`70–90`）
- 実行時に読み込まず設計・検証のみで扱う図や資料か → `design`（`95`）
- 一時作業や試作ファイルは `40_filebase/` 配下に置かず、リポジトリの作業領域で扱います。
