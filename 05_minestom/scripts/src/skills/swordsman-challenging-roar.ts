import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * ソードマン Tier 1 スキル: チャレンジングロア (swordsman_challenging_roar)
 * 発動中（Lv1: 4秒 〜 Lv5: 8秒）、1 秒ごとに半径 8m・高さ 8m（遮蔽なし）の最大 24 体を挑発し、
 * 脅威値に関係なく自身へターゲットを固定し続けるタンクの中核スキル。
 */
export default defineSkill({
    id: "swordsman_challenging_roar",
    onCast(ctx) {
        const radius = param.num(ctx.params, "radius", 8.0); // 挑発半径 (8m)
        const durationTicks = param.int(ctx.params, "durationTicks", 80); // 持続時間 (Lv1: 80 tick=4秒 〜 Lv5: 160 tick=8秒)
        const tauntIntervalTicks = Math.max(5, param.int(ctx.params, "tauntIntervalTicks", 20)); // 挑発更新間隔 (20 tick=1秒)
        const tauntHoldTicks = param.int(ctx.params, "tauntHoldTicks", 21); // 各挑発の保持時間 (21 tick)

        const feet = ctx.caster.position;
        const pulses = Math.max(1, Math.floor(durationTicks / tauntIntervalTicks));

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.swordsman_challenging_roar.roar", feet, 1.15, 0.95),
                // 初回即時挑発
                cmd.taunt({ origin: feet, radius, durationTicks: tauntHoldTicks }),
                // 蒼鉄・金環の 3D 咆哮威圧波＋大径シェーダー衝撃波リング
                ...vfx.magicCircle({
                    origin: feet,
                    radius: Math.min(radius, 6.0),
                    model: "astralrecord:skill_swordsman_roar_wave",
                    palette: vfx.PALETTE.ASTRAL,
                    durationTicks: 18,
                    heightScale: 2.2,
                    spinDeg: 100,
                    fallbackParticle: "angry_villager",
                }),
                cmd.dust(vec.addY(feet, 1.0), [68, 186, 208], 1.3, 12, vec.of(1.2, 0.6, 1.2)),
                // 持続中の定期挑発タイマー
                ...(pulses > 1
                    ? [
                          cmd.timer("roar_pulse", tauntIntervalTicks, {
                              repeatTicks: tauntIntervalTicks,
                              maxRuns: pulses - 1,
                              state: { radius, tauntHoldTicks },
                          }),
                      ]
                    : []),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "roar_pulse") return {};
        const radius = param.num(ctx.state, "radius", 8.0);
        const tauntHoldTicks = param.int(ctx.state, "tauntHoldTicks", 21);
        const feet = ctx.caster.position;

        const commands: ScriptCommand[] = [
            cmd.taunt({ origin: feet, radius, durationTicks: tauntHoldTicks }),
            cmd.sound("astralrecord:skill.swordsman_challenging_roar.roar", feet, 0.72, 1.05),
            vfx.shaderRing(vec.addY(feet, 0.14), vfx.PALETTE.ASTRAL, 1.8, Math.min(radius * 1.8, 12.0), 9),
            cmd.ringFx(vec.addY(feet, 0.2), Math.min(radius, 6.5), "crit", 16),
        ];
        return { commands };
    },
});
