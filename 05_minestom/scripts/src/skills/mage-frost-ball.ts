import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * メイジ Tier 1 スキル: フロストボール (mage_frost_ball)
 * 無重力・非貫通の氷晶球を射程 16m へ放ち、着弾地点の半径 2.25m・最大 4 体へ
 * 氷属性魔法ダメージ（45%）＋高確率（75%）で凍結（Lv1: 2秒 〜 Lv5: 10秒）を付与する制御魔法。
 */
export default defineSkill({
    id: "mage_frost_ball",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 16.0); // 最大射程 (m)
        const radius = param.num(ctx.params, "radius", 2.25); // 炸裂範囲の半径 (m)
        const damageRatio = param.num(ctx.params, "damageRatio", 0.45); // 魔法氷属性ダメージ倍率 (45%)
        const maxTargets = param.int(ctx.params, "maxTargets", 4); // 同時命中上限 (4体)
        const speed = param.num(ctx.params, "projectileSpeed", 1.45); // 弾速 (m/tick)
        const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.45); // 当たり判定半径 (m)
        const freezeChance = param.num(ctx.params, "freezeChance", 75.0); // 凍結付与確率 (75%)
        const freezeDurationTicks = param.int(ctx.params, "freezeDurationTicks", 40); // 凍結持続時間 (Lv1: 40 〜 Lv5: 200 tick)

        const origin = ctx.caster.eyePosition;
        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.mage_frost_ball.cast", origin, 1.0, 1.05),
                // 発射口に蒼氷のシェーダーフレア＋冷気結晶
                vfx.shaderFlare(origin, vfx.PALETTE.ASTRAL, 0.75, 1.85, 6, 2),
                cmd.cloudFx(origin, "snowflake", 7, vec.of(0.3, 0.3, 0.3), 0.04),
                // 無重力・非貫通の 3D 氷晶球
                cmd.projectile({
                    origin,
                    direction: ctx.caster.direction,
                    speed,
                    range,
                    hitRadius,
                    piercing: false,
                    itemModel: "astralrecord:skill_mage_frost_ball_orb",
                    modelScale: 0.9,
                    modelSpinDegPerTick: 20,
                    particleViewers: "all",
                    trailParticle: "snowflake",
                    hitParticle: "snowflake",
                    onHitTag: "frost_ball",
                    state: { radius, damageRatio, maxTargets, freezeChance, freezeDurationTicks },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        // 最大射程無衝突 (range) は炸裂しない
        if (ctx.tag !== "frost_ball" || ctx.reason === "range") return {};

        const radius = param.num(ctx.state, "radius", 2.25);
        const damageRatio = param.num(ctx.state, "damageRatio", 0.45);
        const maxTargets = param.int(ctx.state, "maxTargets", 4);
        const freezeChance = param.num(ctx.state, "freezeChance", 75.0);
        const freezeDurationTicks = param.int(ctx.state, "freezeDurationTicks", 40);

        const pos =
            ctx.reason === "block"
                ? vec.sub(ctx.impactPosition, vec.mul(vec.normalize(ctx.direction), 0.16))
                : ctx.impactPosition;

        return {
            commands: [
                cmd.sound("astralrecord:skill.mage_frost_ball.shatter", pos, 1.1, 1.0),
                // Java 版: 氷晶 3D 炸裂バースト＋水平シェーダーリング＋フレア / 全版: 氷結パーティクル
                ...vfx.burstImpact({
                    origin: pos,
                    model: "astralrecord:skill_mage_frost_ball_shatter",
                    palette: vfx.PALETTE.ASTRAL,
                    startScale: 0.65,
                    endScale: radius * 1.15,
                    durationTicks: 8,
                    flareStart: 0.9,
                    flareEnd: radius * 1.1,
                    shaderKind: 2,
                    withGroundRing: true,
                    ringEndWidth: radius * 2.15,
                    fallbackParticle: "snowflake",
                }),
                cmd.dust(pos, [132, 224, 255], 1.25, 10, vec.of(radius * 0.45, 0.4, radius * 0.45)),
                // 氷属性範囲ダメージ（壁遮蔽チェックあり）
                cmd.damageSphere(pos, radius, "MAGIC", damageRatio, {
                    element: "ICE",
                    maxTargets,
                    requireLineOfSight: true,
                }),
                // 凍結状態異常を確率付与（Boss への 25% 短縮は Minestom SkillConditions が自動適用）
                cmd.conditionArea(pos, radius, "FROZEN", freezeDurationTicks, {
                    chance: freezeChance,
                    attack: "MAGIC",
                }),
            ],
        };
    },
});
