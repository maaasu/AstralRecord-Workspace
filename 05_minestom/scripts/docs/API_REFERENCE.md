# TypeScript API・コマンドリファレンス

`@astralrecord/api`（`defineSkill` / `defineMob` / `defineBoss`）および `@astralrecord/kit`（`cmd` / `vec` / `param`）の仕様一覧。実例は `05_minestom/scripts/src/skills/` 等を参照。

## 1. コンテキスト

### `EntitySnapshot`
`id`, `name`, `position`, `eyePosition`, `direction`, `health`, `maxHealth`, `distance?`, `visible?`, `shield?`, `conditions?` (`BURNING`/`FROZEN`/`CHILLED`/`SHOCKED`/`POISON`/`BLINDNESS`/`WEAKNESS`/`HEALING_INHIBITION`), `crowdControls?` (`STUN`/`ROOT`/`SILENCE`), `buffs?` (バフID一覧), `tags?` (`Record<string, number>`)

### スキルコンテキスト
- 共通: `skillId`, `caster`, `params`, `stats`, `nearbyEnemies`
- `onCast`: `sigils`, `weaponTag`, `nearbyAllies?`
- `onTimer`: `timerId`, `runIndex`, `state`, `nearbyAllies?`
- `onProjectileHit`: `tag`, `reason` (`entity`/`block`/`range`), `hitAlly?`, `impactPosition`, `direction`, `target?`, `state`, `nearbyEnemies?`（着弾点中心 16m / LOS済）
- `onZoneTick`: `zoneId`, `tickIndex`, `origin`, `radius`, `state`, `enemiesInZone`, `alliesInZone`
- `onSummonTick`: `summonId`, `tickIndex`, `origin`, `state`, `nearbyEnemies`, `nearbyAllies`（戻り値 `despawn: true` で即時消滅可）
- パッシブ (`onNormalAttack` / `onDamaged` / `onDodge` / `onKill`): `event`, `target?`, `damageAmount?`, `perfectDodge?`
- `onBeforeDamaged`: `event`, `target?`, `damageAmount`, `fatal`（戻り値: `cancelDamage?`, `damageMultiplier?`, `reflectRatio?`, `preventDeath?`, `reviveHealthRatio?`, `cooldownOverrideTicks?`, `commands?`）
- `onSkillCast`: `event`, `castSkillId`, `castImplementationId`, `castWeaponTag`, `sigils`, `weaponTag`, `nearbyAllies?`
- `onTick` (5 tick 周期): `tick`, `sneaking`, `casting`, `inInputSeat`, `healingBlocked?`, `lastAttackTick`, `lastSkillCastTick`, `lastDamagedTick`, `lastUnsneakTick`, `state`（プレイヤー×スキル永続）
- `onDeactivate`: `state`

### モブ・ボスコンテキスト
- 共通: `mobId`, `entityId`, `tick`, `phase`, `self`, `target?`, `nearbyPlayers`, `stats`, `params`, `state`
- 条件付き: `timerId?`, `damageAmount?`, `attackerId?`, `zoneId?`, `zoneOrigin?`, `zoneTickIndex?`, `playersInZone?`, `projectileTag?`, `projectileReason?`, `impactPosition?`, `impactDirection?`, `hitTarget?`
- Boss 追加: `healthRatio`, `previousHealthRatio?`

## 2. コマンド一覧 (`ScriptCommand`)
> 共通行のパーティ／シールド／リソース／味方命中系オプションは Skill 専用。

