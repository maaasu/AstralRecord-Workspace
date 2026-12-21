# ManagementDB 設計

## 目的とデータ境界

`ManagementDB` は、ゲーム DB（`AstralRecord`）のリセットやキャラクター削除から独立して、プレイヤー識別・Web 認証・運営権限・ネットワーク設定・寄付台帳・建築チケット・リリース通知を長期保持する管理専用 DB です。本番・開発 API で共用し、通常運用で DB リセットを行いません。

- **保持対象**: プレイヤー基本識別・Web 管理権限（`dbo.player`）、Web 固定認証・試行記録・共通ログインコード・信頼済みブラウザ（`dbo.web_credential*`, `dbo.web_login_challenge`, `dbo.web_trusted_browser`）、ネットワーク設定・BAN・監査（`dbo.network_*`）、管理者編集の長期監査（`dbo.player_admin_edit_audit`）、寄付・Discord 連携（`dbo.donation*`）、[建築チケット](table-definitions/ManagementDB/dbo.builder.md)（Web/ゲーム共用、ワールド反映は Dev 限定）、リリース公開記録・通知送達（`dbo.release_note`, `dbo.release_notification_outbox`、本文正本は [リリースノート](../70_リリースノート/README.md)）、適用台帳（`dbo.schema_migration`）。全定義は [テーブル定義一覧](table-definitions/README.md#managementdb) と正本 [init.sql](table-definitions/ManagementDB/init.sql)（建築は [builder.sql](table-definitions/ManagementDB/builder.sql)）を参照。
- **各環境のゲーム DB で完結するもの**: レベル・所持品・キャラクター ID、特典の消費回数、防衛戦の開催・参加・報酬（[dbo.defense](table-definitions/AstralRecord/dbo.defense.md)）は各環境の `AstralRecord` 側で保持する。VIP の入場資格は本番の選択中アカウントを基準とし、Dev は [dbo.network_vip](table-definitions/AstralRecord/dbo.network_vip.md) を参照する。
- **リセット除外**: ゲーム DB / MasterDataDB / HistoryDB の再構築・リセット対象から必ず除外し、ゲーム DB 復元に連動して古い ManagementDB へ巻き戻さない。通常運用に全消去操作は設けない。

## 寄付履歴・累計配布の整合モデル

- **寄付台帳**: 寄付申請（`donation_request`）と承認済み円累計（`donation_ledger`）を `ManagementDB.dbo.player.player_uuid` に紐付け、承認遷移と同一トランザクションで累計を更新する。承認・実通貨付与・外部通知は本番のみで行い、Dev の試験残高は反映しない。`donation_entry_fingerprint` で二重計上を防止し、申請明細は暗号化して保持する（取消・否認時は再申請可能、返金・取消は元履歴を消さず関連記録で追跡）。
- **累計到達配布・通知**: `donation_grant` にアカウント UUID と到達額ごとの配布指示を先に確定し、固定メール ID でゲーム DB へ冪等配送する。本人通知は `donation_notification`、Discord 本人連携と暗号化トークンは `donation_discord_link` で管理する。詳細は [dbo.donation.md](table-definitions/ManagementDB/dbo.donation.md) および [DonationController.cs](../../20_api/AstralRecordApi/AstralRecordApi/Controllers/DonationController.cs) を参照。

## 接続と移行方針

- 本番・開発 API の `ConnectionStrings:Management` は同じ `ManagementDB` を指定する（Web のゲーム参照先を切り替えても、参加権限・BAN・ログインの参照先は変えない）。API 設定は [AstralRecord API](../../20_api/AstralRecordApi/README.md) を参照。
- 新規環境は [init.sql](table-definitions/ManagementDB/init.sql) と [builder.sql](table-definitions/ManagementDB/builder.sql) を正本とし、既存環境への差分適用はデータを保持する個別 SQL（`table-definitions/ManagementDB/migrations/`）を使用する。
- 事前照合・適用コマンド・導入手順は [ManagementDB 移行手順](../../60_tool/db/migrate-management/README.md) を参照する（既存ゲーム DB 再構築ツールは ManagementDB を対象にしない）。
- 旧 WebSiteDB・旧 `ManagementDB_Dev` は移行元として保全し、`dbo.schema_migration` により競合レコードの上書きや古い権限の再インポートを防止する。
