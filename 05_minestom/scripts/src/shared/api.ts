/**
 * AstralRecord TypeScript コンテンツランタイム契約 (@astralrecord/api)
 *
 * スキル (defineSkill)、モブ (defineMob)、ボス (defineBoss) のすべてを
 * TypeScript + リソースパック + マスターデータのみで記述するための型定義。
 */

export interface ScriptIdentity {
    readonly id: string;
}

export interface Vec3 {
    readonly x: number;
    readonly y: number;
    readonly z: number;
}

export type RgbColor = readonly [number, number, number];

export type AttackKind = "MELEE" | "RANGED" | "MAGIC";
export type ElementKind =
    | "NONE"
    | "FIRE"
    | "ICE"
    | "LIGHTNING"
    | "LIGHT"
    | "DARK"
    | "WIND"
    | "EARTH"
    | "WATER";
export type ConditionKind =
    | "BURNING"
    | "FROZEN"
    | "CHILLED"
    | "SHOCKED"
    | "POISON"
    | "BLINDNESS"
    | "WEAKNESS"
    | "HEALING_INHIBITION";
export type CrowdControlKind = "STUN" | "ROOT" | "SILENCE";
export type BuffOperation = "FLAT" | "SCALAR" | "FINAL_SCALAR";
export type AreaShape =
    | "sphere"
    | "radius"
    | "cone"
    | "arc"
    | "line"
    | "ring"
    | "box"
    | "rect"
    | "cross"
    | "cylinder"
    | "beam"
    | "ray"
    | "cuboid";
export type TelegraphShape =
    | "circle"
    | "ring"
    | "line"
    | "cone"
    | "arc"
    | "box"
    | "rect"
    | "cross"
    | "sphere"
    | "cylinder"
    | "beam"
    | "ray"
    | "cuboid";
export type ZoneShape = "circle" | "ring" | "line";
export type ParticlePattern =
    | "point"
    | "cloud"
    | "ring"
    | "line"
    | "arc"
    | "helix"
    | "sphere"
    | "dust";
export type ResourceKind = "MANA" | "ENERGY" | "SHIELD";
export type DisplayBillboard = "fixed" | "vertical" | "horizontal" | "center";
export type ViewerFilter = "all" | "java" | "bedrock";
export type Quaternion = readonly [number, number, number, number];
export type BossBarColor = "pink" | "blue" | "red" | "green" | "yellow" | "purple" | "white";

export interface BuffModifierSpec {
    readonly status: string;
    readonly operation: BuffOperation;
    readonly value: number;
}

/* ============================================================================
 * 汎用アクションコマンド（Skill / Mob / Boss 共通プリミティブ）
 * ========================================================================== */

export interface RecoverOnHitSpec {
    readonly resource: ResourceKind;
    readonly amount?: number;
    readonly ratio?: number;
}

export interface OnHitTimerSpec {
    readonly timerId: string;
    readonly delayTicks: number;
    readonly state?: Record<string, unknown>;
}

export interface DamageAreaCommand {
    readonly type: "damageArea";
    readonly shape: AreaShape;
    readonly origin?: Vec3;
    readonly direction?: Vec3;
    readonly radius?: number;
    /** shape="ring" 時の内径 */
    readonly innerRadius?: number;
    readonly height?: number;
    readonly range?: number;
    /** shape="box" 時の長さ（未指定時は range を使用） */
    readonly length?: number;
    /** shape="box" 時の幅 */
    readonly width?: number;
    readonly angle?: number;
    readonly startAngle?: number;
    readonly endAngle?: number;
    readonly padding?: number;
    /** shape="beam"/"ray" 時に壁・床に当たった位置で射程を打ち切るか（既定 true） */
    readonly clipBlocks?: boolean;
    readonly maxTargets?: number;
    readonly requireLineOfSight?: boolean;
    /** 命中判定から除外するエンティティ UUID 一覧 */
    readonly excludeTargetIds?: readonly string[];
    readonly attack: AttackKind;
    readonly element?: ElementKind;
    readonly ratio: number;
    /** 防御貫通率 (0.0 .. 1.0) */
    readonly defensePenetration?: number;
    /** 追加クリティカル率 (% ポイント加算) */
    readonly bonusCritRate?: number;
    /** 追加超星会心率 (% ポイント加算, 0..100) */
    readonly bonusSuperCritRate?: number;
    /** シールド特効倍率 (既定 1.0) */
    readonly shieldDamageMultiplier?: number;
    /** 削った敵シールドの術者への吸収割合 (0.0 .. 2.0) */
    readonly shieldAbsorbRatio?: number;
    /** 対象最大 HP 割合ダメージ加算 (0.0 .. 1.0) */
    readonly maxHealthDamageRatio?: number;
    /** 確定クリティカル・必中 */
    readonly guaranteedCrit?: boolean;
    /** 与ダメージに対するHP吸収割合 (0.0 .. 1.0, スキルのみ) */
    readonly lifestealRatio?: number;
    /** 命中ごとに発動するリソース回復 */
    readonly recoverOnHit?: RecoverOnHitSpec;
    readonly knockback?: number;
    readonly hitParticle?: string;
    readonly hitDisplayModel?: string;
    readonly hitDisplayScale?: number | Vec3;
    readonly hitDisplayDurationTicks?: number;
    readonly hitSound?: string;
    /** 1体以上へ実際に命中した時のみ予約される追撃タイマー（state.hitTargetIds に命中対象 UUID 配列を自動付与） */
    readonly onHitTimer?: OnHitTimerSpec;
}

