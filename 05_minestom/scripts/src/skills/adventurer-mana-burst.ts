import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

/**
 * 冒険者スキル: マナバースト (adventurer_mana_burst)
 * 前方扇形（range, angle）へ純粋魔力の波を放ち、最大 maxTargets 体へ無属性魔法ダメージを与える。
 */
export default defineSkill({
    id: "adventurer_mana_burst",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 7.0);
        const angle = param.num(ctx.params, "angle", 60.0);
        const damageRatio = param.num(ctx.params, "damageRatio", 1.32);
        const maxTargets = param.int(ctx.params, "maxTargets", 6);

        const dir = ctx.caster.direction;
        const waveOrigin = vec.addY(vec.forwardFrom(ctx.caster.eyePosition, dir, 0.35), -0.25);
        const waveEnd = vec.forwardFrom(waveOrigin, dir, range * 0.65);
        const yaw = vec.yawFromDirection(dir);

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_mana_burst.cast", ctx.caster.position, 1.0, 1.0),
                cmd.display({
                    kind: "item",
                    itemModel: "astralrecord:skill_mana_burst_wave",
                    origin: waveOrigin,
                    end: waveEnd,
                    yaw,
                    scale: 0.9,
                    endScale: 2.3,
                    durationTicks: 8,
                    interpolationTicks: 7,
                }),
                cmd.arcFx(waveOrigin, dir, range * 0.55, -angle / 2, angle / 2, "enchant", 18),
                cmd.arcFx(waveOrigin, dir, range * 0.9, -angle / 2, angle / 2, "end_rod", 20),
                cmd.damageCone(ctx.caster.eyePosition, dir, range, angle, "MAGIC", damageRatio, {
                    element: "NONE",
                    maxTargets,
                    knockback: 0,
                    hitParticle: "enchant",
                    hitDisplayModel: "astralrecord:skill_mana_burst_hit",
                    hitDisplayScale: 1.25,
                    hitDisplayDurationTicks: 6,
                }),
            ],
        };
    },
});
