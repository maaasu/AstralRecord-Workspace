import { defineSkill } from "@astralrecord/api";
import type { EntitySnapshot, ScriptCommand, Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

// 振りかぶりテレグラフから着弾確定までの遅延（4 tick = 0.2秒。重打撃の溜め演出）
const IMPACT_DELAY_TICKS = 4;

/** 視線が通り射程内にいる敵から、エイム視線に最も近い主対象 1 体を選ぶ */
function pickPrimaryTarget(eye: Vec3, forward: Vec3, origin: Vec3, radius: number, enemies: readonly EntitySnapshot[]) {
    const dir = vec.normalize(forward);
    let best: EntitySnapshot | undefined;
    let bestScore = Number.POSITIVE_INFINITY;
    for (const enemy of enemies) {
        if (enemy.visible === false) continue; // 壁裏の敵は主対象に選ばない
        const dist = vec.distance(origin, enemy.position);
        if (dist > radius) continue;
        const rel = vec.sub(vec.addY(enemy.position, 0.9), eye);
        const along = rel.x * dir.x + rel.y * dir.y + rel.z * dir.z;
        const perp = vec.length(vec.sub(rel, vec.mul(dir, Math.max(0, along))));
        // 視線方向（前方）かつエイム線に近い敵ほど優先するスコア
        const score = (along >= 0 && perp <= 1.2 ? 0 : 100) + dist;
        if (score < bestScore) {
            bestScore = score;
            best = enemy;
        }
    }
    return best;
}

/**
 * 冒険者スキル: スマッシュ (adventurer_smash)
 * 振り下ろし弧＋着弾点への重打撃（主対象 1 体へ高倍率＋周囲へ衝撃波ダメージ）
 */
export default defineSkill({
    id: "adventurer_smash",
    onCast(ctx) {
        const primaryRadius = param.num(ctx.params, "primaryRadius", 3.5); // 主対象の索敵半径 (m)
        const impactRadius = param.num(ctx.params, "impactRadius", 2.5); // 周囲衝撃波の半径 (m)
        const primaryRatio = param.num(ctx.params, "primaryDamageRatio", 2.0); // 主対象ダメージ倍率 (200%)
        const areaRatio = param.num(ctx.params, "areaDamageRatio", 0.5); // 周囲衝撃波ダメージ倍率 (50%)
        const maxAreaTargets = param.int(ctx.params, "maxAreaTargets", 4); // 周囲衝撃波の最大命中数 (体)
        const energyRecoveryRatio = param.num(ctx.params, "energyRecoveryRatio", 0.05); // 主対象命中時の ENG 回復割合 (5%)

        const origin = ctx.caster.position;
        const forward = ctx.caster.direction;
        const primary = pickPrimaryTarget(ctx.caster.eyePosition, forward, origin, primaryRadius, ctx.nearbyEnemies);
        // 主対象がいればその足元、いなければ前方 2.2m に着弾点を固定（テレグラフと着弾座標を一致させる）
        const impactOrigin = primary ? primary.position : vec.forwardFrom(origin, forward, Math.min(2.2, primaryRadius * 0.7), true);

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_smash.swing", origin, 1.0, 0.95),
                // 振り下ろし縦弧 3D アニメーション（Java 専用）
                vfx.smashArc(ctx.caster.eyePosition, forward, "astralrecord:skill_smash_arc", 2.6),
                // 着弾点の予告リング（0.2秒間、琥珀色）
                cmd.telegraph({ shape: "circle", origin: impactOrigin, radius: impactRadius, durationTicks: IMPACT_DELAY_TICKS, rgb: [255, 190, 90] }),
                cmd.timer("impact", IMPACT_DELAY_TICKS, {
                    state: {
                        primaryId: primary?.id ?? "",
                        impactOrigin,
                        impactRadius,
                        primaryRatio,
                        areaRatio,
                        maxAreaTargets,
                        energyRecoveryRatio,
                    },
                }),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "impact") return {};
        const primaryId = param.str(ctx.state, "primaryId", "");
        const impactOrigin = (ctx.state.impactOrigin as Vec3 | undefined) ?? ctx.caster.position;
        const impactRadius = param.num(ctx.state, "impactRadius", 2.5);
        const primaryRatio = param.num(ctx.state, "primaryDamageRatio", param.num(ctx.state, "primaryRatio", 2.0));
        const areaRatio = param.num(ctx.state, "areaDamageRatio", param.num(ctx.state, "areaRatio", 0.5));
        const maxAreaTargets = param.int(ctx.state, "maxAreaTargets", 4);
        const energyRecoveryRatio = param.num(ctx.state, "energyRecoveryRatio", 0.05);

        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.adventurer_smash.impact", impactOrigin, 1.0, 0.9),
            // Java 版: 回転拡大 3D 衝撃波＋琥珀色シェーダーリング / Bedrock 版: 地面リング粒子
            ...vfx.groundShockwave({ origin: impactOrigin, radius: impactRadius, model: "astralrecord:skill_smash_shockwave", palette: vfx.PALETTE.AMBER }),
        ];

        // 主対象への高倍率単体打撃（視線遮蔽・命中時 ENG 回復・軽いノックバック）
        if (primaryId) {
            commands.push(
                cmd.damageEntity(primaryId, "MELEE", primaryRatio, {
                    element: "NONE",
                    requireLineOfSight: true,
                    losOrigin: vec.addY(impactOrigin, 1.0),
                    knockback: 0.35, // 重打撃の押し出し量
                    recoverOnHit: energyRecoveryRatio > 0 ? { resource: "ENERGY", ratio: energyRecoveryRatio } : undefined,
                }),
            );
        }

        // 周囲への衝撃波ダメージ（主対象は excludeTargetIds で二重ヒット防止）
        if (areaRatio > 0 && maxAreaTargets > 0) {
            commands.push(
                cmd.damageArea({
                    shape: "radius",
                    origin: impactOrigin,
                    radius: impactRadius,
                    height: impactRadius, // 上下方向も半径と同等に判定
                    maxTargets: maxAreaTargets,
                    excludeTargetIds: primaryId ? [primaryId] : undefined,
                    requireLineOfSight: true,
                    attack: "MELEE",
                    element: "NONE",
                    ratio: areaRatio,
                    knockback: 0.25,
                }),
            );
        }
        return { commands };
    },
});