export interface DamageEntityCommand {
    readonly type: "damageEntity";
    readonly targetId: string;
    readonly attack: AttackKind;
    readonly element?: ElementKind;
    readonly ratio: number;
    readonly defensePenetration?: number;
    readonly bonusCritRate?: number;
    readonly bonusSuperCritRate?: number;
    readonly shieldDamageMultiplier?: number;
    readonly shieldAbsorbRatio?: number;
    readonly maxHealthDamageRatio?: number;
    readonly guaranteedCrit?: boolean;
    readonly lifestealRatio?: number;
    readonly recoverOnHit?: RecoverOnHitSpec;
    readonly requireLineOfSight?: boolean;
    readonly losOrigin?: Vec3;
    readonly knockback?: number;
    readonly hitParticle?: string;
    readonly hitDisplayModel?: string;
    readonly hitDisplayScale?: number | Vec3;
    readonly hitDisplayDurationTicks?: number;
    readonly hitSound?: string;
    readonly onHitTimer?: OnHitTimerSpec;
}

export interface HealCommand {
    readonly type: "heal";
    readonly target: "self" | "entity" | "partyRadius";
    readonly targetId?: string;
    readonly amount?: number;
    readonly percentMaxHealth?: number;
    readonly radius?: number;
    readonly origin?: Vec3;
}

export interface ShieldCommand {
    readonly type: "shield";
    readonly target?: "self" | "entity" | "partyRadius";
    readonly targetId?: string;
    readonly amount?: number;
    readonly percentMaxHealth?: number;
    /** 一時シールド持続 tick（0または未指定なら通常シールド回復） */
    readonly durationTicks?: number;
    readonly radius?: number;
    readonly origin?: Vec3;
}

export interface BuffCommand {
    readonly type: "buff";
    readonly target: "self" | "entity" | "partyRadius" | "enemiesRadius";
    readonly targetId?: string;
    readonly origin?: Vec3;
    readonly radius?: number;
    readonly buffId: string;
    readonly durationTicks: number;
    readonly negative?: boolean;
    readonly modifiers: readonly BuffModifierSpec[];
}

export interface RemoveBuffCommand {
    readonly type: "removeBuff";
    readonly target?: "self" | "entity";
    readonly targetId?: string;
    readonly buffId: string;
}

export interface CleanseCommand {
    readonly type: "cleanse";
    readonly target?: "self" | "entity" | "partyRadius";
    readonly targetId?: string;
    readonly origin?: Vec3;
    readonly radius?: number;
}

export interface ConditionCommand {
    readonly type: "condition";
    /** 単体指定。省略して origin + radius を指定すると範囲付与 */
    readonly targetId?: string;
    readonly origin?: Vec3;
    readonly radius?: number;
    readonly condition: ConditionKind | string;
    readonly durationTicks: number;
    readonly power?: number;
    /** 付与確率 % (0..100, 既定 100) */
    readonly chance?: number;
    readonly attack?: AttackKind;
}

export interface CrowdControlCommand {
    readonly type: "crowdControl";
    readonly kind: CrowdControlKind;
    readonly targetId?: string;
    readonly origin?: Vec3;
    readonly radius?: number;
    readonly durationTicks: number;
    readonly chance?: number;
}

export interface SetTagCommand {
    readonly type: "setTag";
    readonly target?: "self" | "entity" | "enemiesRadius" | "partyRadius";
    readonly targetId?: string;
    readonly origin?: Vec3;
    readonly radius?: number;
    readonly key: string;
    readonly value?: number;
    readonly durationTicks?: number;
}

export interface AddStackCommand {
    readonly type: "addStack";
    readonly target?: "self" | "entity" | "enemiesRadius" | "partyRadius";
    readonly targetId?: string;
    readonly origin?: Vec3;
    readonly radius?: number;
    readonly key: string;
    readonly delta?: number;
    readonly max?: number;
    readonly durationTicks?: number;
}

