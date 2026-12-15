import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * 冒険者スキル: ライトニングボルト (adventurer_lightning_bolt)
 * 高速スピンする雷球を直線発射し、着弾点から周囲の感電 (SHOCKED) 状態の敵へ最大 2 体まで連鎖落雷
 */
export default defineSkill({
    id: "adventurer_lightning_bolt",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 20.0); // 最大射程 (m)
        const speed = param.num(ctx.params, "speed", 2.8); // 弾速 (m/tick、毎秒 56m の超高速雷弾)
        const hitRadius = param.num(ctx.params, "hitRadius", 0.65); // 当たり判定半径 (m)
        const primaryRatio = param.num(ctx.params, "primaryDamageRatio", 1.35); // 直撃ダメージ倍率 (135%)
        const chainRatio = param.num(ctx.params, "chainDamageRatio", 0.75); // 連鎖ダメージ倍率 (75%)
        const chainRadius = param.num(ctx.params, "chainRadius", 5.0); // 感電連鎖の索敵半径 (m)
        const maxChainTargets = param.int(ctx.params, "maxChainTargets", 2); // 最大連鎖数 (体)
        const shockChance = param.num(ctx.params, "shockChance", 30.0); // 直撃時の感電付与確率 (%)
        const shockTicks = param.int(ctx.params, "shockDurationTicks", 100); // 感電持続時間 (100 tick = 5秒)

        const origin = ctx.caster.eyePosition;
        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.adventurer_lightning_bolt.cast", origin, 1.0, 1.1),
                // 発射口に雷色のシェーダーフレア（Java 専用）
                vfx.shaderFlare(origin, vfx.PALETTE.VOLT, 0.7, 1.45, 5, 1),
                cmd.projectile({
                    origin,
                    direction: ctx.caster.direction,
                    speed,
                    range,
                    hitRadius,
                    piercing: false, // 非貫通（直撃 1 体から感電連鎖）
                    itemModel: "astralrecord:skill_lightning_bolt_orb",
                    modelScale: 0.75, // 雷球サイズ
                    modelSpinDegPerTick: 35, // 高速スピン (35°/tick)
                    particleViewers: "all", // Java 版にも電撃の軌跡・着弾パーティクルを併用表示
                    trailParticle: "electric_spark", // 飛翔軌跡パーティクル
                    hitParticle: "electric_spark",
                    onHitTag: "lightning_bolt",
                    state: { primaryRatio, chainRatio, chainRadius, maxChainTargets, shockChance, shockTicks },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        if (ctx.reason !== "entity" || !ctx.target) return {};
        const primaryRatio = param.num(ctx.state, "primaryRatio", 1.35);
        const chainRatio = param.num(ctx.state, "chainRatio", 0.75);
        const chainRadius = param.num(ctx.state, "chainRadius", 5.0);
        const maxChainTargets = param.int(ctx.state, "maxChainTargets", 2);
        const shockChance = param.num(ctx.state, "shockChance", 30.0);
        const shockTicks = param.int(ctx.state, "shockTicks", 100);

        const primary = ctx.target;
        const primaryCenter = vec.addY(primary.position, 0.9);
        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.adventurer_lightning_bolt.impact", ctx.impactPosition, 1.0, 1.05),
            // Java 版: 回転拡大 3D 雷撃＋地面シェーダーリング＋中心フレア / Bedrock 版: 電撃粒子
            ...vfx.burstImpact({
                origin: ctx.impactPosition,
                model: "astralrecord:skill_lightning_bolt_impact",
                palette: vfx.PALETTE.VOLT,
                startScale: 0.65,
                endScale: 1.85,
                durationTicks: 7,
                flareStart: 0.9,
                flareEnd: 2.0,
                shaderKind: 2,
                withGroundRing: true,
                ringEndWidth: 2.5,
                fallbackParticle: "electric_spark",
            }),
            cmd.damageEntity(primary.id, "MAGIC", primaryRatio, { element: "LIGHTNING" }),
            cmd.condition(primary.id, "SHOCKED", shockTicks, { chance: shockChance, attack: "MAGIC" }),
        ];

        // 着弾点中心・LOS 済みの周辺敵から、すでに SHOCKED 状態の敵を近い順に最大 maxChainTargets 体選んで連鎖
        const shockedNeighbors = (ctx.nearbyEnemies ?? [])
            .filter(e => e.id !== primary.id && vec.distance(primary.position, e.position) <= chainRadius && (e.conditions?.includes("SHOCKED") ?? false))
            .sort((a, b) => vec.distance(primary.position, a.position) - vec.distance(primary.position, b.position))
            .slice(0, maxChainTargets);

        if (shockedNeighbors.length > 0 && chainRatio > 0) {
            commands.push(cmd.sound("astralrecord:skill.adventurer_lightning_bolt.chain", primaryCenter, 0.95, 1.2));
            for (const target of shockedNeighbors) {
                const targetCenter = vec.addY(target.position, 0.9);
                // Java 版: 高速ロール連鎖ビーム＋終点スパーク＋フレア / Bedrock 版: 電撃ライン粒子
                commands.push(
                    ...vfx.chainBeam({
                        from: primaryCenter,
                        to: targetCenter,
                        beamModel: "astralrecord:skill_lightning_bolt_chain",
                        impactModel: "astralrecord:skill_lightning_bolt_impact",
                        palette: vfx.PALETTE.VOLT,
                    }),
                    cmd.damageEntity(target.id, "MAGIC", chainRatio, { element: "LIGHTNING" }),
                );
            }
        }
        return { commands };
    },
});
