/** Build-time content contract; the host supplies concrete context capabilities. */
export interface ScriptIdentity {
    readonly id: string;
}

export interface Vec3 {
    readonly x: number;
    readonly y: number;
    readonly z: number;
}

export type AttackKind = "MELEE" | "RANGED" | "MAGIC";
export type ElementKind = "NONE" | "FIRE" | "ICE" | "LIGHTNING" | "LIGHT" | "DARK" | "WIND" | "EARTH" | "WATER";
export type BuffOperation = "FLAT" | "SCALAR" | "FINAL_SCALAR";
export type AreaShape = "sphere" | "radius" | "cone" | "arc" | "line";
export type ParticlePattern = "point" | "cloud" | "ring" | "line" | "arc";
export type ResourceKind = "MANA" | "ENERGY" | "SHIELD";

export interface BuffModifierSpec {
    readonly status: string;
    readonly operation: BuffOperation;
    readonly value: number;
}

export interface DamageAreaCommand {
    readonly type: "damageArea";
    readonly shape: AreaShape;
    readonly origin?: Vec3;
    readonly direction?: Vec3;
    readonly radius?: number;
    readonly height?: number;
    readonly range?: number;
    readonly angle?: number;
    readonly startAngle?: number;
    readonly endAngle?: number;
    readonly padding?: number;
    readonly maxTargets?: number;
    readonly requireLineOfSight?: boolean;
    readonly attack: AttackKind;
    readonly element?: ElementKind;
    readonly ratio: number;
    readonly knockback?: number;
    readonly hitParticle?: string;
    readonly hitSound?: string;
}

export interface DamageEntityCommand {
    readonly type: "damageEntity";
    readonly targetId: string;
    readonly attack: AttackKind;
    readonly element?: ElementKind;
    readonly ratio: number;
    readonly knockback?: number;
}

export interface HealCommand {
    readonly type: "heal";
    readonly target: "self" | "partyRadius";
    readonly amount?: number;
    readonly percentMaxHealth?: number;
    readonly radius?: number;
    readonly origin?: Vec3;
}

export interface BuffCommand {
    readonly type: "buff";
    readonly target: "self" | "entity";
    readonly targetId?: string;
    readonly buffId: string;
    readonly durationTicks: number;
    readonly negative?: boolean;
    readonly modifiers: readonly BuffModifierSpec[];
}

export interface ConditionCommand {
    readonly type: "condition";
    readonly targetId: string;
    readonly condition: string;
    readonly durationTicks: number;
    readonly power?: number;
}

export interface VelocityCommand {
    readonly type: "velocity";
    readonly forward?: number;
    readonly up?: number;
    readonly x?: number;
    readonly y?: number;
    readonly z?: number;
}

export interface TeleportCommand {
    readonly type: "teleport";
    readonly position?: Vec3;
    readonly forwardDistance?: number;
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
    readonly trailParticle?: string;
    readonly hitParticle?: string;
    readonly onHitTag?: string;
    readonly state?: Record<string, unknown>;
}

export interface ParticleCommand {
    readonly type: "particle";
    readonly pattern: ParticlePattern;
    readonly particle: string;
    readonly origin?: Vec3;
    readonly end?: Vec3;
    readonly direction?: Vec3;
    readonly radius?: number;
    readonly points?: number;
    readonly startAngle?: number;
    readonly endAngle?: number;
    readonly spacing?: number;
    readonly spread?: Vec3;
    readonly speed?: number;
    readonly count?: number;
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
    readonly amount?: number;
    readonly ratio?: number;
    readonly durationTicks?: number;
}

export interface ScheduleTimerCommand {
    readonly type: "scheduleTimer";
    readonly timerId: string;
    readonly delayTicks: number;
    readonly repeatTicks?: number;
    readonly maxRuns?: number;
    readonly state?: Record<string, unknown>;
}

export interface TelegraphCommand {
    readonly type: "telegraph";
    readonly shape: "circle" | "line" | "cone";
    readonly origin?: Vec3;
    readonly direction?: Vec3;
    readonly radius?: number;
    readonly length?: number;
    readonly angle?: number;
    readonly durationTicks: number;
    readonly particle?: string;
}

export interface MoveTowardCommand {
    readonly type: "moveToward";
    readonly targetId?: string;
    readonly position?: Vec3;
    readonly speed?: number;
}