### 攻撃・回復・防御
| `type` | 対象 | フィールド |
|---|---|---|
| `damageArea` | Skill / Mob / Boss | `shape` (`sphere`/`radius`/`cone`/`arc`/`line`/`ring`/`box`), `origin?`, `direction?`, `radius?`, `innerRadius?`, `height?`, `range?`, `length?`, `width?`, `angle?`, `startAngle?`, `endAngle?`, `padding?`, `maxTargets?`, `requireLineOfSight?`, `excludeTargetIds?`, `attack`, `element?`, `ratio`, `defensePenetration?`, `bonusCritRate?`, `shieldDamageMultiplier?`, `maxHealthDamageRatio?`, `guaranteedCrit?`, `lifestealRatio?`, `recoverOnHit?`, `knockback?`, `hitParticle?`, `hitDisplayModel?`, `hitDisplayScale?`, `hitDisplayDurationTicks?`, `hitSound?`, `onHitTimer?` |
| `damageEntity` | Skill / Mob / Boss | `targetId`, `attack`, `element?`, `ratio`, `requireLineOfSight?`, `losOrigin?`, `defensePenetration?`, `bonusCritRate?`, `shieldDamageMultiplier?`, `maxHealthDamageRatio?`, `guaranteedCrit?`, `lifestealRatio?`, `recoverOnHit?`, `knockback?`, `hitParticle?`, `hitDisplayModel?`, `hitDisplayScale?`, `hitDisplayDurationTicks?`, `hitSound?`, `onHitTimer?` |
| `heal` | Skill / Mob / Boss | `target` (`self`/`entity`/`partyRadius`), `targetId?`, `amount?`, `percentMaxHealth?`, `radius?`, `origin?` |
| `shield` | Skill | `target?` (`self`/`entity`/`partyRadius`), `targetId?`, `amount?`, `percentMaxHealth?`, `durationTicks?`, `radius?`, `origin?` |
| `recoverResource` | Skill | `resource` (`MANA`/`ENERGY`/`SHIELD`), `amount?`, `ratio?`, `durationTicks?`, `respectHealingBlocked?` |
| `setInvulnerable` | Skill | `target?` (`self`/`entity`/`partyRadius`), `targetId?`, `origin?`, `radius?`, `durationTicks` |
| `setDamageGuard` | Skill | `target?` (`self`/`entity`/`partyRadius`), `targetId?`, `origin?`, `radius?`, `guardId`, `durationTicks`, `charges?`, `damageMultiplier?`, `reflectRatio?`, `redirectToCaster?`, `redirectRatio?`, `redirectRange?`, `preventDeath?`, `reviveHealthRatio?`, `onTriggerTimerId?`, `state?` |
| `removeDamageGuard` | Skill | `target?` (`self`/`entity`/`partyRadius`), `targetId?`, `origin?`, `radius?`, `guardId` |

### バフ・状態異常・CC・タグ・制御
| `type` | 対象 | フィールド |
|---|---|---|
| `buff` | Skill / Mob / Boss | `target` (`self`/`entity`/`partyRadius`/`enemiesRadius`), `targetId?`, `origin?`, `radius?`, `buffId`, `durationTicks`, `negative?`, `modifiers: [{ status, operation: "FLAT"|"SCALAR"|"FINAL_SCALAR", value }]` |
| `removeBuff` | Skill | `target?` (`self`/`entity`), `targetId?`, `buffId` |
| `cleanse` | Skill | `target?` (`self`/`entity`/`partyRadius`), `targetId?`, `origin?`, `radius?` |
| `condition` | Skill / Mob / Boss | `targetId?` / `origin`+`radius`, `condition`, `durationTicks`, `power?`, `chance?`, `attack?` |
| `crowdControl` | Skill / Mob / Boss | `kind` (`STUN`/`ROOT`/`SILENCE`), `targetId?` / `origin`+`radius`, `durationTicks`, `chance?` |
| `setTag` | Skill / Mob / Boss | `target?` (`self`/`entity`/`enemiesRadius`/`partyRadius`), `targetId?`, `origin?`, `radius?`, `key`, `value?`, `durationTicks?` |
| `addStack` | Skill / Mob / Boss | `target?` (`self`/`entity`/`enemiesRadius`/`partyRadius`), `targetId?`, `origin?`, `radius?`, `key`, `delta?`, `max?`, `durationTicks?` |
| `consumeStack` | Skill / Mob / Boss | `target?` (`self`/`entity`), `targetId?`, `key`, `amount?` |
| `clearTag` | Skill / Mob / Boss | `target?` (`self`/`entity`), `targetId?`, `key` |
| `taunt` | Skill | `targetId?` / `origin`+`radius`, `durationTicks` |
| `cooldown` | Skill | `action` (`clear`/`clearAll`/`reduce`/`set`), `skillId?`, `ticks?` |

