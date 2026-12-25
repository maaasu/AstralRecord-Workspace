/**
 * AstralRecord TypeScript コンテンツ作成ヘルパー (@astralrecord/kit)
 *
 * スキル・モブ・ボスを直感的かつ簡潔に記述するためのベクトル演算、
 * マスターパラメータ読み出し、コマンドビルダー、タイムライン補助関数を提供する。
 */
import type {
    ActionBarCommand,
    AddStackCommand,
    AnnounceCommand,
    AttackKind,
    BossBarColor,
    BossBarCommand,
    BuffCommand,
    BuffModifierSpec,
    CancelTimerCommand,
    CleanseCommand,
    ClearTagCommand,
    ConditionCommand,
    ConditionKind,
    ConsumeStackCommand,
    CooldownCommand,
    CrowdControlCommand,
    CrowdControlKind,
    DamageAreaCommand,
    DamageEntityCommand,
    DespawnSummonCommand,
    ElementKind,
    HealCommand,
    LeapCommand,
    LookAtCommand,
    MoveTowardCommand,
    ParticleCommand,
    PlaySpriteCommand,
    PlanLeapCommand,
    PullCommand,
    RecoverResourceCommand,
    RemoveBuffCommand,
    RemoveDamageGuardCommand,
    ResourceKind,
    RgbColor,
    ScheduleTimerCommand,
    ScriptCommand,
    SetArenaBlockCommand,
    SetDamageGuardCommand,
    SetEntityModelCommand,
    SetEntityPoseCommand,
    SetImmuneCommand,
    SetInvulnerableCommand,
    SetPhaseCommand,
    SetTagCommand,
    ShieldCommand,
    SoundCommand,
    SpawnDisplayCommand,
    SpawnMobCommand,
    SpawnProjectileCommand,
    SpawnSummonCommand,
    SpawnZoneCommand,
    TauntCommand,
    TelegraphCommand,
    TeleportCommand,
    TitleCommand,
    Vec3,
    VelocityCommand,
} from "@astralrecord/api";

/* ============================================================================
 * ベクトル・幾何ヘルパー
 * ========================================================================== */

export const vec = {
    zero: (): Vec3 => ({ x: 0, y: 0, z: 0 }),
    of: (x: number, y: number, z: number): Vec3 => ({ x, y, z }),
    add: (a: Vec3, b: Vec3): Vec3 => ({ x: a.x + b.x, y: a.y + b.y, z: a.z + b.z }),
    addY: (a: Vec3, dy: number): Vec3 => ({ x: a.x, y: a.y + dy, z: a.z }),
    sub: (a: Vec3, b: Vec3): Vec3 => ({ x: a.x - b.x, y: a.y - b.y, z: a.z - b.z }),
    mul: (a: Vec3, s: number): Vec3 => ({ x: a.x * s, y: a.y * s, z: a.z * s }),
    horizontal: (a: Vec3): Vec3 => ({ x: a.x, y: 0, z: a.z }),
    length: (a: Vec3): number => Math.hypot(a.x, a.y, a.z),
    distance: (a: Vec3, b: Vec3): number => Math.hypot(a.x - b.x, a.y - b.y, a.z - b.z),
    horizontalDistance: (a: Vec3, b: Vec3): number => Math.hypot(a.x - b.x, a.z - b.z),
    normalize: (a: Vec3, fallback: Vec3 = { x: 0, y: 0, z: 1 }): Vec3 => {
        const len = Math.hypot(a.x, a.y, a.z);
        return len > 1e-6 ? { x: a.x / len, y: a.y / len, z: a.z / len } : fallback;
    },
    lerp: (a: Vec3, b: Vec3, t: number): Vec3 => ({
        x: a.x + (b.x - a.x) * t,
        y: a.y + (b.y - a.y) * t,
        z: a.z + (b.z - a.z) * t,
    }),
    toward: (from: Vec3, to: Vec3, flat = false): Vec3 => {
        const delta = { x: to.x - from.x, y: flat ? 0 : to.y - from.y, z: to.z - from.z };
        return vec.normalize(delta);
    },
    right: (forward: Vec3): Vec3 => {
        const h = vec.normalize({ x: forward.x, y: 0, z: forward.z });
        return vec.normalize({ x: -h.z, y: 0, z: h.x }, { x: 1, y: 0, z: 0 });
    },
    rotateY: (v: Vec3, degrees: number): Vec3 => {
        const rad = (degrees * Math.PI) / 180;
        const c = Math.cos(rad);
        const s = Math.sin(rad);
        return { x: v.x * c - v.z * s, y: v.y, z: v.x * s + v.z * c };
    },
    forwardFrom: (origin: Vec3, direction: Vec3, distance: number, flat = false): Vec3 => {
        const dir = vec.normalize(flat ? { x: direction.x, y: 0, z: direction.z } : direction);
        return vec.add(origin, vec.mul(dir, distance));
    },
    ringPoints: (center: Vec3, radius: number, count: number, startAngleDeg = 0): Vec3[] => {
        const points: Vec3[] = [];
        const n = Math.max(1, Math.floor(count));
        const offsetRad = (startAngleDeg * Math.PI) / 180;
        for (let i = 0; i < n; i++) {
            const angle = offsetRad + (i * Math.PI * 2) / n;
            points.push({
                x: center.x + Math.cos(angle) * radius,
                y: center.y,
                z: center.z + Math.sin(angle) * radius,
            });
        }
        return points;
    },
    fanDirections: (forward: Vec3, count: number, totalSpreadDeg: number): Vec3[] => {
        const n = Math.max(1, Math.floor(count));
        if (n === 1) return [vec.normalize(forward)];
        const dirs: Vec3[] = [];
        for (let i = 0; i < n; i++) {
            const deg = (i / (n - 1) - 0.5) * totalSpreadDeg;
            dirs.push(vec.normalize(vec.rotateY(forward, deg)));
        }
        return dirs;
    },
    yawFromDirection: (dir: Vec3): number => {
        return (Math.atan2(-dir.x, dir.z) * 180) / Math.PI;
    },
} as const;