export interface AnnounceCommand {
    readonly type: "announce";
    readonly message: string;
    readonly radius?: number;
}

export interface SetPhaseCommand {
    readonly type: "setPhase";
    readonly phase: number;
}

export type DisplayBillboard = "fixed" | "vertical" | "horizontal" | "center";
export type BossBarColor = "pink" | "blue" | "red" | "green" | "yellow" | "purple" | "white";

export interface SpawnDisplayCommand {
    readonly type: "spawnDisplay";
    readonly kind?: "item" | "block";
    readonly material?: string;
    readonly itemModel?: string;
    readonly block?: string;
    readonly origin?: Vec3;
    readonly end?: Vec3;
    readonly scale?: number | Vec3;
    readonly endScale?: number | Vec3;
    readonly yaw?: number;
    readonly pitch?: number;
    readonly billboard?: DisplayBillboard;
    readonly durationTicks?: number;
    readonly interpolationTicks?: number;
    readonly glowing?: boolean;
}

export interface PlaySpriteCommand {
    readonly type: "playSprite";
    readonly font?: string;
    readonly frames: readonly string[];
    readonly origin?: Vec3;
    readonly scale?: number;
    readonly frameTicks?: number;
    readonly billboard?: DisplayBillboard;
}

export interface SetEntityModelCommand {
    readonly type: "setEntityModel";
    readonly itemModel?: string;
    readonly material?: string;
    readonly slot?: "head" | "mainhand" | "offhand" | "display";
    readonly scale?: number | Vec3;
    readonly offset?: Vec3;
    readonly invisibleBase?: boolean;
    readonly clear?: boolean;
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

export type ScriptCommand =
    | DamageAreaCommand
    | DamageEntityCommand
    | HealCommand
    | BuffCommand
    | ConditionCommand
    | VelocityCommand
    | TeleportCommand
    | SpawnProjectileCommand
    | ParticleCommand
    | SoundCommand
    | RecoverResourceCommand
    | ScheduleTimerCommand
    | TelegraphCommand
    | MoveTowardCommand
    | AnnounceCommand
    | SetPhaseCommand
    | SpawnDisplayCommand
    | PlaySpriteCommand
    | SetEntityModelCommand
    | SetImmuneCommand
    | BossBarCommand
    | SpawnMobCommand;

export interface EntitySnapshot {
    readonly id: string;
    readonly name: string;
    readonly position: Vec3;
    readonly eyePosition: Vec3;
    readonly direction: Vec3;
    readonly health: number;
    readonly maxHealth: number;
    readonly distance?: number;
}

export interface SkillCastContext {
    readonly skillId: string;
    readonly caster: EntitySnapshot;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly sigils: readonly string[];
    readonly weaponTag: string;
    readonly nearbyEnemies: readonly EntitySnapshot[];
}

export interface SkillTimerContext {
    readonly skillId: string;
    readonly timerId: string;
    readonly runIndex: number;
    readonly caster: EntitySnapshot;
    readonly params: Readonly<Record<string, unknown>>;
    readonly stats: Readonly<Record<string, number>>;
    readonly state: Readonly<Record<string, unknown>>;
    readonly nearbyEnemies: readonly EntitySnapshot[];
}

export interface SkillProjectileHitContext {
    readonly skillId: string;
    readonly tag: string;
    readonly reason: "entity" | "block" | "range";
    readonly impactPosition: Vec3;
    readonly direction: Vec3;
    readonly target?: EntitySnapshot;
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
}
export interface BossDefinition<EncounterContext = BossEventContext> extends ScriptIdentity {
    readonly onStart?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onThink?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onHealthChanged?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onTimer?: (context: EncounterContext) => EntityExecutionResult | void;
    readonly onEnd?: (context: EncounterContext) => EntityExecutionResult | void;
}
export interface MobDefinition<MobContext = MobEventContext> extends ScriptIdentity {
    readonly onStart?: (context: MobContext) => EntityExecutionResult | void;
    readonly onThink?: (context: MobContext) => EntityExecutionResult | void;
    readonly onDamaged?: (context: MobContext) => EntityExecutionResult | void;
    readonly onTimer?: (context: MobContext) => EntityExecutionResult | void;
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
