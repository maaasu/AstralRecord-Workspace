# Database 設計書

このディレクトリは AstralRecord の SQL Server 設計書を扱う。  
詳細なテーブル定義は `table-definitions/` に置き、ここでは DB ごとの目的、境界、運用フローを整理する。

## 対象 DB

| DB | 役割 | 詳細 |
|:--|:--|:--|
| `AstralRecord` | プレイヤー、アカウント、インベントリ、装備個体などの動的データ | [[テーブル定義一覧]] |
| `MasterDataDB` | `40_filebase` 由来の静的マスタデータを API 配信用に保持する DB | [[MasterDataDB設計]] / [[テーブル定義一覧]] |
| `HistoryDB` | ログイン/ログアウトなどの履歴データを保持する DB | [[テーブル定義一覧]] |
| `ManagementDB` | ゲームリセットから独立してプレイヤー識別・運営情報を長期保持する DB | [[ManagementDB設計]] |
| `WorldPlacementDevDB` / `WorldPlacementDB` | 編集用 / チャンネル配信用の現行ワールド配置。起動時の自動作成・同期なし | `table-definitions/WorldPlacementDB/` |

## 基本方針

- 動的データ、静的マスタデータ、履歴データは DB を分離する。
- filebase YAML は編集・レビューの正本、MasterDataDB は API が常時参照する配信用データストアとする。
- 履歴データは `HistoryDB` に保存し、`AstralRecord` DB へ直接テーブルを追加しない。
- プレイヤーUUID単位の運営情報は `ManagementDB` に長期保持し、ゲームリセット・キャラクター削除から独立させる。Web管理権限をゲーム側permissionから判定しない。
- ManagementDBは通常リセットしない。寄付申請・承認累計・アカウント別配布台帳・Discord本人連携も同DBで保持する。詳細は [[ManagementDB設計]]。
- API 起動時または Seeder API 実行時に filebase を読み、MasterDataDB へ upsert する。
- Plugin は DB へ直接接続せず、AstralRecord API 経由でデータを操作する。

## 削除済みデータの保持

ゴミ箱・NPC売却の確定、進行プリセットで不要になる装備の確定は、所持品の変更と同じスナップショットで API に送る。キャラクター削除とキャラクター複製による上書きでは、旧所有データの論理削除時に日時を記録する。装備個体、ペット個体、所持品行、装備プリセット枠は `deleted_at` を UTC で保持する。

API の `ItemRetention` は、起動後と `SweepIntervalMinutes`（既定60分）ごとに、`RetentionDays`（既定30日）を過ぎたデータを `BatchSize`（既定200件）単位で削除する。各周期の上限は `MaxBatchesPerSweep`（既定10バッチ）。期限切れの Web ログインコードは既存の `expires_at` を基準にする。`Enabled` で掃除処理を制御できる。

有効な所持品・装備プリセット・配送・売買やペットの系譜で必要な個体は保つ。メールの既読・削除状態やマーケットの取引記録、操作 ID による再送確認用台帳には、それぞれの機能の保持条件が適用される。日時が不明な既存の削除済み行は `deleted_at` を空のまま保持する。装備の廃棄が確定した時点で参照元に日時なしの削除済みプリセット枠が残っている場合は、その時点から枠の保持期間を数える。マイグレーション後に全 API インスタンスを更新してから、プラグインを更新する。

## ドキュメント一覧

1. [[MasterDataDB設計]]
2. [[MasterDataDBテーブル一覧]]
3. [[MasterDataDB同期フロー]]
4. [[テーブル定義一覧]]

## 更新ルール

- DB / テーブルを追加・変更した場合は `table-definitions/<DB>/` と `<DB>/init.sql` を更新する。
- API の DTO / Entity / Repository を変更した場合は、呼び出し元と対応するDB定義への影響を確認する。
- filebase YAML スキーマを変更した場合は `40_filebase/` 配下の `docs.*.YAMLスキーマ定義.md` と Seeder の変換仕様を更新する。
- `dbo.account` を参照するテーブル、外部キー、またはアカウント専用データを追加・変更した場合は、アカウント削除 API の削除対象・履歴保持区分・トランザクション処理を同時に見直し、必要な修正を入れる。履歴または他アカウントと共有する記録は削除済みアカウントを参照したまま保持する。