/* ============================================================================
 * YAML マスターパラメータ読み出しヘルパー
 * ========================================================================== */

export const param = {
    num: (params: Readonly<Record<string, unknown>>, key: string, fallback: number): number => {
        const v = params[key];
        return typeof v === "number" && Number.isFinite(v) ? v : fallback;
    },
    int: (params: Readonly<Record<string, unknown>>, key: string, fallback: number): number => {
        const v = params[key];
        return typeof v === "number" && Number.isFinite(v) ? Math.trunc(v) : fallback;
    },
    str: (params: Readonly<Record<string, unknown>>, key: string, fallback: string): string => {
        const v = params[key];
        return typeof v === "string" && v.length > 0 ? v : fallback;
    },
    bool: (params: Readonly<Record<string, unknown>>, key: string, fallback: boolean): boolean => {
        const v = params[key];
        return typeof v === "boolean" ? v : fallback;
    },
    numAt: (params: Readonly<Record<string, unknown>>, key: string, index: number, fallback: number): number => {
        const v = params[key];
        if (!Array.isArray(v) || index < 0 || index >= v.length) return fallback;
        const item = v[index];
        return typeof item === "number" && Number.isFinite(item) ? item : fallback;
    },
} as const;

/* ============================================================================
 * コマンドビルダー
 * ========================================================================== */

type OmitType<T> = Omit<T, "type">;