export interface ConsumeStackCommand {
    readonly type: "consumeStack";
    readonly target?: "self" | "entity";
    readonly targetId?: string;
    readonly key: string;
    readonly amount?: number;
}

export interface ClearTagCommand {
    readonly type: "clearTag";
    readonly target?: "self" | "entity";
    readonly targetId?: string;
    readonly key: string;
}

export interface SetInvulnerableCommand {
    readonly type: "setInvulnerable";
    readonly target?: "self" | "entity" | "partyRadius";
    readonly targetId?: string;
    readonly origin?: Vec3;
    readonly radius?: number;
    readonly durationTicks: number;
}

export interface SetDamageGuardCommand {
    readonly type: "setDamageGuard";
    readonly target?: "self" | "entity" | "partyRadius";
    readonly targetId?: string;
    readonly origin?: Vec3;
    readonly radius?: number;
    readonly guardId: string;
    readonly durationTicks: number;
    /** 0 または未指定で期間中無制限、1以上で回数消費 */
    readonly charges?: number;
    /** 被ダメージ倍率 (0.0=完全無効, 0.5=50%軽減, 1.0=変化なし) */
    readonly damageMultiplier?: number;
    /** 攻撃者への反射倍率 (0.0..5.0) */
    readonly reflectRatio?: number;
    /** true で対象プレイヤーの被ダメージを術者へ肩代わり */
    readonly redirectToCaster?: boolean;
    readonly redirectRatio?: number;
    readonly redirectRange?: number;
    /** 致死ダメージ回避（HP 復元） */
    readonly preventDeath?: boolean;
    readonly reviveHealthRatio?: number;
    /** 発動時に術者の onTimer へ通知する timerId（state に victimId / attackerId / damageAmount / deathPrevented 付与） */
    readonly onTriggerTimerId?: string;
    readonly state?: Record<string, unknown>;
}

export interface RemoveDamageGuardCommand {
    readonly type: "removeDamageGuard";
    readonly target?: "self" | "entity" | "partyRadius";
    readonly targetId?: string;
    readonly origin?: Vec3;
    readonly radius?: number;
    readonly guardId: string;
}

export interface TauntCommand {
    readonly type: "taunt";
    readonly targetId?: string;
    readonly origin?: Vec3;
    readonly radius?: number;
    readonly durationTicks: number;
}

export interface CooldownCommand {
    readonly type: "cooldown";
    readonly action: "clear" | "clearAll" | "reduce" | "set";
    readonly skillId?: string;
    readonly ticks?: number;
}

export interface VelocityCommand {
    readonly type: "velocity";
    readonly forward?: number;
    readonly up?: number;
    readonly x?: number;
    readonly y?: number;
    readonly z?: number;
}

// モブ用。地形と衝突を確認し、onTimer の state.landing に着地候補を返す（不可なら未定義）。
export interface PlanLeapCommand {
    readonly type: "planLeap";
    readonly position: Vec3;
    readonly airTicks: number;
    readonly timerId: string;
}

// 予告した着地点まで移動し、踏み切りと着地のそれぞれに成功したときだけ onTimer を呼ぶ。
export interface LeapCommand extends Omit<PlanLeapCommand, "type"> {
    readonly type: "leap";
    readonly launchTimerId?: string;
    readonly delayTicks: number;
}

export interface TeleportCommand {
    readonly type: "teleport";
    readonly position?: Vec3;
    readonly forwardDistance?: number;
    /** 指定エンティティの背後に瞬間移動する */
    readonly targetId?: string;
    readonly behindDistance?: number;
}

export interface PullCommand {
    readonly type: "pull";
    readonly origin?: Vec3;
    readonly radius: number;
    /** 正の値で吸引、負の値で吹き飛ばし */
    readonly strength: number;
    readonly upward?: number;
    readonly maxTargets?: number;
}

