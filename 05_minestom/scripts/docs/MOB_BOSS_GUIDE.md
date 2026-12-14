# モブ・ボス作成ガイド（TypeScript + リソースパック + YAML）

このガイドでは、フィールドモブ・ダンジョンモブ・ボスの行動 AI・フェーズ移行・ギミック・3D モデル演出を TypeScript のみで構築する方法を解説します。

---

## 1. 全体構成

| 対象 | TypeScript 配置先 | エントリ関数 | 紐づけキー |
|---|---|---|---|
| 通常モブ / エリート | `05_minestom/scripts/src/mobs/<mob-id>.ts` | `defineMob({ id, ... })` | モブ YAML の `id` |
| ボス | `05_minestom/scripts/src/bosses/<boss-id>.ts` | `defineBoss({ id, ... })` | モブ／ボス YAML の `id` |

モブがスポーンすると、`ScriptEntityController` がモブの `id` に一致する `defineBoss` または `defineMob` を自動でアタッチします。
スクリプト側を書き換えて `/content reload skill` を実行すると、**すでにスポーン済みのモブ／ボスにも次 tick から新世代のスクリプトが即座に反映**されます。

---

## 2. ライフサイクルとフック

| フック | 対象 | 発火タイミング |
|---|---|---|
| `onStart(ctx)` | Mob / Boss | スポーン直後の初回 tick（モデル装着・ボスバー表示・初期 state 設定） |
| `onThink(ctx)` | Mob / Boss | 4 tick (0.2 秒) ごとの AI 思考ループ |
| `onDamaged(ctx)` | Mob / Boss | ダメージを受けた時（`ctx.damageAmount`, `ctx.attackerId` を参照可） |
| `onHealthChanged(ctx)` | Boss | HP 割合が 1% 以上変化した時（`ctx.healthRatio`, `ctx.previousHealthRatio`） |
| `onTimer(ctx)` | Mob / Boss | `cmd.timer(...)` の発火時（予告後の攻撃確定・無敵解除など） |
| `onProjectileHit(ctx)` | Mob / Boss | `onHitTag` を付けた弾がプレイヤー／壁／射程端に到達した時 |
| `onZoneTick(ctx)` | Mob / Boss | `cmd.zone(...)` の各 tick 時（`ctx.playersInZone` に範囲内プレイヤー一覧） |
| `onEnd(ctx)` | Mob / Boss | 死亡またはデスポーン時（終了演出やクリーンアップ） |

---

## 3. YAML 側からのパラメータ渡し (`scriptParams`)

モブ YAML に `scriptParams:` を定義すると、TS の `ctx.params` から読み出せます。数値バランスだけを調整したい場合は YAML を編集して `/content reload master` するだけで反映されます。

```yaml
id: ts_ember_stalker
name: "熾火の追跡者"
health: 1200
scriptParams:
  burstRange: 4.5
  burstRatio: 1.4
  boltRatio: 0.9
```

```ts
const burstRatio = param.num(ctx.params, "burstRatio", 1.25);
```

---

## 4. 状態の管理（`phase` と `state`）

モブ／ボス個体ごとに `phase`（数値、初期値 1）と `state`（JSON オブジェクト）が保持されます。
フックの戻り値に `{ phase, state, commands }` を返すと、その個体の状態が更新されます。

```ts
onThink(ctx) {
    const nextSkill = param.num(ctx.state, "nextSkill", 0);
    if (ctx.tick < nextSkill) {
        return { commands: [cmd.moveToward({ targetId: ctx.target?.id, speed: 0.3 })] };
    }
    return {
        state: { ...ctx.state, nextSkill: ctx.tick + 60 },
        commands: [ /* 攻撃予告 & タイマー予約 */ ],
    };
}
```

---

## 5. ボス戦ギミックの設計パターン

### パターン 1: カスタム 3D モデル装着 (`setEntityModel`)

バニラ Mob を透明化し、リソースパックの 3D モデルをパッセンジャー ItemDisplay として装着できます。フェーズ変化時にモデルを差し替えることも可能です。

```ts
onStart() {
    return {
        commands: [
            cmd.entityModel({
                slot: "display",
                itemModel: "astralrecord:boss/astral_sentinel_phase1",
                scale: 2.2,
                offset: vec.of(0, 0.5, 0),
                invisibleBase: true,
            }),
        ],
    };
}
```

### パターン 2: 予告（テレグラフ）＋遅延確定ダメージ

すべての大技は「予告描画 → タイマー予約 → `onTimer` で確定ダメージ」の 2 段階で実装するのが基本です。

- **円形範囲**: `shape: "circle"` → `cmd.damageSphere(...)`
- **ドーナツ範囲（内側安全地帯）**: `shape: "ring"` (`innerRadius`, `radius`) → `cmd.damageRing(...)`
- **前方直線／レーザー**: `shape: "box"` (`length`, `width`) → `cmd.damageBox(...)`
- **前方扇状ブレス**: `shape: "cone"` (`radius`, `angle`) → `cmd.damageCone(...)`

```ts
// onThink: 予告 + 20 tick 後に発火予約
const dir = vec.toward(ctx.self.position, ctx.target.position, true);
return {
    state: { ...ctx.state, beamOrigin: ctx.self.position, beamDir: dir },
    commands: [
        cmd.telegraph({ shape: "box", origin: ctx.self.position, direction: dir, length: 14, width: 3.2, durationTicks: 20, rgb: [255, 60, 120] }),
        cmd.timer("laser_fire", 20),
    ],
};
```

### パターン 3: フェーズ移行・無敵時間・雑魚召喚・アリーナブロック変化

- `cmd.setImmune(true)` / `cmd.setImmune(false)`: ギミック中や演出中の無敵制御
- `cmd.bossBar(title, ctx.healthRatio, color)`: ボスバーのタイトル・色・進捗更新
- `cmd.title(title, subtitle)` / `cmd.actionBar(message)`: 周辺プレイヤーへのフェーズ警告
- `cmd.spawnMob(mobId, position, maxCount)`: 配下モブの召喚（同時存在上限付き）
- `cmd.arenaBlocks(positions, block, durationTicks)`: 一時的な柱・壁・床変化。`durationTicks` 経過時、またはボス死亡・終了時に**元のブロックへ自動復元**されます。

### パターン 4: 設置ダメージ床／毒沼 (`spawnZone` + `onZoneTick`)

```ts
cmd.zone({
    zoneId: "void_mire",
    shape: "circle",
    origin: ctx.target.position,
    radius: 4.5,
    durationTicks: 120,
    tickIntervalTicks: 15,
    rgb: [150, 40, 220],
});
```

`onZoneTick(ctx)` では `ctx.playersInZone` に範囲内プレイヤー一覧が入るため、ダメージや状態異常付与、あるいは「誰も踏んでいなければ全体爆発（ギミック失敗）」といったレイドギミックも自由に組めます。

---

## 6. 自動クリーンアップ保証

モブ／ボスが死亡またはデスポーンすると、`ScriptEntityController.close()` が以下を確実に片付けます。

- 予約済みタイマー・実行中の弾丸・ゾーン・テレグラフの停止
- `setEntityModel`・`spawnDisplay`・`playSprite` で生成した表示エンティティの削除
- `setArenaBlock` で変更したブロックの原状回復
- `bossBar` の非表示化と破棄
