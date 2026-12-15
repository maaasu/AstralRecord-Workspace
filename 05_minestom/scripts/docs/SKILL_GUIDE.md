# スキル作成仕様

Java・JSON を編集せず TypeScript・YAML・リソースパックのみでスキルを追加・反映するための仕様。詳細型は [API_REFERENCE.md](API_REFERENCE.md)、実装例は `05_minestom/scripts/src/skills/` を参照。

## 配置と紐づけ
| 役割 | 配置先 | 紐づけ |
|---|---|---|
| ロジック | `05_minestom/scripts/src/skills/<name>.ts` | `export default defineSkill({ id })` を自動検出 |
| マスターデータ | `40_filebase/30.features.skill/<name>.yml` | `implementationId` を TS の `id` に一致させる（`params` はレベル・シジル補正後に `ctx.params` へ渡される） |
| リソースパック | `50_resourcepack/` | 3Dモデル・効果音・`hud-metadata/action-ring-icons.json` |

反映: ゲーム内で `/content reload`（`all` / `skill` / `master` / `pack`。CLI は `60_tool/deploy/dev-content-reload/reload.bat`）。

## 利用できるフック
| フック | 発火タイミング |
|---|---|
| `onCast` | アクティブスキル詠唱完了時 |
| `onTimer` | `scheduleTimer` / `onHitTimer` / `setDamageGuard.onTriggerTimerId` 発火時 |
| `onProjectileHit` | 弾が敵・味方・ブロック・射程端に到達時 |
| `onZoneTick` | ゾーンの各インターバル時 |
| `onSummonTick` | 召喚オブジェクトの各インターバル時 |
| `onNormalAttack` | パッシブ装備中、通常攻撃命中時 |
| `onDamaged` | パッシブ装備中、被弾後 |
| `onBeforeDamaged` | パッシブ装備中、被弾直前（軽減・無効・反射・致死回避を返却可） |
| `onDodge` | パッシブ装備中、回避／ジャスト回避時 |
| `onKill` | パッシブ装備中、撃破時 |
| `onSkillCast` | パッシブ装備中、他アクティブスキル発動時 |
| `onTick` | パッシブ装備中、5 tick 周期（プレイヤー×スキル単位で `state` 永続） |
| `onDeactivate` | `onTick` パッシブの枠解除・切替・忘却・条件未達時 |

## 制約
- プレイヤー別状態はモジュール外変数へ持たず、`state` または `setTag`/`addStack` を使う。
- 1 フック呼び出しの実行コマンド上限は 128 件。
- 死亡・ワールド移動・切断時、タイマー・ゾーン・召喚・追従ディスプレイ・ガード・タグは自動破棄される。
