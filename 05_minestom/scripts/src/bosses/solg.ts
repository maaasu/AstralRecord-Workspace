import { defineBoss } from "@astralrecord/api";
import type { EntitySnapshot, ScriptCommand, Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { areaDamageFromState, prepareAreaAttack } from "../shared/attack-preview.ts";
import type { AttackAreaSpec } from "../shared/attack-preview.ts";

/**
 * サンド・クリプトの地下砂窟ボス「砂岩の番人 ソルグ」(solg) の戦闘 AI。
 *
 * - サンド・メイル全部位＋5前後を想定した回避重視の中級ダンジョンボス。
 * - すべての攻撃範囲に `prepareAreaAttack` を用い、Java 版のシェーダー予告と統合版のパーティクル予告、
 *   および実際の当たり判定を完全に一致させる。
 * - 通常近接: 射程 2.5m・30 tick 間隔（10 tick の振り上げ予兆＋前方扇形テレグラフ）
 * - 砂岩の薙ぎ払い (sand_cleave): 前方 80°・半径 3.4m 扇形 / 予告 32t / MELEE 115%
 * - 砂丘の奔流 (dune_wave): 長さ 10.0m・幅 1.8m 直線 / 予告 32t / MELEE 110%
 * - 熱砂の間欠泉 (heat_geyser): 標的足元 半径 2.2m 円 / 予告 34t / MAGIC(FIRE) 110%＋短い炎上
 * - 砂嵐の輪 (sandstorm_ring): 内径 2.6m〜外径 5.2m ドーナツ / 予告 38t / MELEE 115%
 * - 熱砂の震撃 (solar_quake, P2): 周囲 半径 3.8m 円 / 予告 42t / MAGIC(FIRE) 125%＋押し出し
 * - 熱波の砂嵐 (heat_storm, HP 30% 1回限定): 無敵化＋3 波のオアシス安全地帯避難ギミック
 * ※ ボス HP バーは挑戦側（ChallengeBossHealth）が一元管理するため、スクリプト側では二重表示しない。
 */

type SkillKey = "sand_cleave" | "dune_wave" | "heat_geyser" | "sandstorm_ring" | "solar_quake";

const SKILL_ORDER: readonly SkillKey[] = [
    "sand_cleave",
    "dune_wave",
    "heat_geyser",
    "sandstorm_ring",
    "solar_quake",
];

// 熱波の砂嵐（HP 30% で一度だけ発動）の定数
const RITUAL_TOTAL_WAVES = 3;
const RITUAL_WAVE_WARNING_TICKS = 56; // 2.8 秒: ボス部屋端からでも安全地帯へ間に合う猶予
const RITUAL_SAFE_RADIUS = 2.6;
const RITUAL_MAX_DANGER_RADIUS = 18.0; // 最大 21×21 部屋の隅まで覆い抜け穴を防ぐ半径
const RITUAL_MIN_DIST_FROM_BOSS = RITUAL_SAFE_RADIUS + 1.2; // ボス足元が安全地帯にならない最小離隔 (3.8m)
const RITUAL_RING_OFFSET = 4.2;
const RITUAL_MAX_FROM_SPAWN = 4.4;

// 各技の寸法・予告時間
const MELEE_WARNING_TICKS = 10;
const MELEE_CONE_RADIUS = 2.8;
const MELEE_CONE_ANGLE = 75;

const CLEAVE_RADIUS = 3.4;
const CLEAVE_ANGLE = 80;
const CLEAVE_WARNING_TICKS = 32;

const WAVE_LENGTH = 10.0;
const WAVE_WIDTH = 1.8;
const WAVE_WARNING_TICKS = 32;

const GEYSER_RADIUS = 2.2;
const GEYSER_WARNING_TICKS = 34;

const RING_INNER = 2.6;
const RING_OUTER = 5.2;
const RING_WARNING_TICKS = 38;

const QUAKE_RADIUS = 3.8;
const QUAKE_WARNING_TICKS = 42;

export default defineBoss({
    id: "solg",

    onStart(ctx) {
        return {
            phase: 1,
            state: {
                spawnOrigin: ctx.self.position,
                nextSkillTick: ctx.tick + 32,
                nextMeleeTick: ctx.tick + 22,
                busyUntilTick: 0,
                ritualActive: false,
                ritualDone: false,
                cursor: 0,
                cd_sand_cleave: 0,
                cd_dune_wave: 0,
                cd_heat_geyser: 0,
                cd_sandstorm_ring: 0,
                cd_solar_quake: 0,
            },
            commands: [
                cmd.title("砂岩の番人 ソルグ", "サンド・クリプトの地下砂窟の守護者", { stayTicks: 34 }),
                cmd.sound("minecraft:entity.iron_golem.repair", ctx.self.position, 1.1, 0.65),
                vfx.shaderRing(vec.addY(ctx.self.position, 0.14), vfx.PALETTE.AMBER, 1.0, 5.2, 10),
                cmd.particle({
                    pattern: "ring",
                    origin: vec.addY(ctx.self.position, 0.25),
                    radius: 2.8,
                    points: 20,
                    particle: "flame",
                    viewers: "all",
                }),
            ],
        };
    },

    onHealthChanged(ctx) {
        const ritualActive = param.bool(ctx.state, "ritualActive", false);
        const ritualDone = param.bool(ctx.state, "ritualDone", false);

        // HP 30% 以下で一度だけ「熱波の砂嵐」を開始（無敵化＋3 波の安全地帯避難フェーズ）
        if (!ritualDone && !ritualActive && ctx.healthRatio <= 0.30) {
            const spawnOrigin = (ctx.state.spawnOrigin as Vec3 | undefined) ?? ctx.self.position;
            const safeCenter = pickSafeOasisCenter(1, spawnOrigin, ctx.self.position, null, ctx.nearbyPlayers);
            return {
                phase: 3,
                state: {
                    ...ctx.state,
                    spawnOrigin,
                    ritualActive: true,
                    ritualWave: 1,
                    ritualSafeCenter: safeCenter,
                    busyUntilTick: ctx.tick + RITUAL_WAVE_WARNING_TICKS * RITUAL_TOTAL_WAVES + 60,
                    nextSkillTick: ctx.tick + RITUAL_WAVE_WARNING_TICKS * RITUAL_TOTAL_WAVES + 80,
                },
                commands: [
                    cmd.cancelTimer("melee_hit"),
                    cmd.cancelTimer("sand_cleave"),
                    cmd.cancelTimer("dune_wave"),
                    cmd.cancelTimer("wave_plume_0"),
                    cmd.cancelTimer("wave_plume_1"),
                    cmd.cancelTimer("wave_plume_2"),
                    cmd.cancelTimer("wave_plume_3"),
                    cmd.cancelTimer("wave_plume_4"),
                    cmd.cancelTimer("heat_geyser"),
                    cmd.cancelTimer("sandstorm_ring"),
                    cmd.cancelTimer("solar_quake"),
                    cmd.setPhase(3),
                    cmd.setImmune(true),
                    cmd.title("熱波の砂嵐", "蒼い安全地帯へ急げ！ (1/3)", { stayTicks: 38 }),
                    cmd.actionBar("蒼く光るオアシスの円へ避難しろ！", { radius: 40 }),
                    cmd.sound("minecraft:entity.wither.spawn", ctx.self.position, 0.85, 0.75),
                    cmd.sound("minecraft:block.beacon.activate", safeCenter, 1.0, 1.2),
                    ...safeOasisMarkerCommands(safeCenter),
                    ...prepareRitualWave(safeCenter, 1, spawnOrigin),
                ],
            };
        }

        if (ritualActive) {
            return {};
        }

        // HP 50% 以下でフェーズ 2 へ移行し、「熱砂の震撃」を解放する
        if (ctx.phase === 1 && ctx.healthRatio <= 0.50) {
            return {
                phase: 2,
                state: {
                    ...ctx.state,
                    cursor: SKILL_ORDER.indexOf("solar_quake"),
                },
                commands: [
                    cmd.setPhase(2),
                    cmd.title("熱砂の震撃", "地下砂窟に太陽熱が満ちてゆく…", { stayTicks: 34 }),
                    cmd.sound("minecraft:entity.blaze.ambient", ctx.self.position, 1.1, 0.65),
                    cmd.sound("minecraft:entity.iron_golem.damage", ctx.self.position, 1.0, 0.6),
                    vfx.shaderRing(vec.addY(ctx.self.position, 0.14), vfx.PALETTE.AMBER, 1.2, 5.6, 10),
                    cmd.particle({
                        pattern: "helix",
                        origin: ctx.self.position,
                        radius: 2.0,
                        height: 3.4,
                        particle: "flame",
                        turns: 2,
                        points: 28,
                        viewers: "all",
                    }),
                ],
            };
        }

        return {};
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        if (param.bool(ctx.state, "ritualActive", false)) {
            return {
                commands: [cmd.lookAt({ targetId: target.id })],
            };
        }

        const busyUntilTick = param.num(ctx.state, "busyUntilTick", 0);
        if (ctx.tick < busyUntilTick) {
            return {};
        }

        const nextSkillTick = param.num(ctx.state, "nextSkillTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);
        const cursor = param.int(ctx.state, "cursor", 0);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        if (dist <= 13.0 && ctx.tick >= nextSkillTick) {
            for (let offset = 0; offset < SKILL_ORDER.length; offset++) {
                const idx = (cursor + offset) % SKILL_ORDER.length;
                const skill = SKILL_ORDER[idx];
                const cdUntil = param.num(ctx.state, `cd_${skill}`, 0);
                if (ctx.tick < cdUntil) continue;

                const plan = tryStartSkill(skill, ctx.phase, ctx.self.position, target.position, dist, visible);
                if (!plan) continue;

                return {
                    state: {
                        ...ctx.state,
                        cursor: (idx + 1) % SKILL_ORDER.length,
                        busyUntilTick: ctx.tick + plan.warningTicks + 10,
                        nextSkillTick: ctx.tick + plan.warningTicks + 28,
                        nextMeleeTick: ctx.tick + plan.warningTicks + 20,
                        [`cd_${skill}`]: ctx.tick + plan.warningTicks + plan.cooldownTicks,
                    },
                    commands: plan.commands,
                };
            }
        }

        // 通常近接攻撃（射程 2.5m・30 tick 間隔、10 tick 予兆＋扇形テレグラフ）
        const meleeRange = param.num(ctx.params, "meleeRange", 2.5);
        const meleeInterval = param.int(ctx.params, "meleeIntervalTicks", 30);
        if (visible && dist <= meleeRange && ctx.tick >= nextMeleeTick) {
            const facing = vec.toward(ctx.self.position, target.position, true);
            const meleeArea: AttackAreaSpec = {
                shape: "cone",
                origin: ctx.self.position,
                direction: facing,
                radius: MELEE_CONE_RADIUS,
                angle: MELEE_CONE_ANGLE,
                height: 1.8,
            };
            return {
                state: {
                    ...ctx.state,
                    busyUntilTick: ctx.tick + 16,
                    nextMeleeTick: ctx.tick + meleeInterval,
                },
                commands: [
                    cmd.lookAt({ position: vec.addY(target.position, 1.0) }),
                    cmd.sound("minecraft:entity.iron_golem.attack", ctx.self.position, 0.85, 0.8),
                    ...prepareAreaAttack({
                        timerId: "melee_hit",
                        area: meleeArea,
                        warningTicks: MELEE_WARNING_TICKS,
                        damage: {
                            attack: "MELEE",
                            ratio: 0.95,
                            knockback: 0.25,
                            hitParticle: "crit",
                            hitSound: "minecraft:entity.player.hurt",
                        },
                    }),
                ],
            };
        }

        const moveSpeed = ctx.phase >= 2 ? 0.29 : 0.25;
        return {
            commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
        };
    },

    onTimer(ctx) {
        const origin = (ctx.state.origin as Vec3 | undefined) ?? ctx.self.position;
        const direction = vec.normalize((ctx.state.direction as Vec3 | undefined) ?? ctx.self.direction);

        if (ctx.timerId === "melee_hit") {
            return {
                commands: [
                    cmd.sound("minecraft:block.sandstone.break", origin, 1.0, 0.75),
                    cmd.particle({
                        pattern: "arc",
                        origin: vec.addY(origin, 1.0),
                        direction,
                        radius: 2.3,
                        startAngle: -34,
                        endAngle: 34,
                        points: 10,
                        particle: "crit",
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        // 1. 砂岩の薙ぎ払い
        if (ctx.timerId === "sand_cleave") {
            return {
                commands: [
                    cmd.sound("minecraft:entity.iron_golem.attack", origin, 1.15, 0.65),
                    cmd.sound("minecraft:block.sandstone.break", origin, 1.3, 0.65),
                    vfx.shaderRing(vec.addY(origin, 0.14), vfx.PALETTE.AMBER, 1.0, CLEAVE_RADIUS * 1.95, 8),
                    cmd.particle({
                        pattern: "arc",
                        origin: vec.addY(origin, 0.7),
                        direction,
                        radius: CLEAVE_RADIUS * 0.88,
                        startAngle: -CLEAVE_ANGLE / 2,
                        endAngle: CLEAVE_ANGLE / 2,
                        points: 16,
                        particle: "flame",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.addY(vec.forwardFrom(origin, direction, CLEAVE_RADIUS * 0.55, true), 0.5),
                        rgb: [235, 180, 95],
                        size: 1.4,
                        count: 18,
                        spread: { x: 1.1, y: 0.45, z: 1.1 },
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        // 2. 砂丘の奔流
        if (ctx.timerId === "dune_wave") {
            const endPos = vec.forwardFrom(origin, direction, WAVE_LENGTH, true);
            const steps = [2.0, 4.0, 6.0, 8.0, 9.6];
            return {
                commands: [
                    cmd.sound("minecraft:entity.ravager.roar", origin, 0.8, 0.85),
                    cmd.sound("minecraft:block.sand.break", origin, 1.4, 0.65),
                    vfx.shaderRing(vec.addY(origin, 0.14), vfx.PALETTE.AMBER, 0.9, 2.8, 7),
                    cmd.particle({
                        pattern: "line",
                        origin: vec.addY(origin, 0.35),
                        end: vec.addY(endPos, 0.35),
                        particle: "flame",
                        spacing: 0.55,
                        viewers: "all",
                    }),
                    ...steps.map((dist, idx) =>
                        cmd.timer(`wave_plume_${idx}`, idx * 2, {
                            state: { pos: vec.forwardFrom(origin, direction, dist, true) },
                        }),
                    ),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        if ((ctx.timerId ?? "").startsWith("wave_plume_")) {
            const pos = (ctx.state.pos as Vec3 | undefined) ?? ctx.self.position;
            return {
                commands: [
                    cmd.sound("minecraft:block.sand.break", pos, 0.65, 0.8),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.addY(pos, 0.5),
                        rgb: [225, 175, 95],
                        size: 1.4,
                        count: 10,
                        spread: { x: 0.55, y: 0.4, z: 0.55 },
                        viewers: "all",
                    }),
                ],
            };
        }

        // 3. 熱砂の間欠泉
        if (ctx.timerId === "heat_geyser") {
            return {
                commands: [
                    cmd.sound("minecraft:item.firecharge.use", origin, 1.0, 0.85),
                    cmd.sound("minecraft:entity.generic.explode", origin, 0.65, 1.15),
                    vfx.shaderFlare(vec.addY(origin, 0.45), vfx.PALETTE.AMBER, 1.0, GEYSER_RADIUS * 1.8, 8),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.25),
                        radius: GEYSER_RADIUS,
                        points: 20,
                        particle: "flame",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.75),
                        particle: "campfire_cosy_smoke",
                        count: 12,
                        spread: { x: 0.65, y: 0.55, z: 0.65 },
                        speed: 0.06,
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                    cmd.conditionArea(origin, GEYSER_RADIUS, "BURNING", 36, {
                        power: 0.7,
                        chance: 75,
                        attack: "MAGIC",
                    }),
                ],
            };
        }

        // 4. 砂嵐の輪（内径 2.6m〜外径 5.2m ドーナツ）
        if (ctx.timerId === "sandstorm_ring") {
            return {
                commands: [
                    cmd.sound("minecraft:entity.breeze.wind_burst", origin, 1.0, 0.75),
                    cmd.sound("minecraft:block.sand.break", origin, 1.3, 0.65),
                    vfx.shaderRing(vec.addY(origin, 0.14), vfx.PALETTE.AMBER, RING_INNER * 2.0, RING_OUTER * 2.0, 9),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.35),
                        radius: RING_OUTER,
                        points: 28,
                        particle: "flame",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.35),
                        radius: RING_INNER,
                        points: 18,
                        particle: "crit",
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        // 5. 熱砂の震撃（P2 解禁、周囲 半径 3.8m）
        if (ctx.timerId === "solar_quake") {
            return {
                commands: [
                    cmd.sound("minecraft:entity.generic.explode", origin, 0.85, 0.65),
                    cmd.sound("minecraft:block.sandstone.break", origin, 1.4, 0.55),
                    vfx.shaderRing(vec.addY(origin, 0.14), vfx.PALETTE.AMBER, 1.0, QUAKE_RADIUS * 2.05, 10),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.3),
                        radius: QUAKE_RADIUS,
                        points: 28,
                        particle: "flame",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.6),
                        particle: "campfire_cosy_smoke",
                        count: 16,
                        spread: { x: 1.4, y: 0.45, z: 1.4 },
                        speed: 0.08,
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        // 6. 熱波の砂嵐（HP 30%）: 避難判定 → 次波 or 終了
        if (ctx.timerId === "ritual_impact") {
            const safeCenter = (ctx.state.safeCenter as Vec3 | undefined) ?? origin;
            const spawnOrigin = (ctx.state.spawnOrigin as Vec3 | undefined) ?? ctx.self.position;
            const wave = param.int(ctx.state, "wave", 1);
            const impactCmds: ScriptCommand[] = [
                cmd.sound("minecraft:entity.generic.explode", safeCenter, 0.85, 0.75),
                cmd.sound("minecraft:item.firecharge.use", safeCenter, 1.15, 0.7),
                vfx.shaderRing(vec.addY(safeCenter, 0.14), vfx.PALETTE.AMBER, RITUAL_SAFE_RADIUS * 2.0, 13.0, 10),
                cmd.particle({
                    pattern: "ring",
                    origin: vec.addY(safeCenter, 0.35),
                    radius: 5.0,
                    points: 26,
                    particle: "flame",
                    viewers: "all",
                }),
                cmd.particle({
                    pattern: "ring",
                    origin: vec.addY(safeCenter, 0.35),
                    radius: RITUAL_SAFE_RADIUS,
                    points: 20,
                    particle: "soul_fire_flame",
                    viewers: "all",
                }),
                ...areaDamageFromState(ctx),
            ];

            if (wave >= RITUAL_TOTAL_WAVES) {
                return {
                    commands: [
                        ...impactCmds,
                        cmd.timer("ritual_finish", 14),
                    ],
                };
            }

            const nextWave = wave + 1;
            const nextSafe = pickSafeOasisCenter(nextWave, spawnOrigin, ctx.self.position, safeCenter, ctx.nearbyPlayers);
            return {
                commands: [
                    ...impactCmds,
                    cmd.timer("ritual_next", 12, {
                        state: { safeCenter: nextSafe, wave: nextWave, spawnOrigin },
                    }),
                ],
            };
        }

        if (ctx.timerId === "ritual_next") {
            const spawnOrigin = (ctx.state.spawnOrigin as Vec3 | undefined) ?? ctx.self.position;
            const wave = param.int(ctx.state, "wave", 2);
            const safeCenter = (ctx.state.safeCenter as Vec3 | undefined)
                ?? pickSafeOasisCenter(wave, spawnOrigin, ctx.self.position, null, ctx.nearbyPlayers);
            return {
                commands: [
                    cmd.actionBar(`熱波の砂嵐 (${wave}/${RITUAL_TOTAL_WAVES})！次の蒼い安全地帯へ急げ！`, { radius: 40 }),
                    cmd.sound("minecraft:block.beacon.activate", safeCenter, 0.95, 1.25),
                    ...safeOasisMarkerCommands(safeCenter),
                    ...prepareRitualWave(safeCenter, wave, spawnOrigin),
                ],
            };
        }

        if (ctx.timerId === "ritual_finish") {
            return {
                state: {
                    ...ctx.state,
                    ritualActive: false,
                    ritualDone: true,
                    busyUntilTick: ctx.tick + 12,
                    nextSkillTick: ctx.tick + 32,
                    nextMeleeTick: ctx.tick + 22,
                },
                commands: [
                    cmd.setImmune(false),
                    cmd.actionBar("熱波が収まった！攻撃の好機だ！", { radius: 40 }),
                    cmd.sound("minecraft:block.beacon.deactivate", ctx.self.position, 1.0, 0.85),
                    vfx.shaderRing(vec.addY(ctx.self.position, 0.14), vfx.PALETTE.AMBER, 1.0, 4.8, 9),
                ],
            };
        }

        return {};
    },

    onEnd() {
        return {
            commands: [cmd.setImmune(false)],
        };
    },
});

interface SkillStartPlan {
    readonly warningTicks: number;
    readonly cooldownTicks: number;
    readonly commands: ScriptCommand[];
}

function prepareRitualWave(safeCenter: Vec3, wave: number, spawnOrigin: Vec3): ScriptCommand[] {
    const dangerArea: AttackAreaSpec = {
        shape: "ring",
        origin: safeCenter,
        innerRadius: RITUAL_SAFE_RADIUS,
        outerRadius: RITUAL_MAX_DANGER_RADIUS,
        height: 2.4,
    };
    return prepareAreaAttack({
        timerId: "ritual_impact",
        area: dangerArea,
        warningTicks: RITUAL_WAVE_WARNING_TICKS,
        damage: {
            attack: "MAGIC",
            element: "FIRE",
            ratio: 1.30,
            hitParticle: "flame",
        },
        preview: { rgb: [255, 95, 35] },
        state: { safeCenter, wave, spawnOrigin },
    });
}

function tryStartSkill(
    skill: SkillKey,
    phase: number,
    selfPos: Vec3,
    targetPos: Vec3,
    dist: number,
    visible: boolean,
): SkillStartPlan | null {
    const facing = vec.toward(selfPos, targetPos, true);

    if (skill === "sand_cleave") {
        if (dist > CLEAVE_RADIUS + 0.3) return null;
        const area: AttackAreaSpec = {
            shape: "cone",
            origin: selfPos,
            direction: facing,
            radius: CLEAVE_RADIUS,
            angle: CLEAVE_ANGLE,
            height: 1.8,
        };
        return {
            warningTicks: CLEAVE_WARNING_TICKS,
            cooldownTicks: 130,
            commands: [
                cmd.lookAt({ position: vec.addY(targetPos, 1.0) }),
                cmd.sound("minecraft:entity.iron_golem.damage", selfPos, 0.95, 0.7),
                ...prepareAreaAttack({
                    timerId: "sand_cleave",
                    area,
                    warningTicks: CLEAVE_WARNING_TICKS,
                    damage: {
                        attack: "MELEE",
                        ratio: 1.15,
                        knockback: 0.35,
                        hitParticle: "crit",
                    },
                    preview: { rgb: [240, 165, 65] },
                }),
            ],
        };
    }

    if (skill === "dune_wave") {
        if (!visible || dist > WAVE_LENGTH + 0.8 || dist < 1.4) return null;
        const area: AttackAreaSpec = {
            shape: "box",
            origin: selfPos,
            direction: facing,
            length: WAVE_LENGTH,
            width: WAVE_WIDTH,
            height: 1.8,
        };
        return {
            warningTicks: WAVE_WARNING_TICKS,
            cooldownTicks: 125,
            commands: [
                cmd.lookAt({ position: vec.addY(targetPos, 1.0) }),
                cmd.sound("minecraft:block.sand.break", selfPos, 1.2, 0.65),
                ...prepareAreaAttack({
                    timerId: "dune_wave",
                    area,
                    warningTicks: WAVE_WARNING_TICKS,
                    damage: {
                        attack: "MELEE",
                        ratio: 1.10,
                        knockback: 0.30,
                        hitParticle: "crit",
                    },
                    preview: { rgb: [230, 145, 55] },
                }),
            ],
        };
    }

    if (skill === "heat_geyser") {
        if (!visible || dist < 3.0 || dist > 13.0) return null;
        const area: AttackAreaSpec = {
            shape: "circle",
            origin: targetPos,
            radius: GEYSER_RADIUS,
            height: 1.8,
        };
        return {
            warningTicks: GEYSER_WARNING_TICKS,
            cooldownTicks: 170,
            commands: [
                cmd.lookAt({ position: vec.addY(targetPos, 1.0) }),
                cmd.sound("minecraft:block.fire.ambient", targetPos, 1.0, 0.95),
                ...prepareAreaAttack({
                    timerId: "heat_geyser",
                    area,
                    warningTicks: GEYSER_WARNING_TICKS,
                    damage: {
                        attack: "MAGIC",
                        element: "FIRE",
                        ratio: 1.10,
                        hitParticle: "flame",
                    },
                    preview: { rgb: [255, 110, 40] },
                }),
            ],
        };
    }

    if (skill === "sandstorm_ring") {
        if (!visible || dist < 2.2 || dist > 7.0) return null;
        const area: AttackAreaSpec = {
            shape: "ring",
            origin: selfPos,
            innerRadius: RING_INNER,
            outerRadius: RING_OUTER,
            height: 1.8,
        };
        return {
            warningTicks: RING_WARNING_TICKS,
            cooldownTicks: 150,
            commands: [
                cmd.sound("minecraft:entity.breeze.inhale", selfPos, 1.1, 0.75),
                cmd.actionBar("砂嵐の輪！輪の内側か外側へ避けろ！", { radius: 36 }),
                cmd.particle({
                    pattern: "ring",
                    origin: vec.addY(selfPos, 0.22),
                    radius: RING_INNER,
                    points: 16,
                    particle: "soul_fire_flame",
                    viewers: "all",
                }),
                ...prepareAreaAttack({
                    timerId: "sandstorm_ring",
                    area,
                    warningTicks: RING_WARNING_TICKS,
                    damage: {
                        attack: "MELEE",
                        ratio: 1.15,
                        hitParticle: "crit",
                    },
                    preview: { rgb: [245, 185, 65] },
                }),
            ],
        };
    }

    if (skill === "solar_quake") {
        if (phase < 2 || dist > 4.4) return null;
        const area: AttackAreaSpec = {
            shape: "circle",
            origin: selfPos,
            radius: QUAKE_RADIUS,
            height: 2.0,
        };
        return {
            warningTicks: QUAKE_WARNING_TICKS,
            cooldownTicks: 240,
            commands: [
                cmd.sound("minecraft:entity.blaze.ambient", selfPos, 1.1, 0.6),
                cmd.actionBar("熱砂の震撃！円の外へ離れろ！", { radius: 36 }),
                ...prepareAreaAttack({
                    timerId: "solar_quake",
                    area,
                    warningTicks: QUAKE_WARNING_TICKS,
                    damage: {
                        attack: "MAGIC",
                        element: "FIRE",
                        ratio: 1.25,
                        knockback: 0.45,
                        hitParticle: "flame",
                    },
                    preview: { rgb: [255, 85, 35] },
                }),
            ],
        };
    }

    return null;
}

/** 熱波の砂嵐の安全地帯中心を選ぶ（ボス足元を避け、最小 15×15 部屋でも壁へめり込まない範囲から選択）。 */
function pickSafeOasisCenter(
    wave: number,
    spawnOrigin: Vec3,
    bossPos: Vec3,
    prevSafe: Vec3 | null,
    nearbyPlayers: readonly EntitySnapshot[],
): Vec3 {
    const floorY = spawnOrigin.y;
    const onFloor = (p: Vec3): Vec3 => ({ x: p.x, y: floorY, z: p.z });

    const candidates: Vec3[] = [
        onFloor(spawnOrigin),
        ...vec.ringPoints(onFloor(spawnOrigin), RITUAL_RING_OFFSET, 8, (wave - 1) * 45),
    ];
    for (const player of nearbyPlayers) {
        if (vec.horizontalDistance(player.position, spawnOrigin) <= RITUAL_MAX_FROM_SPAWN) {
            candidates.push(onFloor(player.position));
        }
    }

    const awayFromBoss = candidates.filter(
        point => vec.horizontalDistance(point, bossPos) >= RITUAL_MIN_DIST_FROM_BOSS,
    );

    if (awayFromBoss.length === 0) {
        const dir = vec.horizontalDistance(bossPos, spawnOrigin) > 0.2
            ? vec.toward(bossPos, spawnOrigin, true)
            : vec.rotateY({ x: 1, y: 0, z: 0 }, wave * 120);
        return onFloor(vec.forwardFrom(bossPos, dir, RITUAL_RING_OFFSET, true));
    }

    const pool = prevSafe
        ? awayFromBoss.filter(point => vec.horizontalDistance(point, prevSafe) >= 3.5)
        : awayFromBoss;
    const finalists = pool.length > 0 ? pool : awayFromBoss;

    let best = finalists[0];
    let bestScore = -Infinity;
    for (const point of finalists) {
        const fromBoss = vec.horizontalDistance(point, bossPos);
        const fromPrev = prevSafe ? vec.horizontalDistance(point, prevSafe) : 4.5;
        let nearestPlayerDist = 5.0;
        if (nearbyPlayers.length > 0) {
            nearestPlayerDist = Math.min(
                ...nearbyPlayers.map(player => vec.horizontalDistance(point, player.position)),
            );
        }
        const bossScore = Math.min(fromBoss, 6.5) * 1.1;
        const moveScore = Math.min(fromPrev, 7.0) * 1.4;
        const reachScore = nearestPlayerDist > 8.5
            ? -(nearestPlayerDist - 8.5) * 3.0
            : nearestPlayerDist < 2.2
                ? -(2.2 - nearestPlayerDist) * 1.2
                : 2.0;
        const score = bossScore + moveScore + reachScore;
        if (score > bestScore) {
            bestScore = score;
            best = point;
        }
    }
    return best;
}

/** 安全地帯（オアシス）の境界と中央の柱を Java / Bedrock 双方で見やすい蒼粒子で示す。 */
function safeOasisMarkerCommands(center: Vec3): ScriptCommand[] {
    return [
        cmd.particle({
            pattern: "ring",
            origin: vec.addY(center, 0.25),
            radius: RITUAL_SAFE_RADIUS,
            points: 24,
            particle: "soul_fire_flame",
            viewers: "all",
        }),
        cmd.particle({
            pattern: "helix",
            origin: center,
            radius: 0.75,
            height: 3.2,
            particle: "end_rod",
            turns: 2,
            points: 24,
            viewers: "all",
        }),
        vfx.shaderRing(vec.addY(center, 0.14), vfx.PALETTE.ASTRAL, 0.8, RITUAL_SAFE_RADIUS * 2.0, 12),
    ];
}
