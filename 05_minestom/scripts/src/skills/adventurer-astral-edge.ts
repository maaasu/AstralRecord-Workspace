import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

const SWEEP_HALF_ANGLE_DEG = 65;
const THRUST_DELAY_TICKS = 5;

/**
 * 冒険者スキル: アストラルエッジ (adventurer_astral_edge)
 * 1段目: 前方扇形の薙ぎ払い（SkillTargeting.arc で視線遮蔽・当たり判定を厳密判定、最大 maxTargets 体）
 * 2段目: 実際に命中した対象のみへ追撃突き刺し（各命中で最大 ENG の energyRecoveryRatio を回復）
 */
export default defineSkill({
    id: "adventurer_astral_edge",
    onCast(ctx) {
        const reach = param.num(ctx.params, "reach", 5.5);
        const maxTargets = param.int(ctx.params, "maxTargets", 5);
        const sweepRatio = param.numAt(ctx.params, "damageRatios", 0, 1.2);
        const thrustRatio = param.numAt(ctx.params, "damageRatios", 1, 0.6);
        const energyRecoveryRatio = param.num(ctx.params, "energyRecoveryRatio", 0.05);

        const origin = vec.addY(ctx.caster.position, 1.0);
        const forward = ctx.caster.direction;
        const yaw = vec.yawFromDirection(forward);
        const sweepCenter = vec.forwardFrom(origin, forward, Math.min(2.4, reach * 0.5), true);

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_astral_edge.sweep", origin, 1.0, 1.0),
                cmd.display({
                    kind: "item",
                    itemModel: "astralrecord:skill_astral_edge_slash",
                    origin: sweepCenter,
                    yaw,
                    scale: 1.8,
                    endScale: 2.3,
                    durationTicks: 6,
                    interpolationTicks: 5,
                }),
                cmd.display({
                    kind: "item",
                    itemModel: "astralrecord:skill_astral_edge_slash_trail",
                    origin: sweepCenter,
                    yaw,
                    scale: 2.0,
                    durationTicks: 7,
                }),
                cmd.arcFx(origin, forward, reach * 0.75, -SWEEP_HALF_ANGLE_DEG, SWEEP_HALF_ANGLE_DEG, "end_rod", 16),
                cmd.damageArc(origin, forward, reach, -SWEEP_HALF_ANGLE_DEG, SWEEP_HALF_ANGLE_DEG, "MELEE", sweepRatio, {
                    element: "NONE",
                    maxTargets,
                    requireLineOfSight: true,
                    recoverOnHit: energyRecoveryRatio > 0 ? { resource: "ENERGY", ratio: energyRecoveryRatio } : undefined,
                    hitParticle: "crit",
                    hitDisplayModel: "astralrecord:skill_astral_edge_impact",
                    hitDisplayScale: 1.3,
                    hitDisplayDurationTicks: 6,
                    hitSound: "astralrecord:skill.adventurer_astral_edge.hit",
                    onHitTimer:
                        thrustRatio > 0
                            ? {
                                  timerId: "thrust",
                                  delayTicks: THRUST_DELAY_TICKS,
                                  state: { thrustRatio, energyRecoveryRatio },
                              }
                            : undefined,
                }),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "thrust") return {};
        const rawIds = ctx.state.hitTargetIds;
        if (!Array.isArray(rawIds) || rawIds.length === 0) return {};
        const targetIds = rawIds.filter((v): v is string => typeof v === "string");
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
                const aimDir = vec.toward(eye, snap.eyePosition);
                commands.push(
                    cmd.display({
                        kind: "item",
                        itemModel: "astralrecord:skill_astral_edge_thrust",
                        origin: vec.forwardFrom(eye, aimDir, 1.2),
                        end: vec.addY(snap.position, 1.0),
                        yaw: vec.yawFromDirection(aimDir),
                        scale: 1.5,
                        durationTicks: 6,
                        interpolationTicks: 4,
                    }),
                    cmd.lineFx(eye, vec.addY(snap.position, 1.0), "end_rod", 0.45),
                );
            }
            commands.push(
                cmd.damageEntity(id, "MELEE", thrustRatio, {
                    element: "NONE",
                    requireLineOfSight: true,
                    recoverOnHit: energyRecoveryRatio > 0 ? { resource: "ENERGY", ratio: energyRecoveryRatio } : undefined,
                    hitParticle: "enchanted_hit",
                    hitDisplayModel: "astralrecord:skill_astral_edge_impact",
                    hitDisplayScale: 1.4,
                    hitDisplayDurationTicks: 6,
                    hitSound: "astralrecord:skill.adventurer_astral_edge.hit",
                }),
            );
        }

        return { commands };
    },
});
