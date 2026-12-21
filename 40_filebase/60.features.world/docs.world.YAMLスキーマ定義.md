# WorldMasterData YAML スキーマ定義

ワールド定義の静的マスタです。演出・オーバーワールド転送 GUI・ワールド運用仕様は [World 設計](../docs/feature/60-world.md)、実例は [`v1.central_base.yml`](v1.central_base.yml)・[`v1.arneria_island.yml`](v1.arneria_island.yml) を参照してください。

## スキーマ定義

| キー | 型 | 必須 | 説明 |
|:---|:---|:--:|:---|
| `schemaVersion` | Integer | ○ | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | ワールドマスタ ID |
| `displayName` | String | ○ | 表示名 |
| `worldType` | String | ○ | ワールド種別（`HUB` / `BASE` / `OVERWORLD` / `DUNGEON` / `BOSS_FIELD`） |
| `baseWorldPath` | String | ○ | 元となるワールドフォルダのパス |
| `instanceRootPath` | String | ○ | インスタンス生成先ルートパス |
| `autoLoad` | Boolean | ○ | 起動・リロード時に自動ロードするか（`false` 時も転送時にオンデマンドロード） |
| `instanceEnabled` | Boolean | ○ | インスタンス生成対応フラグ |
| `maxPlayers` | Integer | ○ | 最大プレイヤー数 |
| `allowBlockBreak` | Boolean | ○ | ブロック破壊許可 |
| `allowBlockPlace` | Boolean | ○ | ブロック設置許可 |
| `allowMobSpawn` | Boolean | ○ | 互換用フラグ（管理ワールドでは値にかかわらずバニラ Mob スポーンを抑止） |
| `daylightCycleEnabled` | Boolean | × | `true` でサーバー共通の昼夜サイクルを適用（省略・`false` で固定時刻） |
| `showSpawnParticle` | Boolean | ○ | スポーン地点の常時パーティクル・導線表示を有効にするか |
| `spawnLocation` | Object | ○ | 既定スポーン地点（`x` / `y` / `z` / `yaw` / `pitch`） |
| `description` | String | ○ | ワールド説明文（複数行可） |
| `requiredItemId` | Object | × | 転送に必要な Currency 参照（`{ ref: "item:<id>" }`、`category: currency` 限定） |
| `consumeRequiredItem` | Boolean | × | `true` で一般転送成功時に `requiredItemId` を 1 個消費（省略・`false` は所持確認のみ） |
| `guiIconMaterial` | String | × | 転送 GUI 表示用の Minecraft `Material` 名（未指定・不正時は `GRASS_BLOCK`） |
| `adventureGuide.recommendedLevelMin` | Integer | × | 推奨プレイヤーレベル下限 |
| `adventureGuide.recommendedLevelMax` | Integer | × | 推奨プレイヤーレベル上限 |
| `adventureGuide.recommendedPartySizeMin` | Integer | × | 推奨人数下限 |
| `adventureGuide.recommendedPartySizeMax` | Integer | × | 推奨人数上限 |
| `adventureGuide.notes[]` | List | × | 転送 GUI に表示する補足メモ行 |
| `overworldTeleportGui.slot` | Integer | × | オーバーワールド転送 GUI の配置スロット番号（`0`〜`44`。未指定時は非表示） |

## 参照（ref）

他マスタからワールドを参照する場合は `world:` prefix（aliases: `wd`）を使用します。
