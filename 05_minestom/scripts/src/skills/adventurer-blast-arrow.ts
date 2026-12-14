import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

/**
 * 冒険者スキル: ブラストアロー (adventurer_blast_arrow)
 * 敵または地形に命中すると衝撃波を起こし、半径 radius 内の敵へ無属性の間接範囲ダメージを与える。
 * 最大射程へ無衝突で到達した場合は爆発せず消滅する。
 */
export default defineSkill({
    id: "adventurer_blast_arrow",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 14.0);
        const radius = param.num(ctx.params, "radius", 4.5);
        const damageRatio = param.num(ctx.params, "damageRatio", 1.74);
        const maxTargets = param.int(ctx.params, "maxTargets", 6);
        const speed = param.num(ctx.params, "projectileSpeed", 1.35);
        const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.45);

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_blast_arrow.shoot", ctx.caster.position, 1.0, 1.0),
                cmd.projectile({
                    speed,
                    range,
                    hitRadius,
                    itemModel: "astralrecord:skill_blast_arrow_bolt",
                    modelScale: 1.1,
                    trailParticle: "smoke",
                    hitParticle: "explosion",
                    onHitTag: "blast_arrow",
                    state: { radius, damageRatio, maxTargets },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        if (ctx.tag !== "blast_arrow") return {};
        if (ctx.reason !== "entity" && ctx.reason !== "block") return {};

        const radius = param.num(ctx.state, "radius", 4.5);
        const damageRatio = param.num(ctx.state, "damageRatio", 1.74);
        const maxTargets = param.int(ctx.state, "maxTargets", 6);
        const center = ctx.impactPosition;
        // ブロック表面/内部での自己遮蔽を防ぐため、壁着弾時は進行方向の逆へわずかに手前を判定原点とする
        const damageOrigin =
            ctx.reason === "block"
                ? vec.sub(center, vec.mul(vec.normalize(ctx.direction), 0.15))
                : center;

        return {
            commands: [
                cmd.sound("astralrecord:skill.adventurer_blast_arrow.explode", center, 1.0, 1.0),
                cmd.display({
                    kind: "item",
                    itemModel: "astralrecord:skill_blast_arrow_explosion",
                    origin: center,
                    billboard: "center",
                    scale: radius * 0.4,
                    endScale: radius * 0.9,
                    durationTicks: 8,
                    interpolationTicks: 6,
                }),
                cmd.ringFx(center, radius, "flame", 28),
                cmd.cloudFx(center, "explosion", 12, vec.of(0.8, 0.5, 0.8), 0.08),
                cmd.damageArea({
                    shape: "radius",
                    origin: damageOrigin,
                    radius,
                    height: radius,
                    maxTargets,
                    requireLineOfSight: true,
                    attack: "RANGED",
                    element: "NONE",
                    ratio: damageRatio,
                    knockback: 0,
                    hitParticle: "crit",
                }),
            ],
        };
    },
});