export interface SpawnProjectileCommand {
    readonly type: "spawnProjectile";
    readonly origin?: Vec3;
    readonly direction?: Vec3;
    readonly speed: number;
    readonly range: number;
    readonly hitRadius?: number;
    readonly piercing?: boolean;
    readonly maxHits?: number;
    /** 敵への命中判定 (既定 true) */
    readonly hitEnemies?: boolean;
    /** 味方への命中判定 (既定 false) */
    readonly hitAllies?: boolean;
    /** hitAllies=true 時に術者自身へも命中させるか (既定 false) */
    readonly hitSelf?: boolean;
    /** 誘導の強さ (0.0 .. 1.0) */
    readonly homingStrength?: number;
    /** 誘導索敵半径 */
    readonly homingRange?: number;
    /** 1 tick あたりの重力落下加速度 (例: 0.04) */
    readonly gravity?: number;
    /** 壁・地面での反射回数 (0..8) */
    readonly bounces?: number;
    /** 弾の見た目として追従させるリソースパック3Dモデル (例: "astralrecord:skills/fire_orb") */
    readonly itemModel?: string;
    readonly material?: string;
    readonly modelScale?: number | Vec3;
    /** 弾の 3D モデルを進行軸 (Z 軸) 周りに毎 tick 回転させる角度 (度) */
    readonly modelSpinDegPerTick?: number;
    /** 軌跡・着弾パーティクルの送信対象 (itemModel 指定時は既定 "bedrock") */
    readonly particleViewers?: ViewerFilter;
    /** Mob/Boss 発射時の即時ダメージ倍率（onProjectileHit 省略時にも適用） */
    readonly ratio?: number;
    readonly attack?: AttackKind;
    readonly element?: ElementKind;
    readonly trailParticle?: string;
    readonly hitParticle?: string;
    readonly onHitTag?: string;
    readonly state?: Record<string, unknown>;
}

export interface SpawnZoneCommand {
    readonly type: "spawnZone";
    readonly zoneId: string;
    readonly shape?: ZoneShape;
    readonly origin?: Vec3;
    readonly direction?: Vec3;
    readonly radius?: number;
    readonly innerRadius?: number;
    readonly length?: number;
    readonly width?: number;
    readonly durationTicks: number;
    readonly tickIntervalTicks?: number;
    readonly particle?: string;
    readonly rgb?: RgbColor;
    readonly itemModel?: string;
    readonly material?: string;
    readonly modelScale?: number | Vec3;
    readonly followCaster?: boolean;
    readonly state?: Record<string, unknown>;
}

export interface SpawnSummonCommand {
    readonly type: "spawnSummon";
    readonly summonId: string;
    readonly origin?: Vec3;
    readonly durationTicks: number;
    readonly tickIntervalTicks?: number;
    readonly maxCount?: number;
    readonly followCaster?: boolean;
    readonly orbitRadius?: number;
    readonly orbitSpeedDeg?: number;
    readonly heightOffset?: number;
    readonly itemModel?: string;
    readonly material?: string;
    readonly modelScale?: number | Vec3;
    readonly particle?: string;
    readonly rgb?: RgbColor;
    readonly state?: Record<string, unknown>;
}

export interface DespawnSummonCommand {
    readonly type: "despawnSummon";
    readonly summonId?: string;
}

export interface ParticleCommand {
    readonly type: "particle";
    readonly pattern: ParticlePattern;
    readonly particle?: string;
    readonly origin?: Vec3;
    readonly end?: Vec3;
    readonly direction?: Vec3;
    readonly radius?: number;
    readonly innerRadius?: number;
    readonly height?: number;
    readonly turns?: number;
    readonly points?: number;
    readonly startAngle?: number;
    readonly endAngle?: number;
    readonly spacing?: number;
    readonly spread?: Vec3;
    readonly speed?: number;
    readonly count?: number;
    /** pattern="dust" 時の RGB (0..255) */
    readonly rgb?: RgbColor;
    /** pattern="dust" 時の粒子サイズ (0.1..4.0) */
    readonly size?: number;
    /** パーティクルの表示対象 ("all" | "java" | "bedrock", 既定 "all") */
    readonly viewers?: ViewerFilter;
}

export interface SoundCommand {
    readonly type: "sound";
    readonly sound: string;
    readonly origin?: Vec3;
    readonly volume?: number;
    readonly pitch?: number;
}

export interface RecoverResourceCommand {
    readonly type: "recoverResource";
    readonly resource: ResourceKind;
    /** 負の値を指定するとリソースを消費する */
    readonly amount?: number;
    readonly ratio?: number;
    readonly durationTicks?: number;
    /** true の場合、回復阻害中は正の回復を抑止する */
    readonly respectHealingBlocked?: boolean;
}

export interface ScheduleTimerCommand {
    readonly type: "scheduleTimer";
    readonly timerId: string;
    readonly delayTicks: number;
    readonly repeatTicks?: number;
    readonly maxRuns?: number;
    /** true の場合、ティックスレッド上で同期評価して非同期往復の 1〜2 tick 遅延を避ける（Skill の軽量監視タイマー向け、既定 false） */
    readonly sync?: boolean;
    /** false の場合、nearbyEnemies / nearbyAllies の毎ティック探索と JSON 化を省略する（既定 true） */
    readonly includeNearby?: boolean;
    readonly state?: Record<string, unknown>;
}

