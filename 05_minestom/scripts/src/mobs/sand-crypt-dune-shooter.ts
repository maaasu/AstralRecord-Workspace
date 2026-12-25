import { defineMob } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { lockedShot, prepareShot } from "../shared/attack-preview.ts";

const SHOT_TIMER_ID = "sand_shot";

/**
 * サンド・クリプトの地下砂窟「デューン・シューター」(sand_crypt_dune_shooter) の攻撃 AI。
 * - 12m 前後の距離を保ちつつ、近距離（5.5m 未満）まで詰められると後退する。
 * - 0.6 秒（12 tick）の照準予告のあと、砂塵をまとった鋭い矢（RANGED 95%）を放つ。
 */
export default defineMob({
    id: "sand_crypt_dune_shooter",

    onStart(ctx) {
        return {
            state: {
                nextShotTick: ctx.tick + 16,
                aimUntilTick: 0,
            },
        };
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        const activationRange = param.num(ctx.params, "activationRange", 16.0);
        const preferredRange = param.num(ctx.params, "preferredRange", 12.0);
        const retreatRange = param.num(ctx.params, "retreatRange", 5.5);
        const castTimeTicks = param.int(ctx.params, "castTimeTicks", 12);
        const cooldownTicks = param.int(ctx.params, "cooldownTicks", 34);
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.30);

        const aimUntilTick = param.num(ctx.state, "aimUntilTick", 0);
        const nextShotTick = param.num(ctx.state, "nextShotTick", 0);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        if (ctx.tick < aimUntilTick) return {};

        if (!visible || dist > activationRange) {
            return {
                commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
            };
        }

        if (ctx.tick >= nextShotTick) {
            const aimPos = vec.addY(target.position, 1.0);
            const aimDir = vec.toward(ctx.self.eyePosition, aimPos);
            const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.22) + 0.30;
            const shot = { origin: ctx.self.eyePosition, direction: aimDir, range: 20, hitRadius };
            return {
                state: {
                    nextShotTick: ctx.tick + castTimeTicks + cooldownTicks,
                    aimUntilTick: ctx.tick + castTimeTicks,
                },
                commands: [
                    cmd.lookAt({ position: aimPos }),
                    cmd.sound("minecraft:item.crossbow.loading_start", ctx.self.position, 0.85, 1.05),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.forwardFrom(ctx.self.eyePosition, aimDir, 0.7),
                        rgb: [235, 195, 110],
                        size: 0.95,
                        count: 6,
                        spread: { x: 0.14, y: 0.14, z: 0.14 },
                        viewers: "all",
                    }),
                    ...prepareShot(ctx.self.position, shot, castTimeTicks, SHOT_TIMER_ID),
                ],
            };
        }

        if (dist < retreatRange) {
            const away = vec.toward(target.position, ctx.self.position, true);
            return {
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.velocity({ x: away.x * 0.24, y: 0.0, z: away.z * 0.24 }),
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
        if (ctx.timerId !== SHOT_TIMER_ID) return {};
        const shot = lockedShot(ctx);
        if (!shot) return {};

        const damageRatio = param.num(ctx.params, "damageRatio", 0.95);
        const projectileSpeed = param.num(ctx.params, "projectileSpeed", 1.32);

        return {
            commands: [
                cmd.sound("minecraft:entity.arrow.shoot", ctx.self.position, 0.95, 1.0),
                vfx.shaderFlare(vec.forwardFrom(shot.origin, shot.direction, 0.5), vfx.PALETTE.AMBER, 0.35, 0.85, 5, 1),
                cmd.projectile({
                    ...shot,
                    speed: projectileSpeed,
                    attack: "RANGED",
                    ratio: damageRatio,
                    itemModel: "minecraft:arrow",
                    material: "minecraft:arrow",
                    modelScale: 0.9,
                    trailParticle: "crit",
                    hitParticle: "crit",
                }),
            ],
        };
    },
});
