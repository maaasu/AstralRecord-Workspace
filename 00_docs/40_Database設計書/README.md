# Database 設計書

このディレクトリは AstralRecord の SQL Server 設計書を扱う。  
詳細なテーブル定義は `table-definitions/` に置き、ここでは DB ごとの目的、境界、運用フローを整理する。

## 対象 DB

| DB | 役割 | 詳細 |
|:--|:--|:--|
| `AstralRecord` / `AstralRecord_Dev` | 環境別のキャラクター、所持品、残高、メール、防衛戦の進行と報酬 | [[テーブル定義一覧]] |
| `MasterDataDB` / `MasterDataDB_Dev` | 本番は `40_filebase`、開発は `40_filebase-dev` から取り込む配信用マスタ | [[MasterDataDB設計]] / [[テーブル定義一覧]] |
| `HistoryDB` / `HistoryDB_Dev` | 環境別のログイン、取引、攻略などの履歴 | [[テーブル定義一覧]] |
| `ManagementDB` | 共通の本人識別、Web 認証、参加条件、BAN、寄付台帳、公開・通知記録 | [[ManagementDB設計]] |
| `WorldPlacementDB` / `WorldPlacementDevDB` | 本番配信用と開発編集用の座標・表示設定。地形は各環境のワールドファイルに保存 | [ワールド配置の移行](../../60_tool/db/world-placement/README.md) |

## 基本方針

- 上表は移行後の構成。Dev に本番の DB 一式を複製しない。動作検証には架空のプレイヤーを使い、認証情報・IP 履歴・寄付明細・実残高を持ち込まない。
- filebase YAML は編集・レビューの正本、MasterDataDB は API が常時参照する配信用データストアとする。
- 履歴データは `HistoryDB` に保存し、`AstralRecord` DB へ直接テーブルを追加しない。
- プレイヤーUUID単位の運営情報は `ManagementDB` に長期保持し、ゲームリセット・キャラクター削除から独立させる。Web管理権限をゲーム側permissionから判定しない。
- ManagementDBは通常リセットしない。寄付申請・承認累計・アカウント別配布台帳・Discord本人連携も同DBで保持する。詳細は [[ManagementDB設計]]。
- API 起動時または Seeder API 実行時に filebase を読み、MasterDataDB へ upsert する。
- Plugin は DB へ直接接続せず、AstralRecord API 経由でデータを操作する。

## 初回切替と復旧

1. [運営データの事前照合](../../60_tool/db/migrate-management/README.md)を実施する。権限差や未配達記録があれば移行を止め、管理者が正本と差分の扱いを確認する。
2. 無人・受付停止を確認し、API・Web・ゲームの書き込みを止める。各 DB、旧 SQLite、ワールド、設定、Data Protection の鍵、リリースノートの原本と版の紐付け、Git 管理外の `60_tool/deploy/_shared/runs/releases/` を同時点で退避し、隔離環境で復元を確かめる。
3. 事前照合を再実行し、運営 DB 統合 → [建築チケット移行](../../60_tool/db/builder-migration/README.md) → [ワールド配置の取り込み](../../60_tool/db/world-placement/README.md) の順で検証する。新規構築時も `ManagementDB/init.sql` の後に [builder.sql](table-definitions/ManagementDB/builder.sql) が必要。
4. [本番配布](../../60_tool/deploy/maintenance/README.md)の前に、Dev と Prod の配置先、VIP ビューの読取権限、共通認証、通知・特典の未処理件数を確認する。完了前に利用者を受け入れない。失敗時は受付を止めたまま DB・ファイル・設定・プログラムを同時点に戻す。配布ツールのファイル復旧だけでは DB は戻らない。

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
