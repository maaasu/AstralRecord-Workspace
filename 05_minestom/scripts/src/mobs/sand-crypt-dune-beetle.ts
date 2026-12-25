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
const RUSH_TIMER = "shell_rush";

/**
 * サンド・クリプトの地下砂窟「デューン・ビートル」(sand_crypt_dune_beetle) の攻撃 AI。
 * - 通常時は近接噛みつき（射程 2.2m・30 tick 間隔）で追い立てる。
 * - 距離 2.8m〜9.0m で視線が通ると、約 1.3 秒（26 tick）身構えて進路を予告し、
 *   硬殻を前に出して一直線に突進（MELEE 105%）する。
 */
export default defineMob({
    id: "sand_crypt_dune_beetle",

    onStart(ctx) {
        return {
            state: {
                nextMeleeTick: ctx.tick + 16,
                nextRushTick: ctx.tick + 28,
                busyUntilTick: 0,
            },
        };
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        const meleeRange = param.num(ctx.params, "meleeRange", 2.2);
        const meleeIntervalTicks = param.int(ctx.params, "meleeIntervalTicks", 30);
        const rushMinRange = param.num(ctx.params, "rushMinRange", 2.8);
        const rushMaxRange = param.num(ctx.params, "activationRange", 9.0);
        const rushCastTicks = param.int(ctx.params, "castTimeTicks", 26);
        const rushCooldownTicks = param.int(ctx.params, "cooldownTicks", 96);
        const damageRatio = param.num(ctx.params, "damageRatio", 1.05);
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.29);

        const busyUntilTick = param.num(ctx.state, "busyUntilTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);
        const nextRushTick = param.num(ctx.state, "nextRushTick", 0);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        if (ctx.tick < busyUntilTick) {
            return {};
        }

        // 硬殻の直線突進（予告と当たり判定を prepareAreaAttack で一致させる）
        if (visible && dist >= rushMinRange && dist <= rushMaxRange && ctx.tick >= nextRushTick) {
            const origin = ctx.self.position;
            const rushDir = vec.toward(origin, target.position, true);
            const rushLength = Math.max(4.2, Math.min(9.0, dist + 1.5));
            const rushWidth = 1.8;
            const area: AttackAreaSpec = {
                shape: "box",
                origin,
                direction: rushDir,
                length: rushLength,
                width: rushWidth,
                height: 1.8,
            };

            return {
                state: {
                    nextMeleeTick: ctx.tick + rushCastTicks + 16,
                    nextRushTick: ctx.tick + rushCastTicks + rushCooldownTicks,
                    busyUntilTick: ctx.tick + rushCastTicks + 10,
                },
                commands: [
                    cmd.lookAt({ position: vec.addY(target.position, 0.8) }),
                    cmd.sound("minecraft:entity.spider.ambient", origin, 0.95, 0.72),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.addY(origin, 0.45),
                        rgb: [210, 155, 85],
                        size: 1.15,
                        count: 10,
                        spread: { x: 0.45, y: 0.25, z: 0.45 },
                        viewers: "all",
                    }),
                    ...prepareAreaAttack({
                        timerId: RUSH_TIMER,
                        area,
                        warningTicks: rushCastTicks,
                        damage: {
                            attack: "MELEE",
                            ratio: damageRatio,
                            knockback: 0.55,
                            hitParticle: "crit",
                            hitSound: "minecraft:entity.player.hurt",
                        },
                        preview: { rgb: [235, 145, 55] },
                        state: { length: rushLength },
                    }),
                ],
            };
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
                    cmd.sound("minecraft:entity.spider.ambient", ctx.self.position, 0.75, 1.0),
                    ...prepareMelee(
                        ctx.self.position,
                        meleeRange,
                        MELEE_TICKS,
                        cmd.damageEntity(target.id, "MELEE", 1.0, {
                            knockback: 0.25,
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
        if (ctx.timerId !== RUSH_TIMER) return {};

        const origin = (ctx.state.origin as Vec3 | undefined) ?? ctx.self.position;
        const direction = vec.normalize((ctx.state.direction as Vec3 | undefined) ?? ctx.self.direction);
        const length = param.num(ctx.state, "length", 6.5);
        const rushSpeed = param.num(ctx.params, "speed", 1.18);
        const endPos = vec.forwardFrom(origin, direction, length, true);

        return {
            commands: [
                cmd.velocity({
                    x: direction.x * rushSpeed,
                    y: 0.14,
                    z: direction.z * rushSpeed,
                }),
                cmd.sound("minecraft:entity.ravager.roar", origin, 0.6, 1.3),
                cmd.sound("minecraft:block.sand.break", origin, 1.2, 0.75),
                vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.AMBER, 0.9, 2.8, 7),
                cmd.particle({
                    pattern: "line",
                    origin: vec.addY(origin, 0.45),
                    end: vec.addY(endPos, 0.45),
                    particle: "crit",
                    spacing: 0.5,
                    viewers: "all",
                }),
                cmd.particle({
                    pattern: "dust",
                    origin: vec.addY(vec.lerp(origin, endPos, 0.5), 0.4),
                    rgb: [215, 165, 95],
                    size: 1.2,
                    count: 14,
                    spread: { x: 0.9, y: 0.3, z: 0.9 },
                    viewers: "all",
                }),
                ...areaDamageFromState(ctx),
            ],
        };
    },
});
