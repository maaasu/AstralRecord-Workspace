# MasterDataDB 設計

## 1. 目的と責務境界

`MasterDataDB` は、`40_filebase` の YAML / JSON マスタを検証・正規化して SQL Server に保持し、AstralRecord API から配信するための専用 DB です（本番・開発で DB を分離）。

| 層 | 責務 |
|:--|:--|
| `40_filebase` | 人が編集・レビューするマスタデータの正本（定義一覧は [config.yml](../../../40_filebase/config.yml)） |
| Seeder（API） | `40_filebase` を検証・正規化し、差分を `MasterDataDB` へ upsert・参照整合性を検証する（[MasterDataSeeder.cs](../../../20_api/AstralRecordApi/AstralRecordApi/Services/MasterDataSeeder.cs)） |
| `MasterDataDB` | 検索キーと正規化済み JSON ペイロード、参照関係、投入実行履歴を保持する |
| API / 利用側 | `MasterDataDB` から必要単位でマスタを配信し、ゲームサーバー・Web が利用する（エンドポイント・キャッシュ・認可は [AstralRecord API](../../../20_api/AstralRecordApi/README.md) を参照） |

- 動的データ（所持品・キャラクター進行・装備個体など）は `AstralRecord` DB に置き、`MasterDataDB` へ含めない。

## 2. テーブル構成と正本 DDL

DDL の正本は [table-definitions/MasterDataDB/init.sql](../table-definitions/MasterDataDB/init.sql) です。

| テーブル | 主キー | 役割 | 定義 |
|:--|:--|:--|:--|
| `dbo.master_data_source` | `source_id` | `40_filebase/config.yml` の source 定義 | [dbo.master_data_source.md](../table-definitions/MasterDataDB/dbo.master_data_source.md) |
| `dbo.master_data_entry` | `entry_id` | マスタ本体 JSON（`payload_json`）と検索キー | [dbo.master_data_entry.md](../table-definitions/MasterDataDB/dbo.master_data_entry.md) |
| `dbo.master_data_reference` | `reference_id` | マスタ間の `ref:` 参照関係と逆引き | [dbo.master_data_reference.md](../table-definitions/MasterDataDB/dbo.master_data_reference.md) |
| `dbo.master_data_seed_run` | `seed_run_id` | 起動時・Seeder API 実行の監査履歴 | [dbo.master_data_seed_run.md](../table-definitions/MasterDataDB/dbo.master_data_seed_run.md) |

## 3. スキーマ方針（薄正規化 + JSON ペイロード）

item・equipment・mob・recipe・loot 等の構造差が大きいため、検索・一意性・参照検証に必要な列だけを RDB 化し、マスタ本体は `payload_json` で保持します。

- **一意性**: 有効レコード（`is_deleted = 0`）は `master_type + master_id` および `source_file_path` で一意。`category` / `type` は検索補助であり一意キーに含めない。
- **論理削除と Tombstone**: `40_filebase` から削除された定義は物理削除せず `is_deleted = 1` とし、補償処理等での過去参照を保持する。
- **主要列の複製**: `schemaVersion` → `schema_version`、`id` → `master_id`、`category` → `category`、`type` → `type`、`name` → `display_name`、`ref:` 参照 → `dbo.master_data_reference` へ正規化する。
- **`master_type` と `source`**: `40_filebase/config.yml` の `database` / `referenceResolver` に従う（`item`, `enchant`, `set_effect`, `class`, `skill`, `mob`, `mob_spawner`, `gathering`, `gathering_spawner`, `fishing_fish`, `fishing_area`, `fishing_rules`, `world`, `dungeon`, `mail`, `guide`, `shop`, `pet`, `buff`, `loot.pool`, `loot.table`, `recipe`）。

## 4. 同期・検証の基本フロー

1. `master_data_seed_run` に `RUNNING` を記録し、`40_filebase/config.yml` に基づき対象 source のファイルを列挙する。
2. 各ファイルを検証・正規化し、`source_file_hash` に差分がある entry のみ `master_data_entry` を upsert し、`master_data_reference` を入れ替える。
3. 削除済みファイルを論理削除（`is_deleted = 1`）し、必須参照（`is_required = 1`）の未解決を検証する（組み込み通貨 `item:99a00008` および互換 ID `item:astrald` は Filebase 未登録でも解決済み扱い）。
4. 全検証成功時に `SUCCEEDED`、失敗時（構文エラー・必須参照未解決・DB 障害）は `FAILED` として記録する。手動再投入とリロード運用は [master-data-reload](../../../60_tool/deploy/master-data-reload/README.md) を参照。
