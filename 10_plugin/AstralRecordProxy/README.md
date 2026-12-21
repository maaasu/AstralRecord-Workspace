# Proxy・Lobby の参加設定

通常の参加条件、管理者、チャンネル、定員、Discord 通知は Web の「ネットワーク設定」（`/Admin/Network`）で管理します。Proxy は API から設定を読み取り、ログインと移動先の参加可否を API に問い合わせます。Lobby も同じ API で判定します。Lobby の Dev 用 API は稼働情報の取得に使います。

## 初期化と移行

- 起動前に既存の Web 管理者がログインできることを確認し、ロビーと各参加先の ID、管理者、参加可能な役職、定員を Web で保存します。初回は既存の管理セッションを保持してください。完全新規環境で管理者がログインできない場合は、運用担当者が API の初期登録手順を先に実施します。
- 既存の管理設定は上書きしません。設定の未登録・チャンネル不明・入場拒否時には参加できません。API 更新時は参加判定に `settingsInitialized` と `channelKnown` が含まれることを確認してください。
- 旧 Proxy の `serverAuthorityUsers`、`routing.devMinPermission`、`api.authoritySyncKey`、旧 Lobby の `selector.devEntry.minPermission` は削除できます。旧 Proxy の初回取り込み用チャンネル一覧、定員、通知設定も読み込みません。
- 接続先を示す `routing` と `selector`、共通 API の認証、Dev の稼働情報取得用の設定、サーバー固有 ID は維持します。API 側の初期登録用キーは別管理です。
- [ネットワークビルド](../../60_tool/deploy/network-plugins/README.md)で Proxy と Lobby の両方を更新します。既存のゲームサーバーでも各環境の API による再判定が行われます。
