import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

/**
 * 完全 TypeScript 汎用スキルのリファレンス実装。
 * - @astralrecord/kit による簡潔なコマンド・ベクトル・パラメータ記述
 * - 誘導付き光弾 (spawnProjectile) → 着弾時爆発 & 持続星陣ゾーン (spawnZone)
 * - ゾーン毎 tick の DoT + 引き寄せ (pull) + RGB ダスト / 螺旋パーティクル演出
 * - YAML マスターデータ (params) による数値差し替え対応
 */
export default defineSkill({
    id: "ts_starburst_nova",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 18);
        const speed = param.num(ctx.params, "speed", 1.6);
        const ratio = param.num(ctx.params, "damageRatio", 1.4);
        const homing = param.num(ctx.params, "homingStrength", 0.12);

        return {
            accepted: true,
            commands: [
                cmd.sound("minecraft:entity.blaze.shoot", ctx.caster.position, 0.9, 1.25),
                cmd.helix(ctx.caster.position, 1.1, 2.2, "end_rod", 1.5, 24),
                cmd.projectile({
                    speed,
                    range,
                    hitRadius: 0.6,
                    homingStrength: homing,
                    homingRange: 10,
                    trailParticle: "end_rod",
                    hitParticle: "explosion",
                    onHitTag: "starburst",
                    state: { ratio },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        const ratio = param.num(ctx.state, "ratio", 1.4);
        const center = ctx.impactPosition;

        return {
            commands: [
                cmd.dust(center, [255, 196, 64], 1.6, 22, vec.of(0.8, 0.8, 0.8)),
                cmd.ringFx(center, 3.2, "flame", 28),
                cmd.sound("minecraft:entity.generic.explode", center, 0.75, 1.3),
                cmd.damageSphere(center, 3.2, "MAGIC", ratio, {
                    element: "FIRE",
                    maxTargets: 6,
                    bonusCritRate: 10,
                    knockback: 0.35,
                    hitParticle: "flame",
                }),
                cmd.conditionArea(center, 3.2, "BURNING", 80, { chance: 60, power: 1.0 }),
                // 着弾地点に持続星陣を展開し、周囲の敵を引き寄せつつ継続ダメージ
                cmd.zone({
                    zoneId: "starburst_field",
                    shape: "circle",
                    origin: center,
                    radius: 3.8,
                    durationTicks: 60,
                    tickIntervalTicks: 15,
                    rgb: [120, 210, 255],
                    state: { ratio: ratio * 0.45 },
                }),
            ],
        };
    },
    onZoneTick(ctx) {
        if (ctx.zoneId !== "starburst_field") return {};
        const ratio = param.num(ctx.state, "ratio", 0.65);

        return {
            commands: [
                cmd.pull(ctx.origin, ctx.radius, 0.45, 0.15, 8),
                cmd.sound("minecraft:block.amethyst_block.chime", ctx.origin, 0.8, 1.0 + ctx.tickIndex * 0.12),
                cmd.damageSphere(ctx.origin, ctx.radius, "MAGIC", ratio, {
                    element: "LIGHT",
                    maxTargets: 8,
                    defensePenetration: 0.15,
                    lifestealRatio: 0.08,
                }),
            ],
        };
    },
});
