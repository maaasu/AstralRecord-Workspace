# mail YAML スキーマ定義

配信メールの本文・表示アイコン・公開期間・既読時報酬を定義します。プレイヤー別の既読・削除状態は別途永続化し、本マスタ自体は削除しません。設計方針は [Mail 設計](../docs/feature/05-mail.md)、実例は [`v1.welcome_mail.yml`](v1.welcome_mail.yml) を参照してください。

## スキーマ定義

| Field | Type | Required | Description |
|:---|:---|:---|:---|
| `schemaVersion` | number | yes | スキーマバージョン（現在は `1`） |
| `id` | string | yes | メール ID（ファイル名 `v1.<id>.yml` と一致） |
| `icon` | string | yes | Minecraft `Material` 名（無効時は `PAPER` にフォールバック） |
| `iconTexture` | string | no | `icon: PLAYER_HEAD` 時の Base64 `textures` 値（省略時は添付アイテムの有効ヘッドテクスチャを利用） |
| `title` | string | yes | メール題名 |
| `body` | string | yes | メール本文（改行は `\n`） |
| `publishFrom` | ISO-8601 datetime | yes | 公開開始日時 |
| `publishTo` | ISO-8601 datetime/null | no | 公開終了日時（`null` で無期限） |
| `firstLoginOnly` | boolean | no | 初回ログイン時のみ配信するか（既定 `false`） |
| `receiveOnRead` | boolean | yes | 未読メールを既読化したときに `rewards` を付与するか |
| `rewards` | array | no | 報酬アイテム一覧 |

### rewards

| Field | Type | Required | Description |
|:---|:---|:---|:---|
| `itemId` | string | yes | アイテムマスタ ID |
| `category` | string | yes | アイテムカテゴリ（例: `material`, `currency`, `equipment`, `rune`） |
| `amount` | number | yes | 付与数 |
