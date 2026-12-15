import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

// 薙ぎ払いの左右半角（65° = 合計 130° の前方扇形。近接武器の標準的な薙ぎ範囲）
const SWEEP_HALF_ANGLE_DEG = 65;
// 1段目命中から 2段目突き刺しまでの遅延（5 tick = 0.25秒。斬り抜き余韻の直後に突きが入るテンポ）
const THRUST_DELAY_TICKS = 5;

/**
 * 冒険者スキル: アストラルエッジ (adventurer_astral_edge)
 * 1段目: 斜め二層の星光薙ぎ払い＋足元シェーダー波紋リング（命中時に最大 ENG を回復）
 * 2段目: 1段目が実際に命中した敵のみへ 0.25秒後に星光ランス突き追撃
 */
export default defineSkill({
    id: "adventurer_astral_edge",
    onCast(ctx) {
        // YAML の params から数値を取得（右端の数値は YAML 未指定時の安全フォールバック）
        const reach = param.num(ctx.params, "reach", 5.5); // 攻撃射程 (m)
        const maxTargets = param.int(ctx.params, "maxTargets", 5); // 同時命中上限 (体)
        const sweepRatio = param.numAt(ctx.params, "damageRatios", 0, 1.2); // 1段目ダメージ倍率 (120%)
        const thrustRatio = param.numAt(ctx.params, "damageRatios", 1, 0.6); // 2段目ダメージ倍率 (60%)
        const energyRecoveryRatio = param.num(ctx.params, "energyRecoveryRatio", 0.05); // 命中ごとの ENG 回復割合 (5%)

        const eye = ctx.caster.eyePosition;
        const origin = vec.addY(ctx.caster.position, 1.0); // 胴体高さ (足元 +1.0m) を判定基準にする
        const forward = ctx.caster.direction;

        return {
            accepted: true,
            commands: [
                // 発動効果音（リソースパック sounds.json 定義）
                cmd.sound("astralrecord:skill.adventurer_astral_edge.sweep", origin, 1.0, 1.0),
                // Java 版: 斜めロール二層スイング斬撃＋水平シェーダー波紋リング / Bedrock 版: 弧パーティクル
                ...vfx.slashSweep({
                    eye,
                    forward,
                    reach,
                    slashModel: "astralrecord:skill_astral_edge_slash",
                    trailModel: "astralrecord:skill_astral_edge_slash_trail",
                    palette: vfx.PALETTE.ASTRAL,
                    fallbackHalfAngleDeg: SWEEP_HALF_ANGLE_DEG,
                }),
                // 前方扇形の近接ダメージ判定（壁越し遮蔽あり）
                cmd.damageArc(origin, forward, reach, -SWEEP_HALF_ANGLE_DEG, SWEEP_HALF_ANGLE_DEG, "MELEE", sweepRatio, {
                    element: "NONE", // 無属性
                    maxTargets,
                    requireLineOfSight: true, // 壁越しヒットを防ぐ
                    recoverOnHit: energyRecoveryRatio > 0 ? { resource: "ENERGY", ratio: energyRecoveryRatio } : undefined,
                    hitParticle: "crit", // 命中時の控えめな火花パーティクル
                    hitDisplayModel: "astralrecord:skill_astral_edge_impact",
                    hitDisplayScale: 1.4,
                    hitDisplayDurationTicks: 6,
                    hitSound: "astralrecord:skill.adventurer_astral_edge.hit",
                    // 1体以上へ実際に命中した時だけ 2段目タイマーを予約（hitTargetIds が自動付与される）
                    onHitTimer:
                        thrustRatio > 0
                            ? { timerId: "thrust", delayTicks: THRUST_DELAY_TICKS, state: { thrustRatio, energyRecoveryRatio } }
                            : undefined,
                }),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "thrust") return {};
        const targetIds = Array.isArray(ctx.state.hitTargetIds)
            ? ctx.state.hitTargetIds.filter((v): v is string => typeof v === "string")
            : [];
        if (targetIds.length === 0) return {};

        const thrustRatio = param.num(ctx.state, "thrustRatio", 0.6);
        const energyRecoveryRatio = param.num(ctx.state, "energyRecoveryRatio", 0.05);
        const eye = ctx.caster.eyePosition;
        const enemyMap = new Map(ctx.nearbyEnemies.map(e => [e.id, e]));

        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.adventurer_astral_edge.thrust", eye, 1.0, 1.05),
        ];
        for (const id of targetIds) {
            const snap = enemyMap.get(id);
            if (snap) {
                // 目線から対象中心まで伸長・高速ロールする 3D 星光ランス＋着弾星芒スパーク＋直交シェーダー衝撃波
                commands.push(
                    ...vfx.thrustLance({
                        from: eye,
                        to: vec.addY(snap.position, 1.0),
                        lanceModel: "astralrecord:skill_astral_edge_thrust",
                        impactModel: "astralrecord:skill_astral_edge_impact",
                        palette: vfx.PALETTE.ASTRAL,
                    }),
                );
            }
            commands.push(
                cmd.damageEntity(id, "MELEE", thrustRatio, {
                    element: "NONE",
                    requireLineOfSight: true,
                    recoverOnHit: energyRecoveryRatio > 0 ? { resource: "ENERGY", ratio: energyRecoveryRatio } : undefined,
                    hitSound: "astralrecord:skill.adventurer_astral_edge.hit",
                }),
            );
        }
        return { commands };
    },
});
