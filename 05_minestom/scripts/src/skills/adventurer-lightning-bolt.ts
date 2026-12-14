import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

/**
 * 冒険者スキル: ライトニングボルト (adventurer_lightning_bolt)
 * 視線方向へ高速な雷撃を放ち、主対象へ雷属性魔法ダメージ。
 * 命中対象から半径 chainRadius 以内の「感電 (SHOCKED)」中の別対象へ最大 maxChainTargets 体まで連鎖追撃する。
 */
export default defineSkill({
    id: "adventurer_lightning_bolt",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 14.0);
        const damageRatio = param.num(ctx.params, "damageRatio", 1.74);
        const chainRadius = param.num(ctx.params, "chainRadius", 5.0);
        const chainDamageRatio = param.num(ctx.params, "chainDamageRatio", 0.48);
        const maxChainTargets = param.int(ctx.params, "maxChainTargets", 2);
        const speed = param.num(ctx.params, "projectileSpeed", 2.8);
        const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.45);

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_lightning_bolt.cast", ctx.caster.position, 1.0, 1.0),
                cmd.projectile({
                    speed,
                    range,
                    hitRadius,
                    itemModel: "astralrecord:skill_lightning_bolt_orb",
                    modelScale: 1.0,
                    trailParticle: "electric_spark",
                    hitParticle: "electric_spark",
                    onHitTag: "lightning_bolt",
                    state: { damageRatio, chainRadius, chainDamageRatio, maxChainTargets },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        if (ctx.tag !== "lightning_bolt" || ctx.reason !== "entity" || !ctx.target) return {};

        const damageRatio = param.num(ctx.state, "damageRatio", 1.74);
        const chainRadius = param.num(ctx.state, "chainRadius", 5.0);
        const chainDamageRatio = param.num(ctx.state, "chainDamageRatio", 0.48);
        const maxChainTargets = param.int(ctx.state, "maxChainTargets", 2);

        const primary = ctx.target;
        const primaryCenter = vec.addY(primary.position, 1.0);
        const commands: ScriptCommand[] = [
            cmd.damageEntity(primary.id, "MAGIC", damageRatio, {
                element: "LIGHTNING",
                hitParticle: "electric_spark",
                hitDisplayModel: "astralrecord:skill_lightning_bolt_impact",
                hitDisplayScale: 1.35,
                hitDisplayDurationTicks: 6,
                hitSound: "astralrecord:skill.adventurer_lightning_bolt.impact",
            }),
        ];

        // 主対象から水平・上下 chainRadius 以内の感電中 (SHOCKED) モブへ連鎖追撃
        const enemies = ctx.nearbyEnemies ?? [];
        const chainTargets = enemies
            .filter(e => {
                if (e.id === primary.id) return false;
                if (!e.conditions || !e.conditions.includes("SHOCKED")) return false;
                const delta = vec.sub(e.position, primary.position);
                if (Math.abs(delta.y) > chainRadius) return false;
                return Math.hypot(delta.x, delta.z) <= chainRadius;
            })
            .sort((a, b) => vec.distance(a.position, primary.position) - vec.distance(b.position, primary.position)
                || a.id.localeCompare(b.id))
            .slice(0, maxChainTargets);

        for (const chainTarget of chainTargets) {
            const targetCenter = vec.addY(chainTarget.position, 1.0);
            const mid = vec.lerp(primaryCenter, targetCenter, 0.5);
            const dir = vec.toward(primaryCenter, targetCenter);
            commands.push(
                cmd.sound("astralrecord:skill.adventurer_lightning_bolt.chain", targetCenter, 0.9, 1.15),
                cmd.lineFx(primaryCenter, targetCenter, "electric_spark", 0.35),
                cmd.display({
                    kind: "item",
                    itemModel: "astralrecord:skill_lightning_bolt_chain",
                    origin: mid,
                    yaw: vec.yawFromDirection(dir),
                    scale: 1.2,
                    durationTicks: 6,
                }),
                cmd.damageEntity(chainTarget.id, "MAGIC", chainDamageRatio, {
                    element: "LIGHTNING",
                    hitParticle: "electric_spark",
                    hitDisplayModel: "astralrecord:skill_lightning_bolt_impact",
                    hitDisplayScale: 1.1,
                    hitDisplayDurationTicks: 6,
                }),
            );
        }

        return { commands };
    },
});
