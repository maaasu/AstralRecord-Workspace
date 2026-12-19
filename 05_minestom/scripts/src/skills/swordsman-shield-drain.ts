import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, quat, vec, vfx } from "@astralrecord/kit";

/**
 * ソードマン Tier 1 スキル: シールドドレイン (swordsman_shield_drain)
 * 前方 8m・扇形 110° の最大 8 体へ広角の近接斬撃（97.5%）を放つ。
 * 敵シールドを通常の 3.0 倍削り、削ったシールド量の 50% を自身のシールドへ吸収する。
 */
export default defineSkill({
    id: "swordsman_shield_drain",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 8.0); // 攻撃射程 (8m)
        const targetAngle = param.num(ctx.params, "targetAngle", 110.0); // 広角扇形角度 (110° = 左右 ±55°)
        const maxTargets = param.int(ctx.params, "maxTargets", 8); // 同時命中上限 (8体)
        const damageRatio = param.num(ctx.params, "damageRatio", 0.975); // 近接ダメージ倍率 (97.5%)
        const shieldBreakMultiplier = param.num(ctx.params, "shieldBreakMultiplier", 3.0); // 敵シールド破壊倍率 (3.0倍)
        const shieldAbsorbRatio = param.num(ctx.params, "shieldAbsorbRatio", 0.5); // 削ったシールドの自己吸収率 (50%)

        const eye = ctx.caster.eyePosition;
        const origin = vec.addY(ctx.caster.position, 1.0);
        const forward = ctx.caster.direction;
        const halfAngle = targetAngle * 0.5;
        const yaw = vec.yawFromDirection(forward);

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.swordsman_shield_drain.slash", origin, 1.05, 1.0),
                // Java 版: 蒼碧の広角 3D 吸収斬撃弧＋水平シェーダーリング
                {
                    type: "spawnDisplay",
                    kind: "item",
                    itemModel: "astralrecord:skill_swordsman_shield_drain_arc",
                    origin: eye,
                    yaw,
                    scale: vec.of(range * 0.72, range * 0.4, range * 0.72),
                    leftRotation: quat.mul(quat.axisZ(-12), quat.axisY(52)),
                    durationTicks: 9,
                    viewers: "java",
                    keyframes: [
                        {
                            atTick: 1,
                            durationTicks: 4,
                            leftRotation: quat.mul(quat.axisZ(-12), quat.axisY(-48)),
                            scale: vec.of(range * 0.88, range * 0.34, range * 0.88),
                        },
                        {
                            atTick: 5,
                            durationTicks: 4,
                            leftRotation: quat.mul(quat.axisZ(-12), quat.axisY(-64)),
                            scale: vec.of(range * 0.95, 0.04, range * 0.95),
                        },
                    ],
                },
                vfx.shaderRing(vec.forwardFrom(ctx.caster.position, forward, range * 0.32, true), vfx.PALETTE.ASTRAL, 1.4, range * 0.95, 8),
                // 全版共通: 蒼光の弧パーティクル
                cmd.arcFx(vec.addY(ctx.caster.position, 0.95), forward, range * 0.72, -halfAngle, halfAngle, "end_rod", 14),
                // 広角近接ダメージ＋3倍シールド破壊＋削った量の 50% を自己シールド吸収
                cmd.damageArc(origin, forward, range, -halfAngle, halfAngle, "MELEE", damageRatio, {
                    element: "NONE",
                    maxTargets,
                    requireLineOfSight: true,
                    shieldDamageMultiplier: shieldBreakMultiplier,
                    shieldAbsorbRatio,
                    hitParticle: "electric_spark",
                    // 1 体以上へ命中したら敵から術者へ蒼光が吸い込まれる吸収演出を再生
                    onHitTimer: { timerId: "siphon_vfx", delayTicks: 2 },
                }),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "siphon_vfx") return {};
        const hitIds = Array.isArray(ctx.state.hitTargetIds)
            ? ctx.state.hitTargetIds.filter((v): v is string => typeof v === "string")
            : [];
        if (hitIds.length === 0) return {};

        const casterCenter = vec.addY(ctx.caster.position, 1.0);
        const enemyMap = new Map(ctx.nearbyEnemies.map(e => [e.id, e]));
        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.swordsman_shield_drain.absorb", casterCenter, 0.95, 1.08),
            vfx.shaderRing(vec.addY(ctx.caster.position, 0.2), vfx.PALETTE.ASTRAL, 2.2, 0.65, 7),
            cmd.dust(casterCenter, [82, 224, 245], 1.15, 8, vec.of(0.5, 0.5, 0.5)),
        ];

        // 命中した敵（最大 4 体まで）から術者へ向かう蒼光の 3D 吸収光条を表示
        let drawn = 0;
        for (const id of hitIds) {
            if (drawn >= 4) break;
            const snap = enemyMap.get(id);
            if (!snap) continue;
            drawn++;
            const from = vec.addY(snap.position, 1.0);
            const dist = vec.distance(from, casterCenter);
            if (dist < 0.3) continue;
            const dir = vec.toward(from, casterCenter);
            const yaw = vec.yawFromDirection(dir);
            commands.push(
                {
                    type: "spawnDisplay",
                    kind: "item",
                    itemModel: "astralrecord:skill_swordsman_shield_drain_siphon",
                    origin: from,
                    yaw,
                    scale: vec.of(0.45, 0.45, dist),
                    leftRotation: quat.axisZ(0),
                    durationTicks: 6,
                    viewers: "java",
                    keyframes: [
                        { atTick: 1, durationTicks: 3, leftRotation: quat.axisZ(90), scale: vec.of(0.55, 0.55, dist) },
                        { atTick: 4, durationTicks: 2, leftRotation: quat.axisZ(160), scale: vec.of(0.08, 0.08, dist) },
                    ],
                },
                cmd.lineFx(from, casterCenter, "end_rod", 0.65),
            );
        }

        return { commands };
    },
});
