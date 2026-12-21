# ManagementDB設計

## 目的と境界

`ManagementDB` はプレイヤー識別・運営上の権限などを半永久的に保持する管理DB。Webサイトやゲーム内キャラクターの寿命から独立し、通常運用でDBリセットを行わない。

- 現在の実装: `dbo.player`（UUID単位のプレイヤー情報とWeb管理フラグ）、`dbo.schema_migration`（適用済み移行台帳）、`dbo.network_settings`（ネットワーク設定）、`dbo.network_ban`（ユーザーBAN）、`dbo.network_management_audit`（設定・BAN更新監査）、`dbo.web_trusted_browser`（信頼済みブラウザの失効可能トークン）。
- 防衛戦の開催・参加・報酬は各環境のゲーム DB で完結させる。旧管理 DB の防衛戦データは同じ環境にだけ移し、既に配送した報酬を再発行しない。
- Web の一時ログインコードは Dev・Prod 共通。リリースノート本文は [Markdown](../70_リリースノート/README.md) を正本とし、公開記録・通知の送達状態は共通管理 DB で保持する。
- [建築チケット](table-definitions/ManagementDB/dbo.builder.md)は Web とゲームで共有し、ワールドへの反映は Dev に限定する。アップロード専用の図面保管先は別途退避する。
- VIP の入場資格は本番の選択中アカウントを基準とする。Dev は [有効期限の参照用ビュー](table-definitions/AstralRecord/dbo.network_vip.md)を使う。特典の消費回数は各ゲーム DB で管理する。
- ゲームデータの正本は引き続き`AstralRecord`。レベル・所持品・キャラクターIDはManagementDBへ複製しない。
- Web固定ログインID・パスワードハッシュ・Cookie失効版・ID単位の失敗試行回数はManagementDBに保持し、ゲームDBのリセット後も残す。
- ゲームDB・MasterDataDB・HistoryDBのリセット、再構築、アカウント削除からManagementDBを除外する。全DB列挙や名前prefixによる一括削除へ含めない。
- 更新はデータを保持する個別migrationで行う。DBごとのバックアップと復元手順を管理し、ゲームDB復元に連動して古いManagementDBへ戻さない。
- 特別なデータ訂正・削除が必要な場合は個別に対象と理由を確認する。通常の運営操作に全消去を設けない。

## 寄付履歴と累計配布

寄付履歴は`donation_request`、承認済み円累計は`donation_ledger`へ保存する。累計は承認遷移と同一トランザクションで更新し、ゲームDBへ外部キーを張らない。

- 各寄付を固有ID、プレイヤーUUID、申告/承認金額（円）、受付・確定日時、支払い明細で記録する。明細は機密情報として扱い、ログ・テストデータには転記しない。
- 関連付けは`ManagementDB.dbo.player.player_uuid`とする。キャラクターID、ゲームDBのuser行、MCIDには依存させない。
- 同じ決済通知の再送で二重計上しない一意性を設ける。返金・取消は元履歴を消す代わりに関連記録として追跡可能にする。
- 累計は承認額だけを円単位で加算する。返金操作は今回の実装範囲外。
- ゲームデータが削除・リセットされた状態でも、UUIDで過去の寄付履歴と累計を参照できるようにする。

`donation_entry_fingerprint`は未完了・承認済み明細の再利用を拒否する。否認は受領前のみで累計に加算しない。取消・否認後は明細を再申請できる。承認・実通貨の付与と外部通知は本番だけで行う。Dev の試験用残高や消費は本番に加算・反映しない。

`donation_grant`はアカウントUUIDと累計到達額ごとの配布指示。先にManagementDBへ確定し、固定メールIDでゲームDBへ配信してから配信済みにする。通信障害後も同じメールIDで再試行する。ゲームDBのみの初期化後は新規アカウントUUIDへ累計分を配信し、既存UUIDの復元では再配布しない。ManagementDBも初期化した場合は寄付情報が完全リセットとなる。

`donation_notification`はユーザー本人への申請額・否認理由・配信完了通知、`donation_discord_link`は本人IDと公式サーバー参加の検証結果・暗号化OAuthトークンを保存する。詳細は[DonationController](../../20_api/AstralRecordApi/AstralRecordApi/Controllers/DonationController.cs)と[テーブル定義](table-definitions/ManagementDB/dbo.donation.md)。導入時は[寄付とDiscord連携の配置](../../60_tool/db/migrate-management/README.md#寄付とdiscord連携の配置)を参照する。

## 接続と移行

- 両 API の `ConnectionStrings:Management` は同じ `ManagementDB` を指定する。Web のゲーム参照先を変更しても、参加権限・BAN・ログインの参照先は変えない。
- [移行手順](../../60_tool/db/migrate-management/README.md)に沿い、変更前に UUID 別のロール・旧権限・BAN、寄付と配送記録を照合する。差異があれば停止し、権限の合算、重複付与、未確認の上書きを行わない。旧 `ManagementDB_Dev` は移行元として保全する。
- 新規環境では`table-definitions/ManagementDB/init.sql`を適用する。
- 既存環境へネットワーク管理を導入する場合は、API配置前に`table-definitions/ManagementDB/migrations/20260916_managed_network_and_bans.sql`を適用する。既存playerと権限を保持し、専用ロックと台帳で再適用を無処理とする。3DB用db-migrateの対象ではないため、[ネットワーク運用手順](../../60_tool/db/migrate-management/README.md#ネットワーク管理の初回導入)の明示適用・スキーマ確認を必須とする。
- 既存環境へWeb固定認証を導入する場合は、API配置前に`table-definitions/ManagementDB/migrations/20260917_web_credentials.sql`を適用する。認証情報は`dbo.player`から独立したUUID主キー表であり、ゲーム側テーブルへ外部キーを張らない。
- 既存環境へ信頼済みブラウザを導入する場合は、API配置前に`table-definitions/ManagementDB/migrations/20260920_trusted_admin_browser.sql`を適用する。トークン本体は保存せず、認証情報のセッション世代と最後の管理画面利用日時を保存する。
- 旧WebSiteDBから移行する場合は、APIの書込みを停止し、init適用後に`migrations/20260915-import-website.sql`を適用、件数・UUID・MCID・管理者フラグ・ログイン日時を照合してから新APIへ切り替える。
- 移行はUUIDと管理者フラグを保持する。競合する既存管理レコードは上書きせず停止。適用済み台帳により古いWeb権限を再インポートしない。
- 旧WebSiteDBは移行元として保持し、自動削除しない。切替後の正本はManagementDBだけであり、旧DBを再び書込み先へ戻す際は切替後の差分を別途扱う。
- 既存のゲームDB再構築ツールにManagementDBを追加しない。
