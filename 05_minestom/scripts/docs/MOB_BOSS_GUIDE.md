# モブ・ボス作成仕様

モブ・ボスの行動 AI・ギミックを TypeScript・YAML・リソースパックのみで追加・反映するための仕様。詳細型は [API_REFERENCE.md](API_REFERENCE.md)、実装例は `05_minestom/scripts/src/mobs/` および `bosses/` を参照。

## 配置と紐づけ
| 対象 | 配置先 | エントリ | 紐づけ |
|---|---|---|---|
| モブ | `05_minestom/scripts/src/mobs/<name>.ts` | `defineMob({ id })` | モブ YAML の `id` |
| ボス | `05_minestom/scripts/src/bosses/<name>.ts` | `defineBoss({ id })` | モブ／ボス YAML の `id` |

- YAML の `scriptParams` が `ctx.params` へ渡される。
- `/content reload` でスポーン済み個体にも次 tick から新世代スクリプトが反映される。

## 利用できるフック
| フック | 対象 | 発火タイミング |
|---|---|---|
| `onStart` | Mob / Boss | スポーン初回 tick |
| `onThink` | Mob / Boss | 4 tick 周期（`STUN` 中は停止） |
| `onDamaged` | Mob / Boss | 被弾時 |
| `onHealthChanged` | Boss | HP 割合が 1% 以上変化時 |
| `onTimer` | Mob / Boss | `scheduleTimer` 発火時 |
| `onProjectileHit` | Mob / Boss | `onHitTag` 付き弾の着弾・射程到達時 |
| `onZoneTick` | Mob / Boss | `spawnZone` の各インターバル時 |
| `onEnd` | Mob / Boss | 死亡・デスポーン時 |

## 制約・自動クリーンアップ
- 個体単位の `phase`（初期値 1）と `state` はフック戻り値で更新する。
- 範囲攻撃の当たり判定は `src/shared/attack-preview.ts` の `prepareAreaAttack` / `areaDamageFromState` で定義し、同形状の床テレグラフ（シェーダー発光警告付き）と着弾判定を一元生成する。
- 死亡・デスポーン時、タイマー・弾丸・ゾーン・テレグラフ・表示エンティティ・ボスバー・`setArenaBlock` 変更ブロックはすべて自動破棄・復元される。
