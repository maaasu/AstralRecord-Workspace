import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * メイジ Tier 1 スキル: ヒールオーラ (mage_heal_aura)
 * 自身中心・半径 4m（高さ 3m）のパーティ味方全員（自身含む）を即時回復する。
 * 回復量は「固定最低値 (healAmount)」と「対象の現在 HP × healPercent%」の大きい方のみを適用する。
 */
export default defineSkill({
    id: "mage_heal_aura",
    onCast(ctx) {
        const radius = param.num(ctx.params, "radius", 4.0); // 回復オーラ半径 (4m)
        const height = param.num(ctx.params, "height", 3.0); // 判定高さ (3m)
        const healAmount = param.num(ctx.params, "healAmount", 5.0); // 固定最低回復量 (Lv1: 5 〜 Lv10: 50)
        const healPercent = param.num(ctx.params, "healPercent", 1.0); // 対象現在 HP 割合 (Lv1: 1% 〜 Lv5+: 5%)

        const origin = ctx.caster.position;
        const selfHeal = Math.max(healAmount, ctx.caster.health * (healPercent / 100.0));

        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.mage_heal_aura.cast", origin, 1.0, 1.0),
            // 桜桃・真珠色の 3D 聖癒魔法陣＋水平シェーダーリング
            ...vfx.magicCircle({
                origin,
                radius,
                model: "astralrecord:skill_mage_heal_aura_ring",
                palette: vfx.PALETTE.ASTRAL,
                durationTicks: 18,
                heightScale: 1.6,
                spinDeg: 110,
                fallbackParticle: "heart",
            }),
            // 自身を回復（固定最低値 vs 現在 HP 割合の大きい方のみ）
            cmd.healSelf({ amount: selfHeal }),
            cmd.dust(vec.addY(origin, 1.1), [248, 172, 224], 1.1, 8, vec.of(0.55, 0.5, 0.55)),
        ];

        // 範囲内のパーティ味方それぞれへ個別に max(healAmount, ally.health * healPercent%) を適用
        for (const ally of ctx.nearbyAllies ?? []) {
            const horiz = vec.horizontalDistance(origin, ally.position);
            const dy = Math.abs(ally.position.y - origin.y);
            if (horiz > radius || dy > height) continue;

            const allyHeal = Math.max(healAmount, ally.health * (healPercent / 100.0));
            commands.push(
                cmd.healEntity(ally.id, { amount: allyHeal }),
                cmd.cloudFx(vec.addY(ally.position, 1.2), "heart", 4, vec.of(0.35, 0.4, 0.35), 0.04),
                cmd.dust(vec.addY(ally.position, 1.0), [248, 172, 224], 1.0, 6, vec.of(0.4, 0.4, 0.4)),
            );
        }

        return { accepted: true, commands };
    },
});
