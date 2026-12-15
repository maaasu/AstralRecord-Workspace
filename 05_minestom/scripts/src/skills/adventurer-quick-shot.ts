import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * 冒険者スキル: クイックショット (adventurer_quick_shot)
 * 高速スピンする 3D 矢を直線発射し、最初に命中した敵 1 体へ遠距離ダメージを与える
 */
export default defineSkill({
    id: "adventurer_quick_shot",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 18.0); // 最大射程 (m)
        const speed = param.num(ctx.params, "speed", 2.5); // 弾速 (m/tick、毎秒 50m の高速弾)
        const hitRadius = param.num(ctx.params, "hitRadius", 0.65); // 当たり判定の太さ (m)
        const damageRatio = param.num(ctx.params, "damageRatio", 1.15); // ダメージ倍率 (115%)

        const origin = ctx.caster.eyePosition;
        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_quick_shot.shoot", origin, 0.9, 1.1),
                // 発射口に翡翠色のシェーダーフレアを一瞬表示（Java 専用）
                vfx.shaderFlare(origin, vfx.PALETTE.JADE, 0.6, 1.25, 5, 1),
                cmd.projectile({
                    origin,
                    direction: ctx.caster.direction,
                    speed,
                    range,
                    hitRadius,
                    piercing: false, // 非貫通（最初の 1 体で終了）
                    itemModel: "astralrecord:skill_quick_shot_bolt",
                    modelScale: vec.of(0.42, 0.42, 1.35), // 細長い矢の比率
                    modelSpinDegPerTick: 24, // 飛翔中に進行軸周りで高速スピン (24°/tick)
                    particleViewers: "all", // Java 版にも控えめな軌跡・着弾パーティクルを併用表示
                    trailParticle: "crit", // 飛翔軌跡パーティクル
                    hitParticle: "crit",
                    onHitTag: "quick_shot",
                    state: { damageRatio },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        if (ctx.reason !== "entity" || !ctx.target) return {};
        const damageRatio = param.num(ctx.state, "damageRatio", 1.15);
        return {
            commands: [
                cmd.sound("astralrecord:skill.adventurer_quick_shot.hit", ctx.impactPosition, 0.85, 1.05),
                // Java 版: 回転拡大 3D インパクト＋翡翠色フレア / Bedrock 版: 粒子
                ...vfx.burstImpact({
                    origin: ctx.impactPosition,
                    model: "astralrecord:skill_quick_shot_impact",
                    palette: vfx.PALETTE.JADE,
                    startScale: 0.5,
                    endScale: 1.45,
                    durationTicks: 6,
                    flareStart: 0.85,
                    flareEnd: 1.65,
                    fallbackParticle: "crit",
                }),
                cmd.damageEntity(ctx.target.id, "RANGED", damageRatio, { element: "NONE" }),
            ],
        };
    },
});