export interface CancelTimerCommand {
    readonly type: "cancelTimer";
    readonly timerId: string;
}

export interface TelegraphCommand {
    readonly type: "telegraph";
    readonly shape: TelegraphShape;
    /** モブの攻撃予約を cancelTimer で取り消す際に予告も消すための ID */
    readonly timerId?: string;
    readonly origin?: Vec3;
    readonly direction?: Vec3;
    readonly radius?: number;
    readonly innerRadius?: number;
    readonly length?: number;
    readonly width?: number;
    /** 3D 立体形状（cylinder / cuboid）の高さ */
    readonly height?: number;
    readonly angle?: number;
    /** shape="arc" 時の開始・終了角度（度） */
    readonly startAngle?: number;
    readonly endAngle?: number;
    /** shape="beam"/"ray" 時に壁・床の衝突位置で予告を打ち切るか（既定 true） */
    readonly clipBlocks?: boolean;
    readonly durationTicks: number;
    readonly particle?: string;
    readonly rgb?: RgbColor;
}

export interface MoveTowardCommand {
    readonly type: "moveToward";
    readonly targetId?: string;
    readonly position?: Vec3;
    readonly speed?: number;
}

export interface LookAtCommand {
    readonly type: "lookAt";
    readonly targetId?: string;
    readonly position?: Vec3;
}

export interface AnnounceCommand {
    readonly type: "announce";
    readonly message: string;
    readonly radius?: number;
}

export interface TitleCommand {
    readonly type: "title";
    readonly title: string;
    readonly subtitle?: string;
    readonly fadeInTicks?: number;
    readonly stayTicks?: number;
    readonly fadeOutTicks?: number;
    readonly radius?: number;
    readonly target?: "self" | "nearby";
}

export interface ActionBarCommand {
    readonly type: "actionBar";
    readonly message: string;
    readonly radius?: number;
    readonly target?: "self" | "nearby";
}

export interface SetPhaseCommand {
    readonly type: "setPhase";
    readonly phase: number;
}

export interface CustomModelDataSpec {
    readonly floats?: readonly number[];
    readonly flags?: readonly boolean[];
    readonly strings?: readonly string[];
    readonly colors?: readonly number[];
}

export interface AnimatedPoseSpec {
    readonly frames?: number;
    readonly curve?: "raise" | "slam" | "roar" | "hold";
}

export interface DisplayKeyframe {
    /** スポーンからの経過 tick でこのキーフレームを適用するタイミング (1以上) */
    readonly atTick: number;
    /** このキーフレームから次状態へのクライアント補間時間 (tick) */
    readonly durationTicks: number;
    readonly scale?: number | Vec3;
    readonly translation?: Vec3;
    readonly leftRotation?: Quaternion;
    readonly rightRotation?: Quaternion;
    readonly position?: Vec3;
    readonly yaw?: number;
    readonly pitch?: number;
    readonly text?: string;
    readonly color?: RgbColor;
    readonly customModelData?: CustomModelDataSpec;
}

export interface SpawnDisplayCommand {
    readonly type: "spawnDisplay";
    readonly kind?: "item" | "block" | "text";
    readonly material?: string;
    readonly itemModel?: string;
    readonly customModelData?: CustomModelDataSpec;
    readonly block?: string;
    readonly font?: string;
    readonly text?: string;
    readonly color?: RgbColor;
    readonly backgroundColor?: number;
    readonly seeThrough?: boolean;
    readonly shadow?: boolean;
    readonly origin?: Vec3;
    readonly end?: Vec3;
    /** 指定エンティティの座標に毎 tick 追従させる */
    readonly followEntityId?: string;
    readonly offset?: Vec3;
    readonly translation?: Vec3;
    readonly scale?: number | Vec3;
    readonly endScale?: number | Vec3;
    readonly leftRotation?: Quaternion;
    readonly rightRotation?: Quaternion;
    readonly yaw?: number;
    readonly pitch?: number;
    readonly billboard?: DisplayBillboard;
    readonly brightness?: readonly [number, number];
    readonly durationTicks?: number;
    readonly interpolationTicks?: number;
    readonly glowing?: boolean;
    readonly viewers?: ViewerFilter;
    readonly keyframes?: readonly DisplayKeyframe[];
}

export interface PlaySpriteCommand {
    readonly type: "playSprite";
    readonly font?: string;
    readonly frames: readonly string[];
    readonly origin?: Vec3;
    readonly scale?: number;
    readonly frameTicks?: number;
    readonly billboard?: DisplayBillboard;
    readonly viewers?: ViewerFilter;
}

