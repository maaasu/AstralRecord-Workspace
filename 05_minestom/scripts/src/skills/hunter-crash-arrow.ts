import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * ハンター Tier 1 スキル: クラッシュアロー (hunter_crash_arrow)
 * 敵シールド破壊に特化した無重力・非貫通の徹甲矢。
 * 高いシールド特効倍率（Lv1: 3.0倍 〜 Lv5: 5.0倍）と、一撃限定の超星会心率 +50% を持つ。
 */
export default defineSkill({
    id: "hunter_crash_arrow",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 14.0); // 最大射程 (m)
        const damageRatio = param.num(ctx.params, "damageRatio", 0.45); // 間接ダメージ倍率 (45%)
        const shieldBreakMultiplier = param.num(ctx.params, "shieldBreakMultiplier", 3.0); // シールド破壊倍率 (Lv1: 3.0倍 〜 Lv5: 5.0倍)
        const superStarCriticalChance = param.num(ctx.params, "superStarCriticalChance", 50.0); // 超星会心率加算 (+50%)
        const speed = param.num(ctx.params, "projectileSpeed", 1.35); // 弾速 (m/tick)
        const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.45); // 当たり判定半径 (m)
        const inheritTicks = param.int(ctx.params, "inheritanceDurationTicks", 600); // 継承バフ持続 (30秒)

        const origin = ctx.caster.eyePosition;
        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.hunter_crash_arrow.shoot", origin, 1.0, 1.0),
            // 発射口の蒼白シェーダーフレア＋破盾の火花
            vfx.shaderFlare(origin, vfx.PALETTE.ASTRAL, 0.7, 1.7, 6, 2),
            cmd.cloudFx(origin, "electric_spark", 6, vec.of(0.25, 0.25, 0.25), 0.08),
            // 無重力・非貫通の破盾徹甲矢
            cmd.projectile({
                origin,
                direction: ctx.caster.direction,
                speed,
                range,
                hitRadius,
                piercing: false,
                itemModel: "astralrecord:skill_hunter_crash_arrow_bolt",
                modelScale: vec.of(0.62, 0.62, 1.75), // 重厚な徹甲矢のシルエット
                modelSpinDegPerTick: 28, // 高速螺旋スピンで貫通力を表現
                particleViewers: "all",
                trailParticle: "electric_spark",
                hitParticle: "crit",
                onHitTag: "crash_arrow",
                state: { damageRatio, shieldBreakMultiplier, superStarCriticalChance },
            }),
        ];

        // 継承の心得（上位職パッシブ）所持時は継承バフタグを付与
        if (ctx.sigils.includes("sharpshooter_inheritance_mastery")) {
            commands.push(cmd.setTag({ key: "inheritance_hunter_crash_arrow", value: 1, durationTicks: inheritTicks }));
        }

        return { accepted: true, commands };
    },
    onProjectileHit(ctx) {
        if (ctx.tag !== "crash_arrow" || ctx.reason === "range") return {};

        const damageRatio = param.num(ctx.state, "damageRatio", 0.45);
        const shieldBreakMultiplier = param.num(ctx.state, "shieldBreakMultiplier", 3.0);
        const superStarCriticalChance = param.num(ctx.state, "superStarCriticalChance", 50.0);
        const pos = ctx.impactPosition;

        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.hunter_crash_arrow.shatter", pos, 1.1, 1.0),
            // 盾粉砕 3D バースト＋直交シェーダーリング＋蒼白ダスト飛散
            ...vfx.burstImpact({
                origin: pos,
                model: "astralrecord:skill_hunter_crash_arrow_shatter",
                palette: vfx.PALETTE.ASTRAL,
                startScale: 0.65,
                endScale: 2.1,
                durationTicks: 8,
                flareStart: 0.9,
                flareEnd: 2.2,
                shaderKind: 2,
                withGroundRing: true,
                ringEndWidth: 2.8,
                fallbackParticle: "electric_spark",
            }),
            cmd.dust(pos, [112, 212, 255], 1.25, 10, vec.of(0.5, 0.5, 0.5)),
        ];

        if (ctx.reason === "entity" && ctx.target) {
            commands.push(
                cmd.damageEntity(ctx.target.id, "RANGED", damageRatio, {
                    element: "NONE",
                    shieldDamageMultiplier: shieldBreakMultiplier,
                    bonusSuperCritRate: superStarCriticalChance,
                    hitParticle: "crit",
                }),
            );
        }

        return { commands };
    },
});
