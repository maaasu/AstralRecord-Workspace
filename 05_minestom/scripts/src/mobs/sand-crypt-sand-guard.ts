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

const MELEE_TICKS = 8; // 通常打撃の 0.4 秒回避猶予
const CLEAVE_TIMER = "sand_cleave";

/**
 * サンド・クリプトの地下砂窟「サンド・ガード」(sand_crypt_sand_guard) の攻撃 AI。
 * - 堅実に接近して通常近接（射程 2.2m・30 tick 間隔）で戦う。
 * - 射程 3.4m 以内でクールダウンが明けると、1.1 秒（22 tick）振りかぶったあとに
 *   前方 90°・半径 3.0m の扇形へ砂塵を伴う斬り払い（MELEE 110%）を放つ。
 */
export default defineMob({
    id: "sand_crypt_sand_guard",

    onStart(ctx) {
        return {
            state: {
                nextMeleeTick: ctx.tick + 16,
                nextCleaveTick: ctx.tick + 30,
                busyUntilTick: 0,
            },
        };
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        const meleeRange = param.num(ctx.params, "meleeRange", 2.2);
        const meleeIntervalTicks = param.int(ctx.params, "meleeIntervalTicks", 30);
        const activationRange = param.num(ctx.params, "activationRange", 3.4);
        const castTimeTicks = param.int(ctx.params, "castTimeTicks", 22);
        const cooldownTicks = param.int(ctx.params, "cooldownTicks", 90);
        const cleaveRadius = param.num(ctx.params, "radius", 3.0);
        const cleaveAngle = param.num(ctx.params, "angleDegrees", 90);
        const damageRatio = param.num(ctx.params, "damageRatio", 1.10);
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.27);

        const busyUntilTick = param.num(ctx.state, "busyUntilTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);
        const nextCleaveTick = param.num(ctx.state, "nextCleaveTick", 0);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        if (ctx.tick < busyUntilTick) {
            return {};
        }

        // 前方扇形の砂塵斬り払い（予告と当たり判定を prepareAreaAttack で一致させる）
        if (visible && dist <= activationRange && ctx.tick >= nextCleaveTick) {
            const origin = ctx.self.position;
            const facing = vec.toward(origin, target.position, true);
            const area: AttackAreaSpec = {
                shape: "cone",
                origin,
                direction: facing,
                radius: cleaveRadius,
                angle: cleaveAngle,
                height: 1.6,
            };
            return {
                state: {
                    nextMeleeTick: ctx.tick + castTimeTicks + 16,
                    nextCleaveTick: ctx.tick + castTimeTicks + cooldownTicks,
                    busyUntilTick: ctx.tick + castTimeTicks + 8,
                },
                commands: [
                    cmd.lookAt({ position: vec.addY(target.position, 1.0) }),
                    cmd.sound("minecraft:entity.husk.ambient", origin, 0.9, 0.78),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.addY(origin, 0.9),
                        rgb: [220, 175, 105],
                        size: 1.1,
                        count: 8,
                        spread: { x: 0.45, y: 0.3, z: 0.45 },
                        viewers: "all",
                    }),
                    ...prepareAreaAttack({
                        timerId: CLEAVE_TIMER,
                        area,
                        warningTicks: castTimeTicks,
                        damage: {
                            attack: "MELEE",
                            ratio: damageRatio,
                            knockback: 0.30,
                            hitParticle: "crit",
                            hitSound: "minecraft:entity.player.hurt",
                        },
                        preview: { rgb: [235, 165, 70] },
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
                    cmd.sound("minecraft:entity.husk.ambient", ctx.self.position, 0.75, 0.95),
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
        if (ctx.timerId !== CLEAVE_TIMER) return {};

        const origin = (ctx.state.origin as Vec3 | undefined) ?? ctx.self.position;
        const direction = vec.normalize((ctx.state.direction as Vec3 | undefined) ?? ctx.self.direction);
        const cleaveRadius = param.num(ctx.params, "radius", 3.0);
        const cleaveAngle = param.num(ctx.params, "angleDegrees", 90);

        return {
            commands: [
                cmd.sound("minecraft:entity.player.attack.sweep", origin, 1.0, 0.85),
                cmd.sound("minecraft:block.sand.break", origin, 1.1, 0.8),
                vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.AMBER, 0.8, cleaveRadius * 1.85, 7),
                cmd.particle({
                    pattern: "arc",
                    origin: vec.addY(origin, 0.85),
                    direction,
                    radius: cleaveRadius * 0.85,
                    startAngle: -cleaveAngle / 2,
                    endAngle: cleaveAngle / 2,
                    points: 12,
                    particle: "crit",
                    viewers: "all",
                }),
                cmd.particle({
                    pattern: "dust",
                    origin: vec.addY(vec.forwardFrom(origin, direction, cleaveRadius * 0.5, true), 0.5),
                    rgb: [225, 185, 115],
                    size: 1.25,
                    count: 14,
                    spread: { x: 0.9, y: 0.35, z: 0.9 },
                    viewers: "all",
                }),
                ...areaDamageFromState(ctx),
            ],
        };
    },
});
