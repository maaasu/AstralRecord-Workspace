import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * 冒険者スキル: マナバースト (adventurer_mana_burst)
 * 前方扇状に星光の魔力波を放ち、範囲内の敵へ無属性の魔法ダメージを与える（状態異常・ノックバックなし）
 */
export default defineSkill({
    id: "adventurer_mana_burst",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 6.0); // 魔力波の射程 (m)
        const angle = param.num(ctx.params, "angleDegrees", 90.0); // 扇形の開き角 (度。90° = 左右 45° ずつ)
        const damageRatio = param.num(ctx.params, "damageRatio", 1.25); // ダメージ倍率 (125%)
        const maxTargets = param.int(ctx.params, "maxTargets", 6); // 同時命中上限 (体)

        const origin = vec.addY(ctx.caster.position, 1.0); // 胴体高さ (足元 +1.0m) から放つ
        const forward = ctx.caster.direction;

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_mana_burst.cast", origin, 1.0, 1.05),
                // Java 版: 前方へ広がる 3D 波動モデル＋足元星光シェーダーリング / Bedrock 版: 弧パーティクル
                ...vfx.magicWave({
                    origin,
                    forward,
                    range,
                    model: "astralrecord:skill_mana_burst_wave",
                    palette: vfx.PALETTE.ASTRAL,
                    fallbackHalfAngleDeg: angle * 0.5,
                }),
                // 前方コーン範囲の無属性魔法ダメージ（状態異常なし・ノックバックなし）
                cmd.damageCone(ctx.caster.eyePosition, forward, range, angle, "MAGIC", damageRatio, {
                    element: "NONE",
                    maxTargets,
                    requireLineOfSight: true, // 壁越し遮蔽あり
                    hitParticle: "enchanted_hit", // 命中時の魔力火花パーティクル
                    hitDisplayModel: "astralrecord:skill_mana_burst_hit",
                    hitDisplayScale: 1.5,
                    hitDisplayDurationTicks: 6,
                }),
            ],
        };
    },
});
