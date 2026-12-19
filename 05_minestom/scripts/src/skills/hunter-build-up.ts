import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

// 毎秒 (20 tick) の ENG 回復間隔
const REGEN_INTERVAL_TICKS = 20;

/**
 * ハンター Tier 1 スキル: ビルドアップ (hunter_build_up)
 * 狩猟の構えを整え、10秒間の間接攻撃力アップと毎秒の最大 ENG 割合回復を同時に得る自己強化スキル。
 */
export default defineSkill({
    id: "hunter_build_up",
    onCast(ctx) {
        const buffId = param.str(ctx.params, "buffId", "buff:hunter_build_up"); // 間接攻撃バフ ID
        const buffDurationTicks = param.int(ctx.params, "buffDurationTicks", 200); // バフ持続時間 (200 tick = 10秒)
        const energyRecoveryRatio = param.num(ctx.params, "energyRecoveryRatio", 0.01); // 毎秒の最大 ENG 回復割合 (Lv1: 1% 〜 Lv5: 5%)
        const rangedAttackIncreaseRatio = param.num(ctx.params, "rangedAttackIncreaseRatio", 0.11); // 間接攻撃力上昇率 (Lv1: +11% 〜 Lv5: +15%)

        const feet = ctx.caster.position;
        const regenRuns = Math.max(1, Math.floor(buffDurationTicks / REGEN_INTERVAL_TICKS));

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.hunter_build_up.activate", feet, 1.0, 1.0),
                // 間接攻撃力バフ付与（SCALAR 加算）
                cmd.buffSelf(buffId, buffDurationTicks, [
                    { status: "RANGED_ATTACK", operation: "SCALAR", value: rangedAttackIncreaseRatio },
                ]),
                // 黄金・翡翠の狩猟紋章 3D 立体魔法陣＋琥珀シェーダーリング
                ...vfx.magicCircle({
                    origin: feet,
                    radius: 2.1,
                    model: "astralrecord:skill_hunter_build_up_crest",
                    palette: vfx.PALETTE.AMBER,
                    durationTicks: 22,
                    heightScale: 1.8,
                    spinDeg: 135,
                    fallbackParticle: "end_rod",
                }),
                // 身体を包む上昇螺旋パーティクル（全クライアント共通）
                cmd.helix(feet, 1.1, 2.1, "end_rod", 2, 18),
                cmd.dust(vec.addY(feet, 1.0), [250, 212, 84], 1.15, 10, vec.of(0.55, 0.55, 0.55)),
                // 1 秒ごとに最大 ENG の energyRecoveryRatio を回復するタイマー
                cmd.timer("energy_regen", REGEN_INTERVAL_TICKS, {
                    repeatTicks: REGEN_INTERVAL_TICKS,
                    maxRuns: regenRuns,
                    state: { energyRecoveryRatio },
                }),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "energy_regen") return {};
        const ratio = param.num(ctx.state, "energyRecoveryRatio", 0.01);
        if (ratio <= 0) return {};

        const pos = vec.addY(ctx.caster.position, 0.9);
        return {
            commands: [
                // 回復阻害中は自然回復を抑止する契約を維持
                cmd.resource("ENERGY", { ratio, respectHealingBlocked: true }),
                // 毎秒の ENG 充填を示す控えめな黄金ダスト
                cmd.dust(pos, [248, 215, 92], 0.9, 5, vec.of(0.45, 0.35, 0.45)),
            ],
        };
    },
});
