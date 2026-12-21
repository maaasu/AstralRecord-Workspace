# Proxy・Lobby の参加設定

参加条件、管理者、チャンネル、定員、Discord 通知は Web の「ネットワーク設定」（`/Admin/Network`）で一元管理します。Proxy と Lobby はどちらも共有 API へ問い合わせてログインおよび移動先の参加可否を判定します。Lobby の Dev 用 API は稼働情報の取得に使用します。

## 初期設定と運用ルール

- Proxy / Lobby の設定ファイルには、接続先ルーティング（`routing` / `selector`）、共通 API 認証、Dev 稼働情報取得設定、サーバー固有 ID のみを保持します。
- 起動前に Web 管理者がログインし、ロビーと各参加先の ID・管理者・参加可能ロール・定員を保存してください（完全新規環境で管理者がログインできない場合は、運用担当者が API の初期登録手順を先に実施します）。
- 既存の管理設定は起動時に上書きしません。設定未登録・チャンネル不明・入場拒否時は参加をブロックします（API の参加判定応答は `settingsInitialized` と `channelKnown` を返します）。
- ビルドと配置は [ネットワーク Plugin のビルド](../../60_tool/deploy/network-plugins/README.md) を参照してください。
