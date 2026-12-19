import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, quat, vec, vfx } from "@astralrecord/kit";

// 渦状雷弾の更新間隔（5 tick = 0.25秒ごとに螺旋座標を進めて接触判定）
const VORTEX_STEP_TICKS = 5;
// 同一対象への再命中インターバル（10 tick = 0.5秒）
const REHIT_COOLDOWN_TICKS = 10;

/**
 * メイジ Tier 1 スキル: スパーキング (mage_sparking)
 * 射程 32m の起点雷弾を放ち、敵またはブロック着弾地点から水平 360° へ渦状雷弾（Lv1: 5個 〜 Lv5: 13個）を
 * 2.5 秒間展開する。触れた敵へ雷属性魔法ダメージ（120%）＋ 25% で 5 秒間感電を付与（同一対象は 0.5 秒間隔で再命中）。
 */
export default defineSkill({
    id: "mage_sparking",
    onCast(ctx) {
        const damageRatio = param.num(ctx.params, "damageRatio", 1.2); // 魔法雷属性ダメージ倍率 (120%)
        const projectileCount = param.int(ctx.params, "projectileCount", 5); // 渦状雷弾数 (Lv1: 5 〜 Lv5: 13)
        const range = param.num(ctx.params, "range", 32.0); // 起点雷弾の最大射程 (32m)
        const speed = param.num(ctx.params, "projectileSpeed", 2.45); // 起点雷弾の弾速 (m/tick)
        const spiralRadiusGrowth = param.num(ctx.params, "spiralRadiusGrowth", 0.14); // 1 tick あたりの螺旋半径拡大速度
        const spiralDegreesPerTick = param.num(ctx.params, "spiralDegreesPerTick", 3.0); // 1 tick あたりの回転角速度 (°)
        const hitRadius = param.num(ctx.params, "projectileHitRadius", 1.6); // 渦雷弾の接触判定半径 (m)
        const durationTicks = param.int(ctx.params, "durationTicks", 50); // 渦の展開持続時間 (50 tick = 2.5秒)
        const shockChance = param.num(ctx.params, "shockChance", 25.0); // 感電付与確率 (25%)
        const shockDurationTicks = param.int(ctx.params, "shockDurationTicks", 100); // 感電持続時間 (100 tick = 5秒)

        const origin = ctx.caster.eyePosition;
        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.mage_sparking.cast", origin, 1.0, 1.0),
                vfx.shaderFlare(origin, vfx.PALETTE.VOLT, 0.7, 1.75, 5, 2),
                // 高速の起点雷弾（敵またはブロック着弾で渦状雷弾を展開）
                cmd.projectile({
                    origin,
                    direction: ctx.caster.direction,
                    speed,
                    range,
                    hitRadius: 0.55,
                    piercing: false,
                    itemModel: "astralrecord:skill_mage_sparking_orb",
                    modelScale: 0.72,
                    modelSpinDegPerTick: 32,
                    particleViewers: "all",
                    trailParticle: "electric_spark",
                    hitParticle: "electric_spark",
                    onHitTag: "sparking_seed",
                    state: {
                        damageRatio,
                        projectileCount,
                        spiralRadiusGrowth,
                        spiralDegreesPerTick,
                        hitRadius,
                        durationTicks,
                        shockChance,
                        shockDurationTicks,
                    },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        if (ctx.tag !== "sparking_seed" || ctx.reason === "range") return {};

        const center =
            ctx.reason === "block"
                ? vec.sub(ctx.impactPosition, vec.mul(vec.normalize(ctx.direction), 0.25))
                : ctx.impactPosition;
        const durationTicks = param.int(ctx.state, "durationTicks", 50);
        const spiralRadiusGrowth = param.num(ctx.state, "spiralRadiusGrowth", 0.14);
        const hitRadius = param.num(ctx.state, "hitRadius", 1.6);
        const maxZoneRadius = Math.min(24.0, 0.75 + spiralRadiusGrowth * durationTicks + hitRadius + 0.5);
        const castNonce = Math.round((center.x * 31 + center.z * 17) * 10) & 0xffff;

        return {
            commands: [
                cmd.sound("astralrecord:skill.mage_sparking.burst", center, 1.1, 1.0),
                vfx.shaderRing(vec.addY(center, 0.15), vfx.PALETTE.VOLT, 0.9, 4.2, 8),
                vfx.shaderFlare(center, vfx.PALETTE.VOLT, 0.9, 2.3, 6, 2),
                // 着弾地点中心のゾーンで 32m 先の着弾でも正確に敵を検知する
                cmd.zone({
                    zoneId: `sparking_vortex_${castNonce}`,
                    shape: "circle",
                    origin: vec.addY(center, 0.55),
                    radius: maxZoneRadius,
                    durationTicks,
                    tickIntervalTicks: VORTEX_STEP_TICKS,
                    state: {
                        ...ctx.state,
                        cdTag: `sparking_hit_${castNonce}`,
                    },
                }),
            ],
        };
    },
    onZoneTick(ctx) {
        if (!ctx.zoneId.startsWith("sparking_vortex_")) return {};

        const center = ctx.origin;
        const damageRatio = param.num(ctx.state, "damageRatio", 1.2);
        const projectileCount = Math.max(3, param.int(ctx.state, "projectileCount", 5));
        const spiralRadiusGrowth = param.num(ctx.state, "spiralRadiusGrowth", 0.14);
        const spiralDegreesPerTick = param.num(ctx.state, "spiralDegreesPerTick", 3.0);
        const hitRadius = param.num(ctx.state, "hitRadius", 1.6);
        const shockChance = param.num(ctx.state, "shockChance", 25.0);
        const shockDurationTicks = param.int(ctx.state, "shockDurationTicks", 100);
        const cdTag = param.str(ctx.state, "cdTag", "sparking_hit");

        const age = ctx.tickIndex * VORTEX_STEP_TICKS;
        const nextAge = (ctx.tickIndex + 1) * VORTEX_STEP_TICKS;
        const radius = 0.75 + spiralRadiusGrowth * age;
        const nextRadius = 0.75 + spiralRadiusGrowth * nextAge;
        const angleOffset = spiralDegreesPerTick * age;
        const nextAngleOffset = spiralDegreesPerTick * nextAge;

        const orbPositions = vec.ringPoints(center, radius, projectileCount, angleOffset);
        const nextOrbPositions = vec.ringPoints(center, nextRadius, projectileCount, nextAngleOffset);

        const commands: ScriptCommand[] = [];
        // 各渦雷球の 3D モデルを次の螺旋位置へ滑らかに移動補間
        for (let i = 0; i < orbPositions.length; i++) {
            const p = orbPositions[i];
            const np = nextOrbPositions[i];
            commands.push({
                type: "spawnDisplay",
                kind: "item",
                itemModel: "astralrecord:skill_mage_sparking_orb",
                origin: p,
                scale: 0.62,
                leftRotation: quat.axisY((age * 12 + i * 45) % 360),
                durationTicks: VORTEX_STEP_TICKS + 1,
                viewers: "java",
                keyframes: [
                    {
                        atTick: 1,
                        durationTicks: VORTEX_STEP_TICKS,
                        position: np,
                        leftRotation: quat.axisY((nextAge * 12 + i * 45) % 360),
                        scale: 0.66,
                    },
                ],
            });
            // 全版共通の電撃スパーク軌跡（負荷を抑えるため間引き）
            if (i % 2 === 0 || orbPositions.length <= 7) {
                commands.push(cmd.cloudFx(p, "electric_spark", 2, vec.of(0.18, 0.18, 0.18), 0.05));
            }
        }

        // 2 ステップごとに水平シェーダーリングで渦の広がりを強調
        if (ctx.tickIndex % 2 === 0) {
            commands.push(vfx.shaderRing(vec.addY(center, -0.35), vfx.PALETTE.VOLT, radius * 1.4, nextRadius * 2.1, 6));
        }

        // 渦雷球に接触した敵へ 0.5 秒間隔で雷属性ダメージ＋感電を付与（着弾中心の enemiesInZone を参照）
        const hitThisStep = new Set<string>();
        for (const enemy of ctx.enemiesInZone) {
            if (hitThisStep.has(enemy.id)) continue;
            if ((enemy.tags?.[cdTag] ?? 0) > 0) continue; // 同一発動内の 0.5秒再命中クール中

            const enemyCenter = vec.addY(enemy.position, 0.9);
            const touched = orbPositions.some(orb => vec.distance(orb, enemyCenter) <= hitRadius);
            if (!touched) continue;

            hitThisStep.add(enemy.id);
            commands.push(
                cmd.setTag({ target: "entity", targetId: enemy.id, key: cdTag, value: 1, durationTicks: REHIT_COOLDOWN_TICKS }),
                cmd.damageEntity(enemy.id, "MAGIC", damageRatio, {
                    element: "LIGHTNING",
                    hitParticle: "electric_spark",
                    hitSound: "astralrecord:skill.mage_sparking.zap",
                }),
                cmd.condition(enemy.id, "SHOCKED", shockDurationTicks, {
                    chance: shockChance,
                    attack: "MAGIC",
                }),
                // 中心から命中対象へジグザグの 3D 電撃弧を走らせる
                ...vfx.chainBeam({
                    from: center,
                    to: enemyCenter,
                    beamModel: "astralrecord:skill_mage_sparking_arc",
                    impactModel: "astralrecord:skill_lightning_bolt_impact",
                    palette: vfx.PALETTE.VOLT,
                }),
            );
        }

        return { commands };
    },
});
