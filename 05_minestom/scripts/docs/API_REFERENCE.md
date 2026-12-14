# TypeScript API・コマンドリファレンス

`@astralrecord/api`（型契約・定義関数）と `@astralrecord/kit`（記述補助ヘルパー）の完全リファレンスです。

---

## 1. モジュールインポート

```ts
import { defineSkill, defineMob, defineBoss } from "@astralrecord/api";
import { cmd, vec, param } from "@astralrecord/kit";
```

---

## 2. コンテキスト主要プロパティ

### `EntitySnapshot`
| プロパティ | 型 | 説明 |
|---|---|---|
| `id` | `string` | エンティティ UUID |
| `name` | `string` | 表示名またはユーザー名 |
| `position` | `Vec3` | 足元座標 |
| `eyePosition` | `Vec3` | 目の高さ座標 |
| `direction` | `Vec3` | 視線単位ベクトル |
| `health` / `maxHealth` | `number` | 現在 HP / 最大 HP |
| `distance?` | `number` | 基準座標からの距離 |
| `shield?` | `number` | 現在シールド量（`caster`） |
| `conditions?` | `readonly string[]` | 対象に付与中の状態異常名一覧（例: `"SHOCKED"`, `"BURNING"`） |
| `visible?` | `boolean` | 基準座標から対象への射線 (LOS) が通っているか |

### スキルコンテキスト (`SkillCastContext` / `SkillTimerContext` / `SkillProjectileHitContext` / `SkillZoneTickContext` / `SkillPassiveEventContext`)
- 共通: `skillId`, `caster`, `params`, `stats`, `nearbyEnemies`
- `onCast` / パッシブ: `sigils`, `weaponTag`, `nearbyAllies?`
- `onTimer`: `timerId`, `runIndex`, `state`, `nearbyAllies?`
- `onProjectileHit`: `tag`, `reason` (`"entity" | "block" | "range"`), `impactPosition`, `direction`, `target?`, `state`, `nearbyEnemies?`
- `onZoneTick`: `zoneId`, `tickIndex`, `origin`, `radius`, `state`, `enemiesInZone`, `alliesInZone`
- パッシブ (`onNormalAttack` / `onDamaged` / `onDodge` / `onKill`): `event`, `target?`, `damageAmount?`, `perfectDodge?`
- 継続パッシブ (`onTick`, 5 tick 周期): `tick`, `sneaking`, `casting`, `inInputSeat`, `healingBlocked`, `lastAttackTick`, `lastSkillCastTick`, `lastDamagedTick`, `lastUnsneakTick`, `state`（プレイヤー×スキル単位で永続保持）
- パッシブ解除 (`onDeactivate`): `state`（バインド解除・クラス切替・忘却・死亡・退出時にバフ後始末などを行う）

### モブ・ボスコンテキスト (`MobEventContext` / `BossEventContext`)
- 共通: `mobId`, `entityId`, `tick`, `phase`, `self`, `target?`, `nearbyPlayers`, `stats`, `params`, `state`
- 条件付き: `timerId?`, `damageAmount?`, `attackerId?`, `zoneId?`, `zoneOrigin?`, `zoneTickIndex?`, `playersInZone?`, `projectileTag?`, `projectileReason?`, `impactPosition?`, `impactDirection?`, `hitTarget?`
- Boss 追加: `healthRatio`, `previousHealthRatio?`

---

## 3. 全コマンド一覧 (`ScriptCommand`)

### 攻撃・回復・防御
| `type` | 対応 | 主なフィールド |
|---|---|---|
| `damageArea` | Skill / Mob / Boss | `shape` (`sphere`/`radius`/`cone`/`arc`/`line`/`ring`/`box`), `origin?`, `direction?`, `radius?`, `innerRadius?`, `height?`, `range?`, `length?`, `width?`, `angle?`, `startAngle?`, `endAngle?`, `padding?`, `maxTargets?`, `requireLineOfSight?`, `excludeTargetIds?`, `attack`, `element?`, `ratio`, `defensePenetration?` (0..1), `bonusCritRate?`, `lifestealRatio?` (0..1), `recoverOnHit?`, `knockback?`, `hitParticle?`, `hitDisplayModel?`, `hitDisplayScale?`, `hitDisplayDurationTicks?`, `hitSound?`, `onHitTimer?` |
| `damageEntity` | Skill / Mob / Boss | `targetId`, `attack`, `element?`, `ratio`, `requireLineOfSight?`, `losOrigin?`, `defensePenetration?`, `bonusCritRate?`, `lifestealRatio?`, `recoverOnHit?`, `knockback?`, `hitParticle?`, `hitDisplayModel?`, `hitDisplayScale?`, `hitDisplayDurationTicks?`, `hitSound?` |
| `heal` | Skill / Mob / Boss | `target` (`self` / `partyRadius`), `amount?`, `percentMaxHealth?`, `radius?`, `origin?` |
| `shield` | Skill | `target?` (`self` / `partyRadius`), `amount?`, `percentMaxHealth?`, `durationTicks?` (0 で通常シールド回復), `radius?`, `origin?` |
| `recoverResource` | Skill | `resource` (`MANA` / `ENERGY` / `SHIELD`), `amount?` (負値で消費), `ratio?` (-1..1), `durationTicks?`, `respectHealingBlocked?` |