### 移動・弾丸・ゾーン・召喚・タイマー
| `type` | 対象 | フィールド |
|---|---|---|
| `velocity` | Skill / Mob / Boss | `forward?`, `up?` / `x?`, `y?`, `z?` |
| `planLeap` | Mob / Boss | `position`, `airTicks`（2〜40）, `timerId`。床と軌道を確認し、`onTimer` の `state.landing` に着地点を返す。跳べない場合は未定義。 |
| `leap` | Mob / Boss | `position`（予告した着地点）, `airTicks`（計画時と同じ値）, `delayTicks`（踏み切りまで）, `launchTimerId?`（離陸成功時）, `timerId`（着地成功時）。各通知で `onTimer` に `state.landing` を渡す。 |
| `teleport` | Skill / Mob / Boss | `position?` / `forwardDistance?` / `targetId`+`behindDistance?` |
| `pull` | Skill / Mob / Boss | `origin?`, `radius`, `strength`, `upward?`, `maxTargets?` |
| `moveToward` / `lookAt` | Mob / Boss | `targetId?`, `position?`, `speed?` (`moveToward`) |
| `spawnProjectile` | Skill / Mob / Boss | `origin?`, `direction?`, `speed`, `range`, `hitRadius?`, `piercing?`, `maxHits?`, `hitEnemies?`, `hitAllies?`, `hitSelf?`, `homingStrength?`, `homingRange?`, `gravity?`, `bounces?`, `itemModel?`, `material?`, `modelScale?`, `modelSpinDegPerTick?`, `particleViewers?`, `ratio?`, `attack?`, `element?`, `trailParticle?`, `hitParticle?`, `onHitTag?`, `state?` |
| `spawnZone` | Skill / Mob / Boss | `zoneId`, `shape?` (`circle`/`ring`/`line`), `origin?`, `direction?`, `radius?`, `innerRadius?`, `length?`, `width?`, `durationTicks`, `tickIntervalTicks?`, `particle?`, `rgb?`, `itemModel?`, `material?`, `modelScale?`, `followCaster?`, `state?` |
| `spawnSummon` | Skill | `summonId`, `origin?`, `durationTicks`, `tickIntervalTicks?`, `maxCount?`, `followCaster?`, `orbitRadius?`, `orbitSpeedDeg?`, `heightOffset?`, `itemModel?`, `material?`, `modelScale?`, `particle?`, `rgb?`, `state?` |
| `despawnSummon` | Skill | `summonId?` |
| `scheduleTimer` / `cancelTimer` | Skill / Mob / Boss | `timerId`, `delayTicks`, `repeatTicks?`, `maxRuns?`, `sync?`（Skill のみ）, `includeNearby?`（Skill のみ）, `state?` |

