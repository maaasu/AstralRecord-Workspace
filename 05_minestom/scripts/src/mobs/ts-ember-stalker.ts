import { defineMob } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

/**
 * 完全 TypeScript モブ AI のリファレンス実装。
 * - 中距離では反射する火球弾を発射し、近距離に入ると予告リング→灼熱爆発＋燃焼ゾーンを残す
 * - 被弾時 (onDamaged) に低HPなら一度だけ後方ステップして体勢を立て直す
 */
export default defineMob({
    id: "ts_ember_stalker",
    onStart() {
        return { state: { cooldownUntil: 0, retreated: false } };
    },
    onDamaged(ctx) {
        const retreated = Boolean(ctx.state.retreated);
        const hpRatio = ctx.self.maxHealth > 0 ? ctx.self.health / ctx.self.maxHealth : 1;
        if (!retreated && hpRatio <= 0.45 && ctx.target) {
            const away = vec.toward(ctx.target.position, ctx.self.position, true);
            return {
                state: { ...ctx.state, retreated: true, cooldownUntil: ctx.tick + 20 },
                commands: [
                    cmd.velocity({ x: away.x * 0.9, y: 0.35, z: away.z * 0.9 }),
                    cmd.dust(vec.addY(ctx.self.position, 1), [255, 110, 40], 1.4, 16),
                    cmd.sound("minecraft:entity.blaze.hurt", ctx.self.position, 0.9, 1.3),
                ],
            };
        }
        return {};
    },
    onThink(ctx) {
        if (!ctx.target) return {};
        const cooldownUntil = param.num(ctx.state, "cooldownUntil", 0);
        const dist = ctx.target.distance ?? 99;
        const burstRange = param.num(ctx.params, "burstRange", 4.2);

        if (dist > 11.0) {
            return { commands: [cmd.moveToward({ targetId: ctx.target.id, speed: 0.34 })] };
        }
        if (ctx.tick < cooldownUntil) {
            return { commands: [cmd.lookAt({ targetId: ctx.target.id })] };
        }

        // 中距離: 跳弾火球
        if (dist > burstRange) {
            const aim = vec.toward(ctx.self.eyePosition, ctx.target.eyePosition);
            return {
                state: { ...ctx.state, cooldownUntil: ctx.tick + 40 },
                commands: [
                    cmd.lookAt({ targetId: ctx.target.id }),
                    cmd.sound("minecraft:entity.blaze.shoot", ctx.self.position, 0.85, 1.15),
                    cmd.projectile({
                        origin: ctx.self.eyePosition,
                        direction: aim,
                        speed: 1.15,
                        range: 16,
                        hitRadius: 0.7,
                        bounces: 1,
                        ratio: param.num(ctx.params, "boltRatio", 0.95),
                        trailParticle: "flame",
                        hitParticle: "lava",
                        onHitTag: "ember_bolt",
                    }),
                ],
            };
        }

        // 近距離: 予告付き爆発
        return {
            state: { ...ctx.state, cooldownUntil: ctx.tick + 56, strikeOrigin: ctx.self.position },
            commands: [
                cmd.telegraph({
                    shape: "circle",
                    origin: ctx.self.position,
                    radius: 3.6,
                    durationTicks: 16,
                    rgb: [255, 80, 30],
                }),
                cmd.sound("minecraft:entity.blaze.ambient", ctx.self.position, 0.85, 1.1),
                cmd.timer("ember_burst", 16, {
                    state: { ...ctx.state, cooldownUntil: ctx.tick + 56, strikeOrigin: ctx.self.position },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        if (ctx.projectileTag !== "ember_bolt" || !ctx.hitTarget) return {};
        return {
            commands: [
                cmd.condition(ctx.hitTarget.id, "BURNING", 60, { chance: 80 }),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "ember_burst") return {};
        const origin = (ctx.state.strikeOrigin as { x: number; y: number; z: number } | undefined) ?? ctx.self.position;
        return {
            commands: [
                cmd.ringFx(origin, 3.6, "flame", 28),
                cmd.sound("minecraft:entity.generic.explode", origin, 0.75, 1.2),
                cmd.damageSphere(origin, 3.6, "MAGIC", param.num(ctx.params, "burstRatio", 1.25), {
                    element: "FIRE",
                    knockback: 0.5,
                }),
                cmd.zone({
                    zoneId: "ember_puddle",
                    shape: "circle",
                    origin,
                    radius: 3.0,
                    durationTicks: 50,
                    tickIntervalTicks: 15,
                    particle: "flame",
                }),
            ],
        };
    },
    onZoneTick(ctx) {
        if (ctx.zoneId !== "ember_puddle" || !ctx.zoneOrigin) return {};
        return {
            commands: [
                cmd.damageSphere(ctx.zoneOrigin, 3.0, "MAGIC", 0.35, { element: "FIRE" }),
            ],
        };
    },
});