### バフ・状態異常・制御
| `type` | 対応 | 主なフィールド |
|---|---|---|
| `buff` | Skill / Mob / Boss | `target` (`self`/`entity`/`partyRadius`/`enemiesRadius`), `targetId?`, `origin?`, `radius?`, `buffId`, `durationTicks`, `negative?`, `modifiers: [{ status, operation: "FLAT"|"SCALAR"|"FINAL_SCALAR", value }]` |
| `removeBuff` | Skill | `target?` (`self` / `entity`), `targetId?`, `buffId` |
| `cleanse` | Skill | `target?` (`self` / `partyRadius`), `origin?`, `radius?` |
| `condition` | Skill / Mob / Boss | `targetId?` または `origin`+`radius`, `condition` (`BURNING`/`FROZEN`/`CHILLED`/`SHOCKED`/`POISON`/`BLINDNESS`/`WEAKNESS`/`HEALING_INHIBITION`), `durationTicks`, `power?`, `chance?` (0..100), `attack?` |
| `taunt` | Skill | `targetId?` または `origin`+`radius`, `durationTicks` |
| `cooldown` | Skill | `action` (`clear` / `clearAll` / `reduce` / `set`), `skillId?`, `ticks?` |

### 移動・物理
| `type` | 対応 | 主なフィールド |
|---|---|---|
| `velocity` | Skill / Mob / Boss | `{ forward?, up? }` または `{ x?, y?, z? }` |
| `teleport` | Skill / Mob / Boss | `position?` / `forwardDistance?` (負でバックステップ) / `targetId`+`behindDistance?` (背後瞬間移動) |
| `pull` | Skill / Mob / Boss | `origin?`, `radius`, `strength` (正:吸引 / 負:吹飛), `upward?`, `maxTargets?` |
| `moveToward` | Mob / Boss | `targetId?`, `position?`, `speed?` |
| `lookAt` | Mob / Boss | `targetId?`, `position?` |

### 弾丸・ゾーン・タイマー
| `type` | 対応 | 主なフィールド |
|---|---|---|
| `spawnProjectile` | Skill / Mob / Boss | `origin?`, `direction?`, `speed`, `range`, `hitRadius?`, `piercing?`, `maxHits?`, `homingStrength?` (0..1), `homingRange?`, `gravity?`, `bounces?` (0..8), `itemModel?`, `material?`, `modelScale?`, `ratio?`, `trailParticle?`, `hitParticle?`, `onHitTag?`, `state?` |
| `spawnZone` | Skill / Mob / Boss | `zoneId`, `shape?` (`circle`/`ring`/`line`), `origin?`, `direction?`, `radius?`, `innerRadius?`, `length?`, `width?`, `durationTicks`, `tickIntervalTicks?`, `particle?`, `rgb?`, `itemModel?`, `modelScale?`, `followCaster?`, `state?` |
| `scheduleTimer` | Skill / Mob / Boss | `timerId`, `delayTicks`, `repeatTicks?`, `maxRuns?`, `state?` |
| `cancelTimer` | Skill / Mob / Boss | `timerId` |