export interface SetEntityModelCommand {
    readonly type: "setEntityModel";
    readonly itemModel?: string;
    readonly material?: string;
    readonly customModelData?: CustomModelDataSpec;
    readonly slot?: "head" | "mainhand" | "offhand" | "display";
    readonly scale?: number | Vec3;
    readonly offset?: Vec3;
    readonly invisibleBase?: boolean;
    readonly animated?: boolean;
    readonly mode?: "static" | "animated";
    readonly cycleBlocks?: number;
    readonly gaitLevels?: number;
    readonly walkForwardKey?: string;
    readonly walkBackwardKey?: string;
    readonly hurtFlashTicks?: number;
    readonly hideBaseForJava?: boolean;
    readonly viewers?: ViewerFilter;
    readonly poses?: Readonly<Record<string, number | AnimatedPoseSpec>>;
    readonly clear?: boolean;
}

export interface SetEntityPoseCommand {
    readonly type: "setEntityPose";
    readonly pose?: string | null;
    readonly durationTicks?: number;
}

export interface SetImmuneCommand {
    readonly type: "setImmune";
    readonly immune: boolean;
}

export interface BossBarCommand {
    readonly type: "bossBar";
    readonly action?: "show" | "clear";
    readonly title?: string;
    readonly progress?: number;
    readonly color?: BossBarColor;
    readonly radius?: number;
}

export interface SpawnMobCommand {
    readonly type: "spawnMob";
    readonly mobId: string;
    readonly position?: Vec3;
    readonly level?: number;
    readonly maxCount?: number;
}

export interface SetArenaBlockCommand {
    readonly type: "setArenaBlock";
    readonly positions: readonly Vec3[];
    readonly block: string;
    /** 自動復元までの tick。省略・0 の場合は Mob/Boss 終了時に自動復元 */
    readonly durationTicks?: number;
}

export type ScriptCommand =
    | DamageAreaCommand
    | DamageEntityCommand
    | HealCommand
    | ShieldCommand
    | BuffCommand
    | RemoveBuffCommand
    | CleanseCommand
    | ConditionCommand
    | CrowdControlCommand
    | SetTagCommand
    | AddStackCommand
    | ConsumeStackCommand
    | ClearTagCommand
    | SetInvulnerableCommand
    | SetDamageGuardCommand
    | RemoveDamageGuardCommand
    | TauntCommand
    | CooldownCommand
    | VelocityCommand
    | PlanLeapCommand
    | LeapCommand
    | TeleportCommand
    | PullCommand
    | SpawnProjectileCommand
    | SpawnZoneCommand
    | SpawnSummonCommand
    | DespawnSummonCommand
    | ParticleCommand
    | SoundCommand
    | RecoverResourceCommand
    | ScheduleTimerCommand
    | CancelTimerCommand
    | TelegraphCommand
    | MoveTowardCommand
    | LookAtCommand
    | AnnounceCommand
    | TitleCommand
    | ActionBarCommand
    | SetPhaseCommand
    | SpawnDisplayCommand
    | PlaySpriteCommand
    | SetEntityModelCommand
    | SetEntityPoseCommand
    | SetImmuneCommand
    | BossBarCommand
    | SpawnMobCommand
    | SetArenaBlockCommand;

/* ============================================================================
 * コンテキスト / 戻り値契約
 * ========================================================================== */

export interface EntitySnapshot {
    readonly id: string;
    readonly name: string;
    readonly position: Vec3;
    readonly eyePosition: Vec3;
    readonly direction: Vec3;
    readonly health: number;
    readonly maxHealth: number;
    readonly onGround?: boolean;
    readonly sneaking?: boolean;
    readonly mana?: number;
    readonly energy?: number;
    readonly manaRatio?: number;
    readonly distance?: number;
    readonly visible?: boolean;
    readonly shield?: number;
    /** 対象に現在付与されている状態異常名の一覧（例: "SHOCKED", "BURNING"） */
    readonly conditions?: readonly string[];
    /** 対象に現在付与されている行動阻害 CC 一覧（"STUN" | "ROOT" | "SILENCE"） */
    readonly crowdControls?: readonly string[];
    /** 対象に現在付与されているバフ ID 一覧 */
    readonly buffs?: readonly string[];
    /** 対象に現在付与されている汎用タグ／スタック値 */
    readonly tags?: Readonly<Record<string, number>>;
}

export interface SigilBehaviorSpec {
    readonly id: string;
    readonly params: Readonly<Record<string, unknown>>;
}

export interface SkillCastContext {
    readonly skillId: string;
    readonly skillLevel?: number;
    readonly caster: EntitySnapshot;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly sigils: readonly string[];
    readonly sigilBehaviors?: readonly SigilBehaviorSpec[];
    readonly weaponTag: string;
    readonly nearbyEnemies: readonly EntitySnapshot[];
    readonly nearbyAllies?: readonly EntitySnapshot[];
}

