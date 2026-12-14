# スキル作成ガイド（TypeScript + リソースパック + YAML）

このガイドでは、Java コードや JSON 設定を一切触らずに、新しいアクティブスキル・パッシブスキルを追加し、ゲーム内で即座にテストする手順を解説します。

---

## 1. 全体構成（3 ファイルで完結）

新規スキルは以下の 3 箇所だけで追加できます。

| 役割 | 配置先 | 補足 |
|---|---|---|
| ロジック・演出制御 | `05_minestom/scripts/src/skills/<skill-id>.ts` | `export default defineSkill({ id: "..." })` で自動検出 |
| マスターデータ（数値・コスト・CD） | `40_filebase/30.features.skill/<skill>.yml` | `implementationId` を TS の `id` に一致させる |
| リソースパック（アイコン・3Dモデル・効果音） | `50_resourcepack/` | `hud-metadata/action-ring-icons.json`、カスタムモデル、音声など |

> 編集後、ゲーム内で `/content reload`（または `60_tool/dev-content-reload.bat`）を実行すれば、サーバー再起動なしで即時反映されます。

---

## 2. 基本構造

`05_minestom/scripts/src/skills/` に `.ts` ファイルを作成し、`@astralrecord/api` の `defineSkill` と `@astralrecord/kit` の `cmd` / `vec` / `param` を使います。

```ts
import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

export default defineSkill({
    id: "crimson_slash",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 4.5);
        const ratio = param.num(ctx.params, "damageRatio", 1.6);
        const origin = vec.addY(ctx.caster.position, 1.0);

        return {
            accepted: true,
            commands: [
                cmd.sound("minecraft:entity.player.attack.sweep", origin, 1.0, 0.9),
                cmd.arcFx(origin, ctx.caster.direction, range, -60, 60, "sweep_attack", 14),
                cmd.damageArc(origin, ctx.caster.direction, range, -60, 60, "MELEE", ratio, {
                    element: "FIRE",
                    bonusCritRate: 15,
                    knockback: 0.4,
                    hitParticle: "flame",
                }),
            ],
        };
    },
});
```

### YAML マスターデータとの紐づけ

`40_filebase/30.features.skill/` の YAML 側で `implementationId` に TS 側の `id` を指定します。YAML 内の `params` に書いた数値・文字列はすべて `ctx.params` から参照でき、スキルレベル・シジル補正が適用された後の値が渡されます。

```yaml
id: crimson_slash
implementationId: crimson_slash
name: "紅蓮斬"
passive: false
castTime: 0
cooldown: 5.0
costs:
  ENERGY: 20
params:
  range: 4.5
  damageRatio: 1.6
```

---

## 3. 利用できるフック

| フック | 発火タイミング | 主な用途 |
|---|---|---|
| `onCast(ctx)` | アクティブスキル詠唱完了時 | 即時攻撃、弾発射、ゾーン設置、ダッシュ、バフ、タイマー予約 |
| `onTimer(ctx)` | `cmd.timer(...)` の遅延／繰り返し発火時 | 連撃コンボ、予告後の着弾、チャネリング継続効果 |
| `onProjectileHit(ctx)` | `cmd.projectile(...)` が敵・壁・射程端に到達時 | 命中ダメージ、爆発、連鎖、着弾点へのゾーン設置 |
| `onZoneTick(ctx)` | `cmd.zone(...)` の各インターバル時 | 継続ダメージ陣、回復オーラ、吸引フィールド、罠の発動 |
| `onNormalAttack(ctx)` | パッシブ装備中、通常攻撃が命中した時 | 追撃、確率状態異常、MP/EP 回復、バフ蓄積 |
| `onDamaged(ctx)` | パッシブ装備中、プレイヤーが被弾した時 | 反撃ショックウェーブ、緊急シールド展開、移動速度上昇 |
| `onDodge(ctx)` | パッシブ装備中、ドッジ／ジャストドッジ成功時 | ジャスト回避ボーナス、短時間無敵・攻撃バフ、CD短縮 |
| `onKill(ctx)` | パッシブ装備中、敵を撃破した時 | キル時回復、CD リセット、連続撃破バフ |
| `onTick(ctx)` | パッシブ装備中、5 tick (0.25秒) ごと | スニーク継続チャージ（例: メディテーション）、常時オーラ、非戦闘時回復 |
| `onDeactivate(ctx)` | 継続パッシブ解除時（スロット解除・切替・忘却・死亡・退出） | `onTick` 中に付与したバフの即時解除・後始末 |

---

## 4. 実践レシピ集

### レシピ A: 多段コンボ（タイムライン）

`cmd.timeline` と `onTimer` を組み合わせることで、時間差の多段斬撃を簡潔に書けます。