### 演出・リソースパック・UI
| `type` | 対応 | 主なフィールド |
|---|---|---|
| `telegraph` | Skill / Mob / Boss | `shape` (`circle`/`ring`/`line`/`cone`/`box`), `origin?`, `direction?`, `radius?`, `innerRadius?`, `length?`, `width?`, `angle?`, `durationTicks`, `particle?`, `rgb?` |
| `particle` | Skill / Mob / Boss | `pattern` (`point`/`cloud`/`ring`/`line`/`arc`/`helix`/`sphere`/`dust`), `particle?`, `origin?`, `end?`, `direction?`, `radius?`, `height?`, `turns?`, `points?`, `startAngle?`, `endAngle?`, `spacing?`, `spread?`, `speed?`, `count?`, `rgb?` (`[r,g,b]`), `size?` |
| `sound` | Skill / Mob / Boss | `sound`, `origin?`, `volume?`, `pitch?` |
| `spawnDisplay` | Skill / Mob / Boss | `kind?` (`item`/`block`), `material?`, `itemModel?`, `block?`, `origin?`, `end?`, `followEntityId?`, `offset?`, `scale?`, `endScale?`, `yaw?`, `pitch?`, `billboard?`, `durationTicks?`, `interpolationTicks?`, `glowing?` |
| `playSprite` | Skill / Mob / Boss | `font?`, `frames`, `origin?`, `scale?`, `frameTicks?`, `billboard?` |
| `setEntityModel` | Mob / Boss | `itemModel?`, `material?`, `slot?` (`display`/`head`/`mainhand`/`offhand`), `scale?`, `offset?`, `invisibleBase?`, `clear?` |
| `announce` | Skill / Mob / Boss | `message`, `radius?` |
| `title` | Skill / Mob / Boss | `title`, `subtitle?`, `fadeInTicks?`, `stayTicks?`, `fadeOutTicks?`, `radius?`, `target?` (`self`/`nearby`) |
| `actionBar` | Skill / Mob / Boss | `message`, `radius?`, `target?` (`self`/`nearby`) |

### ボス・アリーナ専用
| `type` | 対応 | 主なフィールド |
|---|---|---|
| `setPhase` | Mob / Boss | `phase` |
| `setImmune` | Mob / Boss | `immune` (`boolean`) |
| `bossBar` | Mob / Boss | `action?` (`show`/`clear`), `title?`, `progress?`, `color?`, `radius?` |
| `spawnMob` | Mob / Boss | `mobId`, `position?`, `maxCount?` |
| `setArenaBlock` | Mob / Boss | `positions: Vec3[]`, `block`, `durationTicks?` (終了時自動復元) |

---

## 4. `@astralrecord/kit` ヘルパー一覧

### `vec`
- `vec.of(x, y, z)`, `vec.zero()`, `vec.add(a, b)`, `vec.addY(a, dy)`, `vec.sub(a, b)`, `vec.mul(a, s)`
- `vec.horizontal(a)`, `vec.length(a)`, `vec.distance(a, b)`, `vec.horizontalDistance(a, b)`
- `vec.normalize(a, fallback?)`, `vec.lerp(a, b, t)`, `vec.toward(from, to, flat?)`
- `vec.right(forward)`, `vec.rotateY(v, degrees)`, `vec.forwardFrom(origin, dir, dist, flat?)`
- `vec.ringPoints(center, radius, count, startAngleDeg?)`
- `vec.fanDirections(forward, count, totalSpreadDeg)`
- `vec.yawFromDirection(dir)`

### `param`
- `param.num(params, key, fallback)` — 有限数値を安全に読み出し
- `param.int(params, key, fallback)` — 整数として読み出し
- `param.str(params, key, fallback)` — 非空文字列として読み出し
- `param.bool(params, key, fallback)` — 真偽値として読み出し
- `param.numAt(params, key, index, fallback)` — 数値配列の指定インデックスを読み出し

### `cmd`
すべての `ScriptCommand` を短縮記述できるファクトリ関数群:
`damageArea`, `damageSphere`, `damageCone`, `damageArc`, `damageLine`, `damageRing`, `damageBox`, `damageEntity`, `healSelf`, `healParty`, `shield`, `buffSelf`, `buffEntity`, `buffParty`, `debuffArea`, `removeBuff`, `cleanse`, `condition`, `conditionArea`, `taunt`, `cooldown`, `velocity`, `dash`, `backstep`, `teleport`, `teleportBehind`, `pull`, `push`, `projectile`, `zone`, `timer`, `cancelTimer`, `telegraph`, `particle`, `dust`, `helix`, `sphereFx`, `ringFx`, `lineFx`, `arcFx`, `cloudFx`, `sound`, `resource`, `display`, `sprite`, `entityModel`, `moveToward`, `lookAt`, `setPhase`, `setImmune`, `bossBar`, `clearBossBar`, `spawnMob`, `arenaBlocks`, `announce`, `title`, `actionBar`, `timeline`.
