import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

/**
 * ソードマン Tier 1 パッシブスキル: タンクシールドアクティベート (swordsman_shield_activate)
 * タンクのシールドを獲得・回復できるようにする防御基幹パッシブ（セット不要 / bindRequired: false）。
 * シールドが 0 から再生成された瞬間に控えめな蒼光パーティクルで視覚フィードバックを返す。
 */
export default defineSkill({
    id: "swordsman_shield_activate",
    onTick(ctx) {
        const currentShield = ctx.caster.shield ?? 0;
        const prevShield = param.num(ctx.state, "prevShield", currentShield);

        // シールドが 0 から回復し始めた瞬間だけ控えめな蒼白ダストを表示
        if (prevShield <= 0 && currentShield > 0) {
            return {
                state: { prevShield: currentShield },
                commands: [
                    cmd.dust(vec.addY(ctx.caster.position, 1.0), [118, 212, 255], 0.95, 6, vec.of(0.45, 0.45, 0.45)),
                ],
            };
        }

        if (Math.abs(prevShield - currentShield) > 0.01) {
            return { state: { prevShield: currentShield } };
        }
        return {};
    },
});
