import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * 冒険者スキル: ブラストアロー (adventurer_blast_arrow)
 * 爆発矢を発射し、敵またはブロック着弾時に範囲ダメージ＋確率で炎上を付与（射程端では不発）
 */
export default defineSkill({
    id: "adventurer_blast_arrow",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 20.0); // 最大射程 (m)
        const speed = param.num(ctx.params, "speed", 2.0); // 弾速 (m/tick)
        const hitRadius = param.num(ctx.params, "hitRadius", 0.7); // 当たり判定半径 (m)
        const explosionRadius = param.num(ctx.params, "explosionRadius", 3.5); // 爆発範囲の半径 (m)
        const damageRatio = param.num(ctx.params, "damageRatio", 1.3); // 爆発ダメージ倍率 (130%)
        const maxTargets = param.int(ctx.params, "maxTargets", 6); // 爆発の最大同時命中数 (体)
        const burnChance = param.num(ctx.params, "burnChance", 20.0); // 炎上付与確率 (%)
        const burnTicks = param.int(ctx.params, "burnDurationTicks", 100); // 炎上持続時間 (100 tick = 5秒)

        const origin = ctx.caster.eyePosition;
        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_blast_arrow.shoot", origin, 1.0, 1.0),
                // 発射口に琥珀色のシェーダーフレア（Java 専用）
                vfx.shaderFlare(origin, vfx.PALETTE.AMBER, 0.7, 1.55, 5, 1),
                cmd.projectile({
                    origin,
                    direction: ctx.caster.direction,
                    speed,
                    range,
                    hitRadius,
                    piercing: false,
                    itemModel: "astralrecord:skill_blast_arrow_bolt",
                    modelScale: vec.of(0.55, 0.55, 1.55), // 重厚な爆発矢の比率
                    modelSpinDegPerTick: 18, // 飛翔スピン (18°/tick)
                    particleViewers: "all", // Java 版にも炎の軌跡・着弾パーティクルを併用表示
                    trailParticle: "flame", // 飛翔軌跡パーティクル
                    hitParticle: "explosion",
                    onHitTag: "blast_arrow",
                    state: { explosionRadius, damageRatio, maxTargets, burnChance, burnTicks },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        // 敵またはブロックに当たった時だけ爆発（射程端 "range" では爆発させない）
        if (ctx.reason === "range") return {};
        const explosionRadius = param.num(ctx.state, "explosionRadius", 3.5);
        const damageRatio = param.num(ctx.state, "damageRatio", 1.3);
        const maxTargets = param.int(ctx.state, "maxTargets", 6);
        const burnChance = param.num(ctx.state, "burnChance", 20.0);
        const burnTicks = param.int(ctx.state, "burnTicks", 100);

        // ブロック着弾時は壁面内部めり込みによる LOS 自己遮蔽を防ぐため、進行方向と逆へ 0.15m 引き戻す
        const pos =
            ctx.reason === "block"
                ? vec.sub(ctx.impactPosition, vec.mul(vec.normalize(ctx.direction), 0.15))
                : ctx.impactPosition;

        return {
            commands: [
                cmd.sound("astralrecord:skill.adventurer_blast_arrow.explode", pos, 1.1, 0.95),
                // Java 版: 回転拡大 3D 爆発＋水平シェーダーリング＋中心フレア / Bedrock 版: 球状炎粒子
                ...vfx.explosion({
                    origin: pos,
                    radius: explosionRadius,
                    model: "astralrecord:skill_blast_arrow_explosion",
                    palette: vfx.PALETTE.AMBER,
                }),
                cmd.damageSphere(pos, explosionRadius, "RANGED", damageRatio, {
                    element: "FIRE",
                    maxTargets,
                    requireLineOfSight: true, // 爆発が厚い壁を貫通しないようにする
                    knockback: 0.3,
                }),
                cmd.conditionArea(pos, explosionRadius, "BURNING", burnTicks, { chance: burnChance, attack: "RANGED" }),
            ],
        };
    },
});
