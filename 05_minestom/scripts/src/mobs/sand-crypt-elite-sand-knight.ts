import { defineMob } from "@astralrecord/api";
import type { Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import {
    areaDamageFromState,
    MELEE_TIMER,
    prepareAreaAttack,
    prepareMelee,
    resolveMelee,
} from "../shared/attack-preview.ts";
import type { AttackAreaSpec } from "../shared/attack-preview.ts";

const MELEE_TICKS = 8;
const SLAM_TIMER = "sand_knight_slam";
const RUSH_TIMER = "sand_knight_rush";

/**
 * サンド・クリプトの地下砂窟「[精鋭] サンド・ナイト」(sand_crypt_elite_sand_knight) の攻撃 AI。
 * - サンド・メイル＋3前後を想定した重装精鋭騎士。
 * - 近距離では大剣の通常斬撃（射程 2.5m・26 tick 間隔・MELEE 105%）と、
 *   前方 80°・半径 3.2m の重斬り（MELEE 120%）を繰り出す。
 * - 中距離（3.2m〜9.5m）では幅 2.0m の直線砂塵突進（MELEE 110%）で間合いを詰める。
 */
export default defineMob({
    id: "sand_crypt_elite_sand_knight",

    onStart(ctx) {
        return {
            state: {
                nextMeleeTick: ctx.tick + 14,
                nextSkillTick: ctx.tick + 24,
                cdSlamTick: 0,
                cdRushTick: 0,
                preferRush: false,
                busyUntilTick: 0,
            },
        };
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        const meleeRange = param.num(ctx.params, "meleeRange", 2.5);
        const meleeIntervalTicks = param.int(ctx.params, "meleeIntervalTicks", 26);
        const slamRange = param.num(ctx.params, "slamActivationRange", 4.5);
        const slamCastTicks = param.int(ctx.params, "slamCastTicks", 24);
        const slamCooldownTicks = param.int(ctx.params, "slamCooldownTicks", 96);
        const slamRadius = param.num(ctx.params, "radius", 3.2);
        const slamAngle = param.num(ctx.params, "angleDegrees", 80);
        const rushMinRange = param.num(ctx.params, "rushMinRange", 3.2);
        const rushMaxRange = param.num(ctx.params, "rushActivationRange", 9.5);
        const rushCastTicks = param.int(ctx.params, "rushCastTicks", 24);
        const rushCooldownTicks = param.int(ctx.params, "rushCooldownTicks", 100);
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.30);

        const busyUntilTick = param.num(ctx.state, "busyUntilTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);
        const nextSkillTick = param.num(ctx.state, "nextSkillTick", 0);
        const cdSlamTick = param.num(ctx.state, "cdSlamTick", 0);
        const cdRushTick = param.num(ctx.state, "cdRushTick", 0);
        const preferRush = param.bool(ctx.state, "preferRush", false);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        if (ctx.tick < busyUntilTick) {
            return {};
        }

        if (visible && ctx.tick >= nextSkillTick) {
            const canSlam = dist <= slamRange && ctx.tick >= cdSlamTick;
            const canRush = dist >= rushMinRange && dist <= rushMaxRange && ctx.tick >= cdRushTick;

            const useRush = canRush && (!canSlam || preferRush);
            if (useRush) {
                const origin = ctx.self.position;
                const rushDir = vec.toward(origin, target.position, true);
                const rushLength = Math.max(4.5, Math.min(10.0, dist + 1.8));
                const rushWidth = 2.0;
                const area: AttackAreaSpec = {
                    shape: "box",
                    origin,
                    direction: rushDir,
                    length: rushLength,
                    width: rushWidth,
                    height: 2.0,
                };
                return {
                    state: {
                        ...ctx.state,
                        preferRush: false,
                        nextMeleeTick: ctx.tick + rushCastTicks + 14,
                        nextSkillTick: ctx.tick + rushCastTicks + 28,
                        cdRushTick: ctx.tick + rushCastTicks + rushCooldownTicks,
                        busyUntilTick: ctx.tick + rushCastTicks + 10,
                    },
                    commands: [
                        cmd.lookAt({ position: vec.addY(target.position, 1.0) }),
                        cmd.sound("minecraft:entity.wither_skeleton.ambient", origin, 1.0, 0.72),
                        cmd.particle({
                            pattern: "dust",
                            origin: vec.addY(origin, 0.65),
                            rgb: [235, 165, 65],
                            size: 1.2,
                            count: 12,
                            spread: { x: 0.5, y: 0.4, z: 0.5 },
                            viewers: "all",
                        }),
                        ...prepareAreaAttack({
                            timerId: RUSH_TIMER,
                            area,
                            warningTicks: rushCastTicks,
                            damage: {
                                attack: "MELEE",
                                ratio: param.num(ctx.params, "rushDamageRatio", 1.10),
                                knockback: 0.60,
                                hitParticle: "crit",
                                hitSound: "minecraft:entity.zombie.attack_wooden_door",
                            },
                            preview: { rgb: [245, 130, 50] },
                            state: { length: rushLength },
                        }),
                    ],
                };
            }

            if (canSlam) {
                const origin = ctx.self.position;
                const facing = vec.toward(origin, target.position, true);
                const area: AttackAreaSpec = {
                    shape: "cone",
                    origin,
                    direction: facing,
                    radius: slamRadius,
                    angle: slamAngle,
                    height: 1.8,
                };
                return {
                    state: {
                        ...ctx.state,
                        preferRush: true,
                        nextMeleeTick: ctx.tick + slamCastTicks + 14,
                        nextSkillTick: ctx.tick + slamCastTicks + 28,
                        cdSlamTick: ctx.tick + slamCastTicks + slamCooldownTicks,
                        busyUntilTick: ctx.tick + slamCastTicks + 10,
                    },
                    commands: [
                        cmd.lookAt({ position: vec.addY(target.position, 1.0) }),
                        cmd.sound("minecraft:entity.wither_skeleton.ambient", origin, 1.0, 0.65),
                        cmd.particle({
                            pattern: "dust",
                            origin: vec.addY(origin, 1.0),
                            rgb: [245, 180, 60],
                            size: 1.25,
                            count: 10,
                            spread: { x: 0.45, y: 0.35, z: 0.45 },
                            viewers: "all",
                        }),
                        ...prepareAreaAttack({
                            timerId: SLAM_TIMER,
                            area,
                            warningTicks: slamCastTicks,
                            damage: {
                                attack: "MELEE",
                                ratio: param.num(ctx.params, "slamDamageRatio", 1.20),
                                knockback: 0.45,
                                hitParticle: "crit",
                                hitSound: "minecraft:entity.zombie.attack_wooden_door",
                            },
                            preview: { rgb: [255, 110, 45] },
                        }),
                    ],
                };
            }
        }

        // 通常近接攻撃
        if (visible && dist <= meleeRange && ctx.tick >= nextMeleeTick) {
            return {
                state: {
                    ...ctx.state,
                    nextMeleeTick: ctx.tick + meleeIntervalTicks,
                    busyUntilTick: ctx.tick + MELEE_TICKS,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:entity.wither_skeleton.hurt", ctx.self.position, 0.8, 0.8),
                    ...prepareMelee(
                        ctx.self.position,
                        meleeRange,
                        MELEE_TICKS,
                        cmd.damageEntity(target.id, "MELEE", 1.05, {
                            knockback: 0.35,
                            hitParticle: "crit",
                            hitSound: "minecraft:entity.player.hurt",
                        }),
                    ),
                ],
            };
        }

        return {
            commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
        };
    },

    onTimer(ctx) {
        if (ctx.timerId === MELEE_TIMER) return resolveMelee(ctx);

        const origin = (ctx.state.origin as Vec3 | undefined) ?? ctx.self.position;
        const direction = vec.normalize((ctx.state.direction as Vec3 | undefined) ?? ctx.self.direction);

        if (ctx.timerId === SLAM_TIMER) {
            const slamRadius = param.num(ctx.params, "radius", 3.2);
            const slamAngle = param.num(ctx.params, "angleDegrees", 80);
            return {
                commands: [
                    cmd.sound("minecraft:entity.zombie.attack_wooden_door", origin, 1.0, 0.72),
                    cmd.sound("minecraft:block.sandstone.break", origin, 1.15, 0.75),
                    vfx.shaderRing(vec.addY(origin, 0.14), vfx.PALETTE.AMBER, 1.0, slamRadius * 1.95, 8),
                    cmd.particle({
                        pattern: "arc",
                        origin: vec.addY(origin, 0.9),
                        direction,
                        radius: slamRadius * 0.88,
                        startAngle: -slamAngle / 2,
                        endAngle: slamAngle / 2,
                        points: 14,
                        particle: "flame",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.addY(vec.forwardFrom(origin, direction, slamRadius * 0.55, true), 0.45),
                        rgb: [235, 175, 80],
                        size: 1.35,
                        count: 16,
                        spread: { x: 1.0, y: 0.4, z: 1.0 },
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        if (ctx.timerId === RUSH_TIMER) {
            const length = param.num(ctx.state, "length", 7.0);
            const rushSpeed = param.num(ctx.params, "speed", 1.20);
            const endPos = vec.forwardFrom(origin, direction, length, true);
            return {
                commands: [
                    cmd.velocity({
                        x: direction.x * rushSpeed,
                        y: 0.14,
                        z: direction.z * rushSpeed,
                    }),
                    cmd.sound("minecraft:entity.ravager.roar", origin, 0.75, 1.15),
                    cmd.sound("minecraft:block.sandstone.break", origin, 1.15, 0.7),
                    vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.AMBER, 1.0, 3.4, 8),
                    cmd.particle({
                        pattern: "line",
                        origin: vec.addY(origin, 0.6),
                        end: vec.addY(endPos, 0.6),
                        particle: "flame",
                        spacing: 0.55,
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "line",
                        origin: vec.addY(origin, 0.4),
                        end: vec.addY(endPos, 0.4),
                        particle: "crit",
                        spacing: 0.5,
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        return {};
    },
});
