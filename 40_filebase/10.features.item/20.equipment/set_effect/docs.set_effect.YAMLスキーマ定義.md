# EQUIPMENT SET EFFECT（装備セット効果）YAML スキーマ定義

指定数の同セット装備を装着したときに発動するステータス補正（スキル付与なし）を定義します。Equipment 側の `equipment.setId` から本ファイルの `id` を参照します。設計方針は [Set Effect 設計](../../../docs/feature/19-set_effect.md) を参照してください。

> **参照カタログ**: `stats[].status` は共有カタログ [`v1.status_types.yml`](../../../75.shared.status/v1.status_types.yml) のステータス ID を使用します。

## スキーマ定義

| キー | 型 | 必須 | デフォルト | 説明 |
|:---|:---|:--:|:---|:---|
| `schemaVersion` | Integer | ○ | - | スキーマバージョン（現在は `1`） |
| `id` | String | ○ | - | セット効果 ID（全カテゴリ横断で一意） |
| `name` | String | ○ | - | セット名称（UI 表示用、色コード可） |
| `pieces[]` | List | ○ | - | 装着数ごとの効果定義リスト（`count` 昇順を推奨） |
| `pieces[].count` | Integer | ○ | - | 発動に必要な同セット装備の装着数（同一セット内で一意） |
| `pieces[].stats[]` | List | × | - | 発動するステータス補正のリスト |
| `pieces[].stats[].status` | String | × | - | 対象ステータス ID（`StatusType`） |
| `pieces[].stats[].type` | String | × | - | 補正方式（`FLAT`: 定数加算 / `SCALAR`: 乗算係数） |
| `pieces[].stats[].value` | String | × | - | 補正値（固定値または `5~15` 範囲。`SCALAR` は `0.10` = `+10%`） |

## 発動・参照ルール

- 同一 `setId` の装着数を集計し、条件を満たす `pieces[].count` の効果をすべて累積適用します。条件を下回ると即時無効になります。
- Equipment 側では `equipment.setId: <id>` を直接指定します。他マスタからの参照は `set:` prefix（aliases: `st`）を使用します。

## 最小記述例

```yaml
schemaVersion: 1
id: example_guardian_set
name: "&6ガーディアンセット例"
pieces:
  - count: 2
    stats:
      - { status: DEFENSE, type: FLAT, value: 15 }
      - { status: MAX_HEALTH, type: FLAT, value: 30 }
```
