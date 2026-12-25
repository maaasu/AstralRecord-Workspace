import { defineMob } from "@astralrecord/api";
import type { Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import {
    areaDamageFromState,
    lockedShot,
    prepareAreaAttack,
    prepareShot,
} from "../shared/attack-preview.ts";
import type { AttackAreaSpec } from "../shared/attack-preview.ts";

const BOLT_TIMER = "solar_bolt";
const BURST_TIMER = "heat_burst";

/**
 * サンド・クリプトの地下砂窟「[精鋭] サン・シャーマン」(sand_crypt_elite_sun_shaman) の攻撃 AI。
 * - 11m 前後の間合いを保ち、近づかれすぎると距離を取る魔法系の精鋭術師。
 * - 通常技として太陽熱の魔弾（MAGIC 100%、構え 12 tick）を放つ。
 * - クールダウンごとに標的の足元へ半径 2.4m の熱砂噴出（MAGIC 120%＋短い炎上、予告 30 tick）を仕掛ける。
 */
export default defineMob({
    id: "sand_crypt_elite_sun_shaman",

    onStart(ctx) {
        return {
            state: {
                nextBoltTick: ctx.tick + 16,
                nextBurstTick: ctx.tick + 42,
                busyUntilTick: 0,
            },
        };
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        const boltRange = param.num(ctx.params, "activationRange", 18.0);
        const burstRange = param.num(ctx.params, "burstActivationRange", 15.0);
        const preferredRange = param.num(ctx.params, "preferredRange", 11.0);
        const retreatRange = param.num(ctx.params, "retreatRange", 5.5);
        const boltCastTicks = param.int(ctx.params, "castTimeTicks", 12);
        const boltCooldownTicks = param.int(ctx.params, "cooldownTicks", 30);
        const burstCastTicks = param.int(ctx.params, "burstCastTicks", 30);
        const burstCooldownTicks = param.int(ctx.params, "burstCooldownTicks", 96);
        const burstRadius = param.num(ctx.params, "radius", 2.4);
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.30);

        const busyUntilTick = param.num(ctx.state, "busyUntilTick", 0);
        const nextBoltTick = param.num(ctx.state, "nextBoltTick", 0);
        const nextBurstTick = param.num(ctx.state, "nextBurstTick", 0);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        if (ctx.tick < busyUntilTick) return {};

        if (!visible || dist > boltRange) {
            return {
                commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
            };
        }

        // 熱砂噴出: 標的足元に半径 2.4m の円形予告を出してから噴き上げる
        if (dist <= burstRange && ctx.tick >= nextBurstTick) {
            const burstOrigin = target.position;
            const area: AttackAreaSpec = {
                shape: "circle",
                origin: burstOrigin,
                radius: burstRadius,
                height: 1.8,
            };
            return {
                state: {
                    nextBoltTick: ctx.tick + burstCastTicks + 16,
                    nextBurstTick: ctx.tick + burstCastTicks + burstCooldownTicks,
                    busyUntilTick: ctx.tick + burstCastTicks + 8,
                },
                commands: [
                    cmd.lookAt({ position: vec.addY(burstOrigin, 1.0) }),
                    cmd.sound("minecraft:entity.evoker.prepare_attack", ctx.self.position, 1.0, 0.95),
                    cmd.sound("minecraft:block.fire.ambient", burstOrigin, 0.9, 1.1),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(burstOrigin, 0.2),
                        radius: burstRadius,
                        points: 18,
                        particle: "flame",
                        viewers: "all",
                    }),
                    ...prepareAreaAttack({
                        timerId: BURST_TIMER,
                        area,
                        warningTicks: burstCastTicks,
                        damage: {
                            attack: "MAGIC",
                            element: "FIRE",
                            ratio: param.num(ctx.params, "burstDamageRatio", 1.20),
                            hitParticle: "flame",
                            hitSound: "minecraft:entity.blaze.shoot",
                        },
                        preview: { rgb: [255, 115, 40] },
                        state: { radius: burstRadius },
                    }),
                ],
            };
        }

        // 太陽魔弾: 12 tick の照準予告のあと高速火弾を放つ
        if (ctx.tick >= nextBoltTick) {
            const aimPos = vec.addY(target.position, 1.0);
            const aimDir = vec.toward(ctx.self.eyePosition, aimPos);
            const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.26) + 0.30;
            const shot = { origin: ctx.self.eyePosition, direction: aimDir, range: 22, hitRadius };
            return {
                state: {
                    ...ctx.state,
                    nextBoltTick: ctx.tick + boltCastTicks + boltCooldownTicks,
                    busyUntilTick: ctx.tick + boltCastTicks,
                },
                commands: [
                    cmd.lookAt({ position: aimPos }),
                    cmd.sound("minecraft:entity.evoker.cast_spell", ctx.self.position, 0.9, 1.15),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.forwardFrom(ctx.self.eyePosition, aimDir, 0.75),
                        rgb: [255, 155, 50],
                        size: 1.05,
                        count: 7,
                        spread: { x: 0.16, y: 0.16, z: 0.16 },
                        viewers: "all",
                    }),
                    ...prepareShot(ctx.self.position, shot, boltCastTicks, BOLT_TIMER),
                ],
            };
        }

        if (dist < retreatRange) {
            const away = vec.toward(target.position, ctx.self.position, true);
            return {
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.velocity({ x: away.x * 0.25, y: 0.0, z: away.z * 0.25 }),
                ],
            };
        }
        if (dist > preferredRange + 2.0) {
            return {
                commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed * 0.9 })],
            };
        }

        return {
            commands: [cmd.lookAt({ targetId: target.id })],
        };
    },

    onTimer(ctx) {
        if (ctx.timerId === BOLT_TIMER) {
            const shot = lockedShot(ctx);
            if (!shot) return {};
            const damageRatio = param.num(ctx.params, "damageRatio", 1.00);
            const projectileSpeed = param.num(ctx.params, "projectileSpeed", 1.35);
            return {
                commands: [
                    cmd.sound("minecraft:entity.blaze.shoot", ctx.self.position, 0.95, 1.1),
                    vfx.shaderFlare(vec.forwardFrom(shot.origin, shot.direction, 0.5), vfx.PALETTE.AMBER, 0.45, 1.0, 5, 1),
                    cmd.projectile({
                        ...shot,
                        speed: projectileSpeed,
                        attack: "MAGIC",
                        element: "FIRE",
                        ratio: damageRatio,
                        itemModel: "minecraft:fire_charge",
                        material: "minecraft:fire_charge",
                        modelScale: 0.65,
                        trailParticle: "flame",
                        hitParticle: "flame",
                    }),
                ],
            };
        }

        if (ctx.timerId === BURST_TIMER) {
            const origin = (ctx.state.origin as Vec3 | undefined) ?? ctx.self.position;
            const radius = param.num(ctx.state, "radius", 2.4);
            return {
                commands: [
                    cmd.sound("minecraft:entity.generic.explode", origin, 0.65, 1.2),
                    cmd.sound("minecraft:item.firecharge.use", origin, 1.0, 0.9),
                    vfx.shaderFlare(vec.addY(origin, 0.45), vfx.PALETTE.AMBER, 1.0, radius * 1.75, 8),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.25),
                        radius,
                        points: 20,
                        particle: "flame",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.7),
                        particle: "campfire_cosy_smoke",
                        count: 10,
                        spread: { x: 0.65, y: 0.5, z: 0.65 },
                        speed: 0.05,
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                    cmd.conditionArea(origin, radius, "BURNING", 40, {
                        power: 0.7,
                        chance: 65,
                        attack: "MAGIC",
                    }),
                ],
            };
        }

        return {};
    },
});