```ts
import { defineSkill } from "@astralrecord/api";
import { cmd, param } from "@astralrecord/kit";

export default defineSkill({
    id: "tri_blade_dance",
    onCast(ctx) {
        const ratio = param.num(ctx.params, "hitRatio", 0.85);
        return {
            accepted: true,
            commands: [
                cmd.dash(3.0),
                ...cmd.timeline([
                    { timerId: "slash_1", delayTicks: 2, state: { ratio } },
                    { timerId: "slash_2", delayTicks: 8, state: { ratio: ratio * 1.1 } },
                    { timerId: "slash_3", delayTicks: 15, state: { ratio: ratio * 1.5 } },
                ]),
            ],
        };
    },
    onTimer(ctx) {
        const ratio = param.num(ctx.state, "ratio", 1.0);
        const isFinisher = ctx.timerId === "slash_3";
        return {
            commands: [
                cmd.arcFx(ctx.caster.eyePosition, ctx.caster.direction, isFinisher ? 5.0 : 4.0, -75, 75, "sweep_attack", 16),
                cmd.sound("minecraft:entity.player.attack.sweep", ctx.caster.position, 0.9, isFinisher ? 0.75 : 1.25),
                cmd.damageArc(ctx.caster.position, ctx.caster.direction, isFinisher ? 5.0 : 4.0, -75, 75, "MELEE", ratio, {
                    knockback: isFinisher ? 0.7 : 0.15,
                    defensePenetration: isFinisher ? 0.25 : 0,
                }),
            ],
        };
    },
});
```

### レシピ B: 3D モデル弾 + 誘導 + 反射 + 爆発

リソースパックのカスタム `item_model` を弾丸に追従させられます。

```ts
cmd.projectile({
    speed: 1.4,
    range: 24,
    hitRadius: 0.6,
    homingStrength: 0.15,
    homingRange: 12,
    bounces: 2,
    itemModel: "astralrecord:skills/arcane_orb",
    modelScale: 1.2,
    trailParticle: "end_rod",
    hitParticle: "explosion",
    onHitTag: "orb",
    state: { ratio: 1.5 },
});
```

### レシピ C: パーティ支援（回復 + シールド + デバフ解除 + バフ）

```ts
commands: [
    cmd.healParty(ctx.caster.position, 8, { percentMaxHealth: 0.25 }),
    cmd.shield({ target: "partyRadius", origin: ctx.caster.position, radius: 8, percentMaxHealth: 0.15, durationTicks: 160 }),
    cmd.cleanse({ target: "partyRadius", origin: ctx.caster.position, radius: 8 }),
    cmd.buffParty(ctx.caster.position, 8, "sanctuary_blessing", 200, [
        { status: "ATTACK", operation: "SCALAR", value: 15 },
        { status: "DEFENSE", operation: "SCALAR", value: 20 },
    ]),
    cmd.helix(ctx.caster.position, 2.0, 3.0, "happy_villager", 2, 32),
]
```

### レシピ D: パッシブスキル（ジャストドッジ＆キル時 CD 短縮）

YAML で `passive: true` とし、TS では `onCast` を書かずにパッシブフックだけを実装します。

```ts
import { defineSkill } from "@astralrecord/api";
import { cmd, param } from "@astralrecord/kit";

export default defineSkill({
    id: "phantom_reflex",
    onDodge(ctx) {
        if (!ctx.perfectDodge) return {};
        return {
            cooldownOverrideTicks: 40, // パッシブ自身の内部CD（2秒）
            commands: [
                cmd.actionBar("ジャスト回避！攻撃力上昇"),
                cmd.buffSelf("phantom_reflex_atk", 80, [
                    { status: "CRITICAL_RATE", operation: "FLAT", value: 25 },
                    { status: "SKILL_DAMAGE_INCREASE", operation: "FLAT", value: 20 },
                ]),
                cmd.resource("ENERGY", { amount: param.num(ctx.params, "energyBonus", 20) }),
            ],
        };
    },
    onKill(ctx) {
        return {
            commands: [
                cmd.cooldown({ action: "reduce", skillId: "crimson_slash", ticks: 40 }),
                cmd.healSelf({ percentMaxHealth: 0.05 }),
            ],
        };
    },
});
```

### レシピ E: リソースパック連携（3D ディスプレイ演出・スプライト・アイコン）

1. **アクションリングアイコン**: `50_resourcepack/hud-metadata/action-ring-icons.json` に `<skillId>` を追加し、`/content reload pack` を実行するとサーバー側へ動的に反映されます（Java の再ビルド不要）。
2. **3D 斬撃／魔法陣モデル**: `cmd.display({ itemModel: "astralrecord:skills/...", origin, end, scale, endScale, durationTicks, followEntityId })` で配置・補間アニメーションできます。
3. **2D スプライトアニメーション**: `cmd.sprite({ font: "astralrecord:skill_effect", frames: ["\ue400", "\ue401", ...], frameTicks: 2, scale: 2.0 })` でフォントグリフ連番を再生できます。

---

## 5. 注意点とベストプラクティス

- **純粋関数として書く**: モジュール外側の変数にプレイヤー別状態を保持せず、時間差処理のデータは `scheduleTimer` / `spawnProjectile` / `spawnZone` の `state` に渡してください（ホットリロード時の世代切替やマルチプレイヤー同時実行で安全になります）。
- **コマンド数上限**: 1 フック呼び出しあたり最大 128 コマンドまで実行されます。
- **自動クリーンアップ**: プレイヤーの死亡・ワールド移動・切断時、実行中のタイマー・ゾーン・追従ディスプレイはサーバー側で自動的に停止・破棄されます。