export interface SkillTimerContext {
    readonly skillId: string;
    readonly skillLevel?: number;
    readonly timerId: string;
    readonly runIndex: number;
    readonly caster: EntitySnapshot;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly sigilBehaviors?: readonly SigilBehaviorSpec[];
    readonly state: Readonly<Record<string, unknown>>;
    readonly nearbyEnemies: readonly EntitySnapshot[];
    readonly nearbyAllies?: readonly EntitySnapshot[];
}

export interface SkillProjectileHitContext {
    readonly skillId: string;
    readonly tag: string;
    readonly reason: "entity" | "block" | "range";
    readonly hitAlly?: boolean;
    readonly impactPosition: Vec3;
    readonly direction: Vec3;
    readonly target?: EntitySnapshot;
    readonly caster: EntitySnapshot;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly sigilBehaviors?: readonly SigilBehaviorSpec[];
    readonly state: Readonly<Record<string, unknown>>;
    readonly nearbyEnemies?: readonly EntitySnapshot[];
}

export interface SkillZoneTickContext {
    readonly skillId: string;
    readonly zoneId: string;
    readonly tickIndex: number;
    readonly origin: Vec3;
    readonly radius: number;
    readonly caster: EntitySnapshot;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly sigilBehaviors?: readonly SigilBehaviorSpec[];
    readonly state: Readonly<Record<string, unknown>>;
    readonly enemiesInZone: readonly EntitySnapshot[];
    readonly alliesInZone: readonly EntitySnapshot[];
}

export interface SkillSummonTickContext {
    readonly skillId: string;
    readonly summonId: string;
    readonly tickIndex: number;
    readonly origin: Vec3;
    readonly caster: EntitySnapshot;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly sigilBehaviors?: readonly SigilBehaviorSpec[];
    readonly state: Readonly<Record<string, unknown>>;
    readonly nearbyEnemies: readonly EntitySnapshot[];
    readonly nearbyAllies: readonly EntitySnapshot[];
}

export interface SkillSummonTickResult extends SkillExecutionResult {
    readonly despawn?: boolean;
}

export interface SkillBeforeDamagedContext {
    readonly skillId: string;
    readonly skillLevel?: number;
    readonly event: "onBeforeDamaged";
    readonly caster: EntitySnapshot;
    readonly target?: EntitySnapshot;
    readonly damageAmount: number;
    readonly fatal: boolean;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly sigils: readonly string[];
    readonly sigilBehaviors?: readonly SigilBehaviorSpec[];
    readonly weaponTag: string;
    readonly nearbyEnemies: readonly EntitySnapshot[];
    readonly nearbyAllies?: readonly EntitySnapshot[];
}

export interface SkillBeforeDamagedResult extends SkillExecutionResult {
    readonly cancelDamage?: boolean;
    readonly damageMultiplier?: number;
    readonly reflectRatio?: number;
    readonly preventDeath?: boolean;
    readonly reviveHealthRatio?: number;
}

export interface SkillCastPassiveContext {
    readonly skillId: string;
    readonly event: "onSkillCast";
    readonly castSkillId: string;
    readonly castImplementationId: string;
    readonly castWeaponTag: string;
    readonly caster: EntitySnapshot;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly sigils: readonly string[];
    readonly sigilBehaviors?: readonly SigilBehaviorSpec[];
    readonly weaponTag: string;
    readonly nearbyEnemies: readonly EntitySnapshot[];
    readonly nearbyAllies?: readonly EntitySnapshot[];
}

export interface SkillPassiveEventContext {
    readonly skillId: string;
    readonly event: "onNormalAttack" | "onDamaged" | "onDodge" | "onKill";
    readonly caster: EntitySnapshot;
    readonly target?: EntitySnapshot;
    readonly damageAmount?: number;
    readonly perfectDodge?: boolean;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly sigils: readonly string[];
    readonly sigilBehaviors?: readonly SigilBehaviorSpec[];
    readonly weaponTag: string;
    readonly nearbyEnemies: readonly EntitySnapshot[];
}

export interface SkillTickContext {
    readonly skillId: string;
    readonly tick: number;
    readonly sneaking: boolean;
    readonly casting: boolean;
    readonly inInputSeat: boolean;
    readonly healingBlocked?: boolean;
    readonly lastAttackTick: number;
    readonly lastSkillCastTick: number;
    readonly lastDamagedTick: number;
    readonly lastUnsneakTick: number;
    readonly caster: EntitySnapshot;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly sigils: readonly string[];
    readonly sigilBehaviors?: readonly SigilBehaviorSpec[];
    readonly weaponTag: string;
    readonly state: Readonly<Record<string, unknown>>;
    readonly nearbyEnemies: readonly EntitySnapshot[];
    readonly nearbyAllies?: readonly EntitySnapshot[];
}