export const cmd = {
    damageArea: (spec: OmitType<DamageAreaCommand>): DamageAreaCommand => ({ type: "damageArea", ...spec }),
    damageSphere: (
        origin: Vec3,
        radius: number,
        attack: AttackKind,
        ratio: number,
        opts: Partial<OmitType<DamageAreaCommand>> = {},
    ): DamageAreaCommand => ({
        type: "damageArea",
        shape: "sphere",
        origin,
        radius,
        attack,
        ratio,
        ...opts,
    }),
    damageCone: (
        origin: Vec3,
        direction: Vec3,
        range: number,
        angle: number,
        attack: AttackKind,
        ratio: number,
        opts: Partial<OmitType<DamageAreaCommand>> = {},
    ): DamageAreaCommand => ({
        type: "damageArea",
        shape: "cone",
        origin,
        direction,
        range,
        angle,
        attack,
        ratio,
        ...opts,
    }),
    damageArc: (
        origin: Vec3,
        direction: Vec3,
        range: number,
        startAngle: number,
        endAngle: number,
        attack: AttackKind,
        ratio: number,
        opts: Partial<OmitType<DamageAreaCommand>> = {},
    ): DamageAreaCommand => ({
        type: "damageArea",
        shape: "arc",
        origin,
        direction,
        range,
        startAngle,
        endAngle,
        attack,
        ratio,
        ...opts,
    }),
    damageLine: (
        origin: Vec3,
        direction: Vec3,
        range: number,
        padding: number,
        attack: AttackKind,
        ratio: number,
        opts: Partial<OmitType<DamageAreaCommand>> = {},
    ): DamageAreaCommand => ({
        type: "damageArea",
        shape: "line",
        origin,
        direction,
        range,
        padding,
        attack,
        ratio,
        ...opts,
    }),
    damageRing: (
        origin: Vec3,
        innerRadius: number,
        outerRadius: number,
        attack: AttackKind,
        ratio: number,
        opts: Partial<OmitType<DamageAreaCommand>> = {},
    ): DamageAreaCommand => ({
        type: "damageArea",
        shape: "ring",
        origin,
        innerRadius,
        radius: outerRadius,
        attack,
        ratio,
        ...opts,
    }),
    damageBox: (
        origin: Vec3,
        direction: Vec3,
        length: number,
        width: number,
        attack: AttackKind,
        ratio: number,
        opts: Partial<OmitType<DamageAreaCommand>> = {},
    ): DamageAreaCommand => ({
        type: "damageArea",
        shape: "box",
        origin,
        direction,
        length,
        width,
        attack,
        ratio,
        ...opts,
    }),
    damageEntity: (
        targetId: string,
        attack: AttackKind,
        ratio: number,
        opts: Partial<Omit<DamageEntityCommand, "type" | "targetId" | "attack" | "ratio">> = {},
    ): DamageEntityCommand => ({
        type: "damageEntity",
        targetId,
        attack,
        ratio,
        ...opts,
    }),
    healSelf: (opts: { amount?: number; percentMaxHealth?: number }): HealCommand => ({
        type: "heal",
        target: "self",
        ...opts,
    }),
    healEntity: (targetId: string, opts: { amount?: number; percentMaxHealth?: number }): HealCommand => ({
        type: "heal",
        target: "entity",
        targetId,
        ...opts,
    }),
    healParty: (
        origin: Vec3,
        radius: number,
        opts: { amount?: number; percentMaxHealth?: number },
    ): HealCommand => ({
        type: "heal",
        target: "partyRadius",
        origin,
        radius,
        ...opts,
    }),
    shield: (spec: OmitType<ShieldCommand>): ShieldCommand => ({ type: "shield", ...spec }),
    buffSelf: (buffId: string, durationTicks: number, modifiers: readonly BuffModifierSpec[]): BuffCommand => ({
        type: "buff",
        target: "self",
        buffId,
        durationTicks,
        modifiers,
    }),
    buffEntity: (
        targetId: string,
        buffId: string,
        durationTicks: number,
        modifiers: readonly BuffModifierSpec[],
        negative = false,
    ): BuffCommand => ({
        type: "buff",
        target: "entity",
        targetId,
        buffId,
        durationTicks,
        negative,
        modifiers,
    }),
    buffParty: (
        origin: Vec3,
        radius: number,
        buffId: string,
        durationTicks: number,
        modifiers: readonly BuffModifierSpec[],
    ): BuffCommand => ({
        type: "buff",
        target: "partyRadius",
        origin,
        radius,
        buffId,
        durationTicks,
        modifiers,
    }),
    debuffArea: (
        origin: Vec3,
        radius: number,
        buffId: string,
        durationTicks: number,
        modifiers: readonly BuffModifierSpec[],
    ): BuffCommand => ({
        type: "buff",
        target: "enemiesRadius",
        origin,
        radius,
        buffId,
        durationTicks,
        negative: true,
        modifiers,
    }),
    removeBuff: (buffId: string, opts: Partial<Omit<RemoveBuffCommand, "type" | "buffId">> = {}): RemoveBuffCommand => ({
        type: "removeBuff",
        buffId,
        ...opts,
    }),
    cleanse: (opts: OmitType<CleanseCommand> = {}): CleanseCommand => ({ type: "cleanse", ...opts }),
    condition: (
        targetId: string,
        condition: ConditionKind | string,
        durationTicks: number,
        opts: Partial<Omit<ConditionCommand, "type" | "targetId" | "condition" | "durationTicks">> = {},
    ): ConditionCommand => ({
        type: "condition",
        targetId,
        condition,
        durationTicks,
        ...opts,
    }),
    conditionArea: (
        origin: Vec3,
        radius: number,
        condition: ConditionKind | string,
        durationTicks: number,
        opts: Partial<Omit<ConditionCommand, "type" | "origin" | "radius" | "condition" | "durationTicks">> = {},
    ): ConditionCommand => ({
        type: "condition",
        origin,
        radius,
        condition,
        durationTicks,
        ...opts,
    }),
    taunt: (spec: OmitType<TauntCommand>): TauntCommand => ({ type: "taunt", ...spec }),
    cooldown: (spec: OmitType<CooldownCommand>): CooldownCommand => ({ type: "cooldown", ...spec }),
    velocity: (spec: OmitType<VelocityCommand>): VelocityCommand => ({ type: "velocity", ...spec }),
    planLeap: (spec: OmitType<PlanLeapCommand>): PlanLeapCommand => ({ type: "planLeap", ...spec }),
    leap: (spec: OmitType<LeapCommand>): LeapCommand => ({ type: "leap", ...spec }),
    dash: (forwardDistance: number): TeleportCommand => ({ type: "teleport", forwardDistance }),
    backstep: (distance: number): TeleportCommand => ({ type: "teleport", forwardDistance: -Math.abs(distance) }),
    teleport: (position: Vec3): TeleportCommand => ({ type: "teleport", position }),
    teleportBehind: (targetId: string, behindDistance = 1.6): TeleportCommand => ({
        type: "teleport",
        targetId,
        behindDistance,
    }),
    pull: (origin: Vec3, radius: number, strength: number, upward = 0.25, maxTargets = 16): PullCommand => ({
        type: "pull",
        origin,
        radius,
        strength: Math.abs(strength),
        upward,
        maxTargets,
    }),
    push: (origin: Vec3, radius: number, strength: number, upward = 0.3, maxTargets = 16): PullCommand => ({
        type: "pull",
        origin,
        radius,
        strength: -Math.abs(strength),
        upward,
        maxTargets,
    }),
    projectile: (spec: OmitType<SpawnProjectileCommand>): SpawnProjectileCommand => ({
        type: "spawnProjectile",
        ...spec,
    }),
    zone: (spec: OmitType<SpawnZoneCommand>): SpawnZoneCommand => ({ type: "spawnZone", ...spec }),
    timer: (
        timerId: string,
        delayTicks: number,
        opts: {
            repeatTicks?: number;
            maxRuns?: number;
            sync?: boolean;
            includeNearby?: boolean;
            state?: Record<string, unknown>;
        } = {},
    ): ScheduleTimerCommand => ({
        type: "scheduleTimer",
        timerId,
        delayTicks,
        ...opts,
    }),
    cancelTimer: (timerId: string): CancelTimerCommand => ({ type: "cancelTimer", timerId }),
    telegraph: (spec: OmitType<TelegraphCommand>): TelegraphCommand => ({ type: "telegraph", ...spec }),
    particle: (spec: OmitType<ParticleCommand>): ParticleCommand => ({ type: "particle", ...spec }),
    dust: (origin: Vec3, rgb: RgbColor, size = 1.2, count = 10, spread: Vec3 = { x: 0.4, y: 0.4, z: 0.4 }): ParticleCommand => ({
        type: "particle",
        pattern: "dust",
        origin,
        rgb,
        size,
        count,
        spread,
    }),
    helix: (
        origin: Vec3,
        radius: number,
        height: number,
        particle = "end_rod",
        turns = 2,
        points = 36,
    ): ParticleCommand => ({
        type: "particle",
        pattern: "helix",
        origin,
        radius,
        height,
        particle,
        turns,
        points,
    }),
    sphereFx: (origin: Vec3, radius: number, particle = "enchant", points = 32): ParticleCommand => ({
        type: "particle",
        pattern: "sphere",
        origin,
        radius,
        particle,
        points,
    }),
    ringFx: (origin: Vec3, radius: number, particle = "flame", points = 24): ParticleCommand => ({
        type: "particle",
        pattern: "ring",
        origin,
        radius,
        particle,
        points,
    }),
    lineFx: (origin: Vec3, end: Vec3, particle = "end_rod", spacing = 0.4): ParticleCommand => ({
        type: "particle",
        pattern: "line",
        origin,
        end,
        particle,
        spacing,
    }),
    arcFx: (
        origin: Vec3,
        direction: Vec3,
        radius: number,
        startAngle: number,
        endAngle: number,
        particle = "sweep_attack",
        points = 16,
    ): ParticleCommand => ({
        type: "particle",
        pattern: "arc",
        origin,
        direction,
        radius,
        startAngle,
        endAngle,
        particle,
        points,
    }),
    cloudFx: (
        origin: Vec3,
        particle: string,
        count = 16,
        spread: Vec3 = { x: 0.5, y: 0.5, z: 0.5 },
        speed = 0.08,
    ): ParticleCommand => ({
        type: "particle",
        pattern: "cloud",
        origin,
        particle,
        count,
        spread,
        speed,
    }),
    sound: (sound: string, origin?: Vec3, volume = 1.0, pitch = 1.0): SoundCommand => ({
        type: "sound",
        sound,
        origin,
        volume,
        pitch,
    }),
    resource: (
        resource: ResourceKind,
        opts: { amount?: number; ratio?: number; durationTicks?: number; respectHealingBlocked?: boolean },
    ): RecoverResourceCommand => ({
        type: "recoverResource",
        resource,
        ...opts,
    }),
    display: (spec: OmitType<SpawnDisplayCommand>): SpawnDisplayCommand => ({ type: "spawnDisplay", ...spec }),
    sprite: (spec: OmitType<PlaySpriteCommand>): PlaySpriteCommand => ({ type: "playSprite", ...spec }),
    entityModel: (spec: OmitType<SetEntityModelCommand>): SetEntityModelCommand => ({
        type: "setEntityModel",
        ...spec,
    }),
    entityPose: (pose: string | null, durationTicks = 0): SetEntityPoseCommand => ({
        type: "setEntityPose",
        pose,
        durationTicks,
    }),
    moveToward: (spec: OmitType<MoveTowardCommand>): MoveTowardCommand => ({ type: "moveToward", ...spec }),
    lookAt: (spec: OmitType<LookAtCommand>): LookAtCommand => ({ type: "lookAt", ...spec }),
    setPhase: (phase: number): SetPhaseCommand => ({ type: "setPhase", phase }),
    setImmune: (immune: boolean): SetImmuneCommand => ({ type: "setImmune", immune }),
    bossBar: (title: string, progress: number, color: BossBarColor = "purple", radius = 48): BossBarCommand => ({
        type: "bossBar",
        action: "show",
        title,
        progress,
        color,
        radius,
    }),
    clearBossBar: (): BossBarCommand => ({ type: "bossBar", action: "clear" }),
    spawnMob: (mobId: string, position?: Vec3, maxCount = 4): SpawnMobCommand => ({
        type: "spawnMob",
        mobId,
        position,
        maxCount,
    }),
    arenaBlocks: (positions: readonly Vec3[], block: string, durationTicks?: number): SetArenaBlockCommand => ({
        type: "setArenaBlock",
        positions,
        block,
        durationTicks,
    }),
    announce: (message: string, radius = 32): AnnounceCommand => ({ type: "announce", message, radius }),
    title: (
        title: string,
        subtitle = "",
        opts: Partial<Omit<TitleCommand, "type" | "title" | "subtitle">> = {},
    ): TitleCommand => ({
        type: "title",
        title,
        subtitle,
        ...opts,
    }),
    actionBar: (
        message: string,
        opts: Partial<Omit<ActionBarCommand, "type" | "message">> = {},
    ): ActionBarCommand => ({
        type: "actionBar",
        message,
        ...opts,
    }),
    /** 複数ステップの時間差タイマーをまとめて予約する */
    timeline: (
        steps: readonly { readonly timerId: string; readonly delayTicks: number; readonly state?: Record<string, unknown> }[],
    ): ScriptCommand[] =>
        steps.map(step => ({
            type: "scheduleTimer",
            timerId: step.timerId,
            delayTicks: step.delayTicks,
            state: step.state,
        })),
    crowdControl: (spec: OmitType<CrowdControlCommand>): CrowdControlCommand => ({ type: "crowdControl", ...spec }),
    setTag: (spec: OmitType<SetTagCommand>): SetTagCommand => ({ type: "setTag", ...spec }),
    addStack: (spec: OmitType<AddStackCommand>): AddStackCommand => ({ type: "addStack", ...spec }),
    consumeStack: (spec: OmitType<ConsumeStackCommand>): ConsumeStackCommand => ({ type: "consumeStack", ...spec }),
    clearTag: (spec: OmitType<ClearTagCommand>): ClearTagCommand => ({ type: "clearTag", ...spec }),
    setInvulnerable: (spec: OmitType<SetInvulnerableCommand>): SetInvulnerableCommand => ({
        type: "setInvulnerable",
        ...spec,
    }),
    damageGuard: (spec: OmitType<SetDamageGuardCommand>): SetDamageGuardCommand => ({
        type: "setDamageGuard",
        ...spec,
    }),
    removeDamageGuard: (spec: OmitType<RemoveDamageGuardCommand>): RemoveDamageGuardCommand => ({
        type: "removeDamageGuard",
        ...spec,
    }),
    summon: (spec: OmitType<SpawnSummonCommand>): SpawnSummonCommand => ({ type: "spawnSummon", ...spec }),
    despawnSummon: (summonId?: string): DespawnSummonCommand => ({ type: "despawnSummon", summonId }),
} as const;

export { vfx, quat, VFX_PALETTE } from "./vfx.ts";
export type { VfxPalette } from "./vfx.ts";
export type { AttackKind, ElementKind, ConditionKind, CrowdControlKind, Vec3, RgbColor, ScriptCommand };
