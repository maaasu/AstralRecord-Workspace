import { defineSkill } from "@astralrecord/api";
import { cmd, param } from "@astralrecord/kit";

/**
 * 冒険者スキル: クイックショット (adventurer_quick_shot)
 * 素早く非貫通の矢を放ち、単体へ間接無属性ダメージを与える基礎射撃。
 */
export default defineSkill({
    id: "adventurer_quick_shot",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 12.0);
        const damageRatio = param.num(ctx.params, "damageRatio", 2.25);

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_quick_shot.shoot", ctx.caster.position, 1.0, 1.05),
                cmd.projectile({
                    speed: 2.4,
                    range,
                    hitRadius: 0.45,
                    itemModel: "astralrecord:skill_quick_shot_bolt",
                    modelScale: 1.0,
                    trailParticle: "crit",
                    hitParticle: "crit",
                    onHitTag: "quick_shot",
                    state: { damageRatio },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        if (ctx.tag !== "quick_shot" || ctx.reason !== "entity" || !ctx.target) return {};
        const damageRatio = param.num(ctx.state, "damageRatio", 2.25);
        return {
            commands: [
                cmd.damageEntity(ctx.target.id, "RANGED", damageRatio, {
                    element: "NONE",
                    hitParticle: "crit",
                    hitDisplayModel: "astralrecord:skill_quick_shot_impact",
                    hitDisplayScale: 1.1,
                    hitDisplayDurationTicks: 6,
                    hitSound: "astralrecord:skill.adventurer_quick_shot.hit",
                }),
            ],
        };
    },
});
