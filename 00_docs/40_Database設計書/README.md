# Database 設計書

AstralRecord の SQL Server 設計書です。各 DB の目的・データ境界・更新ルールをここで管理し、個別のテーブル定義と正本 SQL（`init.sql` / `migrations/`）は [テーブル定義一覧](table-definitions/README.md) に集約します。

## 対象 DB

| DB | 役割 | 詳細 |
|:--|:--|:--|
| `AstralRecord` / `AstralRecord_Dev` | 環境別のプレイヤー、アカウント、所持品、残高、メール、装備個体、防衛戦の進行と報酬 | [テーブル定義一覧](table-definitions/README.md#astralrecord) |
| `MasterDataDB` / `MasterDataDB_Dev` | 本番は `40_filebase`、開発は `40_filebase-dev` から取り込む配信用マスタ | [MasterDataDB 設計](master-data/MasterDataDB設計.md) · [テーブル定義一覧](table-definitions/README.md#masterdatadb) |
| `HistoryDB` / `HistoryDB_Dev` | 環境別のログイン、取引、攻略などの履歴データ | [テーブル定義一覧](table-definitions/README.md#historydb) |
| `ManagementDB` | 本番・開発共通の本人識別、Web 認証、参加条件、BAN、寄付台帳、建築チケット、公開・通知記録 | [ManagementDB 設計](ManagementDB設計.md) · [テーブル定義一覧](table-definitions/README.md#managementdb) |
| `WorldPlacementDB` / `WorldPlacementDevDB` | 本番配信用と開発編集用の座標・表示設定（地形は各環境のワールドファイルに保存） | [テーブル定義一覧](table-definitions/README.md#worldplacementdb) |

## 基本方針

- Dev に本番の DB 一式を複製しない。動作検証には架空のプレイヤーを使い、認証情報・IP 履歴・寄付明細・実残高を持ち込まない。
- `40_filebase` の YAML / JSON を編集・レビューの正本とし、`MasterDataDB` は API が常時参照する配信用データストアとする。
- ゲームサーバー（Minestom 等）および Web は SQL Server へ直接接続せず、[AstralRecord API](../../20_api/AstralRecordApi/README.md) 経由でデータへアクセスする。
- プレイヤー UUID 単位の運営・Web 認証・寄付・BAN 情報は `ManagementDB` で長期保持し、ゲームリセットやアカウント削除から独立させる。Web 管理権限をゲーム側 permission から判定しない。
- 装備個体・ペット個体・所持品行・装備プリセット枠の論理削除は `deleted_at`（UTC）で保持し、有効な参照・系譜・監査台帳を保ったまま API 側の定期スイープ（設定・実装は [AstralRecord API](../../20_api/AstralRecordApi/README.md) を参照）で期限経過分を削除する。

## DB 運用・移行ツールの参照先

migration の適用、再構築、リセット、初回切替（事前照合 → 運営 DB 統合 → 建築チケット移行 → ワールド配置取り込み）・復旧の実行手順は `60_tool/db/` および `60_tool/deploy/` を正本とします。

- ゲーム DB / HistoryDB migration: [migrate-game](../../60_tool/db/migrate-game/README.md) · [migrate-history](../../60_tool/db/migrate-history/README.md)
- ManagementDB 移行・統合・事前照合: [migrate-management](../../60_tool/db/migrate-management/README.md)
- 建築チケット移行 / ワールド配置管理: [builder-migration](../../60_tool/db/builder-migration/README.md) · [world-placement](../../60_tool/db/world-placement/README.md)
- DB 再構築 / リセット / 本番配布: [rebuild](../../60_tool/db/rebuild/README.md) · [reset-keep-notes](../../60_tool/db/reset-keep-notes/README.md) · [maintenance](../../60_tool/deploy/maintenance/README.md)

## 更新ルール

- テーブルを追加・変更した場合は `table-definitions/<DB>/` の定義 Markdown と正本 `<DB>/init.sql`（新規構築時は `ManagementDB/builder.sql` も含む。既存環境向けは `migrations/*.sql`）を同時に更新する。
- API の DTO / Entity / Repository を変更した場合は、対応する DB 定義および呼び出し元への影響を確認する。
- `40_filebase` のスキーマを変更した場合は、該当 `docs.*.YAMLスキーマ定義.md` と Seeder 変換仕様を合わせて更新する。
- `dbo.account` を参照するテーブル・外部キー・アカウント専用データを追加・変更した場合は、アカウント削除 API の削除対象・履歴保持区分・トランザクション処理も同時に確認する（履歴や他アカウント共有記録は削除済みアカウントを参照したまま保持する）。
