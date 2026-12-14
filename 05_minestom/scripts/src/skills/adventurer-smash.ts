import { defineSkill } from "@astralrecord/api";
import type { EntitySnapshot, ScriptCommand, Vec3 } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

function selectPrimaryTarget(
    eye: Vec3,
    direction: Vec3,
    enemies: readonly EntitySnapshot[],
    radius: number,
): EntitySnapshot | undefined {
    const inRange = enemies.filter(e => (e.distance ?? 99) <= radius && e.visible !== false);
    if (inRange.length === 0) return undefined;
    const dir = vec.normalize(direction);

    // 視線ラインと当たり判定が交差する（レイ距離 <= 1.2m）対象を優先
    let bestRayTarget: EntitySnapshot | undefined;
    let bestRayDist = Number.POSITIVE_INFINITY;
    for (const enemy of inRange) {
        const center = vec.addY(enemy.position, 0.9);
        const toEnemy = vec.sub(center, eye);
        const along = toEnemy.x * dir.x + toEnemy.y * dir.y + toEnemy.z * dir.z;
        if (along <= 0 || along > radius + 1.0) continue;
        const proj = vec.add(eye, vec.mul(dir, along));
        const perp = vec.distance(center, proj);
        if (perp <= 1.2 && along < bestRayDist) {
            bestRayDist = along;
            bestRayTarget = enemy;
        }
    }
    if (bestRayTarget) return bestRayTarget;

    // 該当しなければ範囲内で最も近い対象
    return [...inRange].sort((a, b) => (a.distance ?? 99) - (b.distance ?? 99) || a.id.localeCompare(b.id))[0];
}

/**
 * 冒険者スキル: スマッシュ (adventurer_smash)
 * primaryRadius 内の視線上／最寄りの主対象 1 体の足元（または前方地面）を着地点に固定し、
 * impactDelayTicks 後に主対象への直撃と着地点からの衝撃波（主対象除く最大 maxSecondaryTargets 体）を発生させる。
 */
export default defineSkill({
    id: "adventurer_smash",
    onCast(ctx) {
        const primaryRadius = param.num(ctx.params, "primaryRadius", 6.0);
        const impactRadius = param.num(ctx.params, "impactRadius", 3.0);
        const damageRatio = param.num(ctx.params, "damageRatio", 3.6);
        const secondaryRatio = param.num(ctx.params, "secondaryRatio", 0.576);
        const secondaryKnockback = param.num(ctx.params, "secondaryKnockback", 1.0);
        const impactDelayTicks = Math.max(1, param.int(ctx.params, "impactDelayTicks", 8));
        const maxSecondaryTargets = param.int(ctx.params, "maxSecondaryTargets", 8);

        const primary = selectPrimaryTarget(ctx.caster.eyePosition, ctx.caster.direction, ctx.nearbyEnemies, primaryRadius);
        const impactOrigin = primary
            ? primary.position
            : vec.forwardFrom(ctx.caster.position, ctx.caster.direction, Math.min(2.5, primaryRadius * 0.45), true);
        const aimDir = vec.toward(ctx.caster.position, impactOrigin, true);
        const yaw = vec.yawFromDirection(aimDir);

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_smash.swing", ctx.caster.position, 1.0, 1.0),
                cmd.display({
                    kind: "item",
                    itemModel: "astralrecord:skill_smash_arc",
                    origin: vec.addY(vec.forwardFrom(ctx.caster.position, aimDir, 1.5, true), 1.2),
                    yaw,
                    scale: 1.8,
                    durationTicks: impactDelayTicks + 2,
                }),
                cmd.telegraph({
                    shape: "circle",
                    origin: impactOrigin,
                    radius: impactRadius,
                    durationTicks: impactDelayTicks,
                    particle: "crit",
                }),
                cmd.timer("smash_impact", impactDelayTicks, {
                    state: {
                        primaryId: primary?.id ?? "",
                        impactOrigin,
                        impactRadius,
                        damageRatio,
                        secondaryRatio,
                        secondaryKnockback,
                        maxSecondaryTargets,
                    },
                }),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "smash_impact") return {};
        const primaryId = param.str(ctx.state, "primaryId", "");
        const impactRadius = param.num(ctx.state, "impactRadius", 3.0);
        const damageRatio = param.num(ctx.state, "damageRatio", 3.6);
        const secondaryRatio = param.num(ctx.state, "secondaryRatio", 0.576);
        const secondaryKnockback = param.num(ctx.state, "secondaryKnockback", 1.0);
        const maxSecondaryTargets = param.int(ctx.state, "maxSecondaryTargets", 8);

        // 着地点は発動時のテレグラフ座標に固定する
        const impactOrigin = (ctx.state.impactOrigin as Vec3 | undefined) ?? ctx.caster.position;
        const losOrigin = vec.addY(impactOrigin, 0.35);

        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.adventurer_smash.impact", impactOrigin, 1.0, 0.95),
            cmd.display({
                kind: "item",
                itemModel: "astralrecord:skill_smash_shockwave",
                origin: vec.addY(impactOrigin, 0.2),
                scale: impactRadius * 0.45,
                endScale: impactRadius * 0.95,
                durationTicks: 8,
                interpolationTicks: 6,
            }),
            cmd.ringFx(vec.addY(impactOrigin, 0.15), impactRadius, "cloud", 28),
            cmd.cloudFx(vec.addY(impactOrigin, 0.4), "crit", 18, vec.of(0.7, 0.3, 0.7), 0.12),
        ];

        if (primaryId) {
            commands.push(
                cmd.damageEntity(primaryId, "MELEE", damageRatio, {
                    element: "NONE",
                    requireLineOfSight: true,
                    losOrigin,
                    hitParticle: "explosion",
                }),
            );
        }

        if (secondaryRatio > 0 && maxSecondaryTargets > 0) {
            commands.push(
                cmd.damageArea({
                    shape: "radius",
                    origin: losOrigin,
                    radius: impactRadius,
                    height: impactRadius,
                    maxTargets: maxSecondaryTargets,
                    excludeTargetIds: primaryId ? [primaryId] : [],
                    requireLineOfSight: true,
                    attack: "MELEE",
                    element: "NONE",
                    ratio: secondaryRatio,
                    knockback: secondaryKnockback,
                    hitParticle: "crit",
                }),
            );
        }

        return { commands };
    },
});
