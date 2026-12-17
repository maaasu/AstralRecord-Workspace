# dbo.skilltree_server_runtime

各ゲームサーバーが実際にロードして公開しているスキルツリー世代とsessionを保持する一行台帳です。

| カラム | 説明 |
|:--|:--|
| `server_id` | サーバー識別子（主キー） |
| `server_session_id` / `server_started_at_utc` | 起動sessionと旧boot遅延registerを拒否する単調fence |
| `plugin_version` / `compatibility_version` | 実行Pluginの互換性情報 |
| `definition_generation_id` | 成功して公開した定義世代 |
| `ready` / `last_seen_utc` | 準備完了とheartbeat最終時刻 |
| `web_server_boost_ready` | Web購入サーバーブーストの受付準備完了（未通知の旧版や再起動直後は `0`） |

reload失敗時は新世代・readyを更新しない。heartbeat TTLを越えた行は現在世代の保証に使わない。

`publication_revision`は同一boot内の単調な公開番号。新世代より古い登録の遅延到着を拒否する。対応互換性は従来単件の`skilltree-operation-v1`と一括対応の`skilltree-operation-v2`。BATCHの受付・claimはv2だけを許可する。runtimeとaccount leaseの有効期限は45秒。