export interface SkillDeactivateContext {
    readonly skillId: string;
    readonly caster: EntitySnapshot;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly state: Readonly<Record<string, unknown>>;
}

export interface SkillExecutionResult {
    readonly accepted?: boolean;
    readonly cooldownOverrideTicks?: number;
    readonly state?: Record<string, unknown>;
    readonly commands?: readonly ScriptCommand[];
}

export interface MobEventContext {
    readonly mobId: string;
    readonly entityId: string;
    readonly tick: number;
    readonly phase: number;
    readonly self: EntitySnapshot;
    readonly target?: EntitySnapshot;
    readonly nearbyPlayers: readonly EntitySnapshot[];
    readonly stats: Readonly<Record<string, number>>;
    readonly params: Readonly<Record<string, unknown>>;
    readonly state: Readonly<Record<string, unknown>>;
    readonly timerId?: string;
    readonly damageAmount?: number;
    readonly attackerId?: string;
    readonly zoneId?: string;
    readonly zoneOrigin?: Vec3;
    readonly zoneTickIndex?: number;
    readonly playersInZone?: readonly EntitySnapshot[];
    readonly projectileTag?: string;
    readonly projectileReason?: "entity" | "block" | "range";
    readonly impactPosition?: Vec3;
    readonly impactDirection?: Vec3;
    readonly hitTarget?: EntitySnapshot;
}

export interface BossEventContext extends MobEventContext {
    readonly healthRatio: number;
    readonly previousHealthRatio?: number;
}

export interface EntityExecutionResult {
    readonly phase?: number;
    readonly state?: Record<string, unknown>;
    readonly commands?: readonly ScriptCommand[];
}

export interface SkillDefinition<CastContext = SkillCastContext> extends ScriptIdentity {
    readonly onCast?: (context: CastContext) => SkillExecutionResult | void;
    readonly onTimer?: (context: SkillTimerContext) => SkillExecutionResult | void;
    readonly onProjectileHit?: (context: SkillProjectileHitContext) => SkillExecutionResult | void;
    readonly onZoneTick?: (context: SkillZoneTickContext) => SkillExecutionResult | void;
    readonly onSummonTick?: (context: SkillSummonTickContext) => SkillSummonTickResult | void;
    readonly onNormalAttack?: (context: SkillPassiveEventContext) => SkillExecutionResult | void;
    readonly onDamaged?: (context: SkillPassiveEventContext) => SkillExecutionResult | void;
    readonly onBeforeDamaged?: (context: SkillBeforeDamagedContext) => SkillBeforeDamagedResult | void;
    readonly onDodge?: (context: SkillPassiveEventContext) => SkillExecutionResult | void;
    readonly onKill?: (context: SkillPassiveEventContext) => SkillExecutionResult | void;
    readonly onSkillCast?: (context: SkillCastPassiveContext) => SkillExecutionResult | void;
    readonly onTick?: (context: SkillTickContext) => SkillExecutionResult | void;
    readonly onDeactivate?: (context: SkillDeactivateContext) => SkillExecutionResult | void;
}

export interface BossDefinition<EncounterContext = BossEventContext> extends ScriptIdentity {
    readonly onStart?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onThink?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onDamaged?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onHealthChanged?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onTimer?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onProjectileHit?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onZoneTick?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onEnd?: (context: EncounterContext) => EntityExecutionResult | void;
}

export interface MobDefinition<MobContext = MobEventContext> extends ScriptIdentity {
    readonly onStart?: (context: MobContext) => EntityExecutionResult | void;
    readonly onThink?: (context: MobContext) => EntityExecutionResult | void;
    readonly onDamaged?: (context: MobContext) => EntityExecutionResult | void;
    readonly onTimer?: (context: MobContext) => EntityExecutionResult | void;
    readonly onProjectileHit?: (context: MobContext) => EntityExecutionResult | void;
    readonly onZoneTick?: (context: MobContext) => EntityExecutionResult | void;
    readonly onEnd?: (context: MobContext) => EntityExecutionResult | void;
}

export function defineSkill<Context = SkillCastContext>(content: SkillDefinition<Context>): SkillDefinition<Context> {
    return Object.freeze(content);
}
export function defineBoss<Context = BossEventContext>(content: BossDefinition<Context>): BossDefinition<Context> {
    return Object.freeze(content);
}
export function defineMob<Context = MobEventContext>(content: MobDefinition<Context>): MobDefinition<Context> {
    return Object.freeze(content);
}
