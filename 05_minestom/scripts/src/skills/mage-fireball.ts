import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * メイジ Tier 1 スキル: ファイアーボール (mage_fireball)
 * 無重力・非貫通の巨大な炎核球を射程 16m へ放ち、衝突地点の半径 2.25m・最大 4 体へ
 * 高倍率（132%）の火属性魔法ダメージを与える王道火力魔法。最大射程無衝突時は爆発しない。
 */
export default defineSkill({
    id: "mage_fireball",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 16.0); // 最大射程 (m)
        const radius = param.num(ctx.params, "radius", 2.25); // 爆発範囲の半径 (m)
        const damageRatio = param.num(ctx.params, "damageRatio", 1.32); // 魔法火属性ダメージ倍率 (132%)
        const maxTargets = param.int(ctx.params, "maxTargets", 4); // 同時命中上限 (4体)
        const speed = param.num(ctx.params, "projectileSpeed", 1.45); // 弾速 (m/tick)
        const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.45); // 当たり判定半径 (m)

        const origin = ctx.caster.eyePosition;
        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.mage_fireball.cast", origin, 1.0, 1.0),
                // 発射口に業火の琥珀シェーダーフレア＋炎火花
                vfx.shaderFlare(origin, vfx.PALETTE.AMBER, 0.85, 2.0, 6, 1),
                cmd.cloudFx(origin, "flame", 8, vec.of(0.3, 0.3, 0.3), 0.06),
                // 無重力・非貫通の 3D 炎核球
                cmd.projectile({
                    origin,
                    direction: ctx.caster.direction,
                    speed,
                    range,
                    hitRadius,
                    piercing: false,
                    itemModel: "astralrecord:skill_mage_fireball_orb",
                    modelScale: 0.95, // 存在感のある炎球サイズ
                    modelSpinDegPerTick: 24, // 渦巻く炎核の回転
                    particleViewers: "all", // Java 版にも炎の尾を併用表示
                    trailParticle: "flame",
                    hitParticle: "explosion",
                    onHitTag: "fireball",
                    state: { radius, damageRatio, maxTargets },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        // 最大射程無衝突 (range) は爆発しない
        if (ctx.tag !== "fireball" || ctx.reason === "range") return {};

        const radius = param.num(ctx.state, "radius", 2.25);
        const damageRatio = param.num(ctx.state, "damageRatio", 1.32);
        const maxTargets = param.int(ctx.state, "maxTargets", 4);

        // ブロック着弾時は壁めり込みによる LOS 自己遮蔽を防ぐため 0.16m 手前を爆心にする
        const pos =
            ctx.reason === "block"
                ? vec.sub(ctx.impactPosition, vec.mul(vec.normalize(ctx.direction), 0.16))
                : ctx.impactPosition;

        return {
            commands: [
                cmd.sound("astralrecord:skill.mage_fireball.explode", pos, 1.15, 0.95),
                // Java 版: 多層 3D 爆炎ドーム＋水平シェーダーリング＋中心フレア / 全版: 球状炎粒子
                ...vfx.explosion({
                    origin: pos,
                    radius,
                    model: "astralrecord:skill_mage_fireball_explosion",
                    palette: vfx.PALETTE.AMBER,
                    fallbackParticle: "flame",
                }),
                cmd.cloudFx(pos, "lava", 6, vec.of(0.5, 0.4, 0.5), 0.08),
                // 爆発範囲ダメージ（壁遮蔽チェックあり）
                cmd.damageSphere(pos, radius, "MAGIC", damageRatio, {
                    element: "FIRE",
                    maxTargets,
                    requireLineOfSight: true,
                    knockback: 0.35,
                }),
            ],
        };
    },
});