### 演出・UI・ボス専用
| `type` | 対象 | フィールド |
|---|---|---|
| `telegraph` | Skill / Mob / Boss | `shape` (`circle`/`ring`/`line`/`cone`/`box`), `origin?`, `direction?`, `radius?`, `innerRadius?`, `length?`, `width?`, `angle?`, `durationTicks`, `particle?`, `rgb?`, `timerId?`（モブの攻撃予約と同時に予告を取り消す場合） |
| `particle` | Skill / Mob / Boss | `pattern` (`point`/`cloud`/`ring`/`line`/`arc`/`helix`/`sphere`/`dust`), `particle?`, `origin?`, `end?`, `direction?`, `radius?`, `height?`, `turns?`, `points?`, `startAngle?`, `endAngle?`, `spacing?`, `spread?`, `speed?`, `count?`, `rgb?`, `size?`, `viewers?` |
| `sound` | Skill / Mob / Boss | `sound`, `origin?`, `volume?`, `pitch?` |
| `spawnDisplay` | Skill / Mob / Boss | `kind?` (`item`/`block`/`text`), `material?`, `itemModel?`, `block?`, `font?`, `text?`, `color?`, `backgroundColor?`, `seeThrough?`, `shadow?`, `origin?`, `end?`, `followEntityId?`, `offset?`, `translation?`, `scale?`, `endScale?`, `leftRotation?`, `rightRotation?`, `yaw?`, `pitch?`, `billboard?`, `brightness?`, `durationTicks?`, `interpolationTicks?`, `glowing?`, `viewers?`, `keyframes?` |
| `playSprite` | Skill / Mob / Boss | `font?`, `frames`, `origin?`, `scale?`, `frameTicks?`, `billboard?`, `viewers?` |
| `setEntityModel` | Mob / Boss | `itemModel?`, `material?`, `slot?` (`display`/`head`/`mainhand`/`offhand`), `scale?`, `offset?`, `invisibleBase?`, `clear?` |
| `announce` / `title` / `actionBar` | Skill / Mob / Boss | `message` / `title`, `subtitle?`, `fadeInTicks?`, `stayTicks?`, `fadeOutTicks?`, `radius?`, `target?` (`self`/`nearby`) |
| `setPhase` / `setImmune` | Mob / Boss | `phase` / `immune` |
| `bossBar` | Mob / Boss | `action?` (`show`/`clear`), `title?`, `progress?`, `color?`, `radius?` |
| `spawnMob` | Mob / Boss | `mobId`, `position?`, `level?`, `maxCount?` |
| `setArenaBlock` | Mob / Boss | `positions: Vec3[]`, `block`, `durationTicks?` |

## 3. `@astralrecord/kit` ヘルパー
- `vec`: `of`, `zero`, `add`, `addY`, `sub`, `mul`, `horizontal`, `length`, `distance`, `horizontalDistance`, `normalize`, `lerp`, `toward`, `right`, `rotateY`, `forwardFrom`, `ringPoints`, `fanDirections`, `yawFromDirection`
- `param`: `num`, `int`, `str`, `bool`, `numAt`
- `quat`: `axisX`, `axisY`, `axisZ`, `mul`
- `vfx`: `PALETTE` (`ASTRAL`/`AMBER`/`JADE`/`VOLT`), `shaderRing`, `shaderFlare`, `slashSweep`, `thrustLance`, `burstImpact`, `smashArc`, `groundShockwave`, `explosion`, `magicWave`, `chainBeam`
- `cmd`: `damageArea`, `damageSphere`, `damageCone`, `damageArc`, `damageLine`, `damageRing`, `damageBox`, `damageEntity`, `healSelf`, `healEntity`, `healParty`, `shield`, `buffSelf`, `buffEntity`, `buffParty`, `debuffArea`, `removeBuff`, `cleanse`, `condition`, `conditionArea`, `crowdControl`, `setTag`, `addStack`, `consumeStack`, `clearTag`, `setInvulnerable`, `damageGuard`, `removeDamageGuard`, `taunt`, `cooldown`, `velocity`, `planLeap`, `leap`, `dash`, `backstep`, `teleport`, `teleportBehind`, `pull`, `push`, `projectile`, `zone`, `summon`, `despawnSummon`, `timer`, `cancelTimer`, `telegraph`, `particle`, `dust`, `helix`, `sphereFx`, `ringFx`, `lineFx`, `arcFx`, `cloudFx`, `sound`, `resource`, `display`, `sprite`, `entityModel`, `moveToward`, `lookAt`, `setPhase`, `setImmune`, `bossBar`, `clearBossBar`, `spawnMob`, `arenaBlocks`, `announce`, `title`, `actionBar`, `timeline`
