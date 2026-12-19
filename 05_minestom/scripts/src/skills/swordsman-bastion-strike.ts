import { defineSkill } from "@astralrecord/api";
import { cmd, param, quat, vec, vfx } from "@astralrecord/kit";

/**
 * ソードマン Tier 1 パッシブスキル: バスティオンストライク (swordsman_bastion_strike)
 * シールドを破壊する直接攻撃を受けたとき、Lv1〜4 は MP 最大時・Lv5 は MP 80% 以上であれば発動。
 * 6m 以内の視線先の最近接敵 1 体へ近接 187.5% の反撃を放ち、現在 MP を全消費。
 * 反撃対象が存在し命中条件を満たせば被弾を完全無効化し、シールドを全回復する。
 */
export default defineSkill({
    id: "swordsman_bastion_strike",
    onBeforeDamaged(ctx) {
        // 直接攻撃（攻撃者が存在する）かつシールドが存在し、今回の被弾でシールドが破壊される場合のみ発動
        const currentShield = ctx.caster.shield ?? 0;
        if (currentShield <= 0 || ctx.damageAmount < currentShield || !ctx.target) {
            return {};
        }

        const skillLevel = ctx.skillLevel ?? 1;
        const lv5Ratio = param.num(ctx.params, "levelFiveRequiredManaRatio", 0.8); // Lv5 時の必要 MP 割合 (80%)
        const requiredManaRatio = skillLevel >= 5 ? lv5Ratio : 0.999; // Lv1〜4 は MP 最大
        const manaRatio = ctx.caster.manaRatio ?? 0;
        if (manaRatio < requiredManaRatio) {
            return {};
        }

        const range = param.num(ctx.params, "range", 6.0); // 反撃射程 (6m)
        const damageRatio = param.num(ctx.params, "damageRatio", 1.875); // 反撃近接ダメージ倍率 (187.5%)
        const currentMana = ctx.caster.mana ?? (ctx.stats.MAX_MANA ?? 0);
        const maxShield = ctx.stats.MAX_SHIELD ?? currentShield;

        // 視線先 6m 以内の最近接敵を探索（視界内優先、なければ攻撃者が 6m 以内なら攻撃者）
        const eye = ctx.caster.eyePosition;
        const forward = vec.normalize(ctx.caster.direction);
        let chosen = ctx.nearbyEnemies
            .filter(e => (e.distance ?? vec.distance(ctx.caster.position, e.position)) <= range && e.visible !== false)
            .sort((a, b) => {
                const da = vec.distance(ctx.caster.position, a.position);
                const db = vec.distance(ctx.caster.position, b.position);
                // 視線方向との一致度を加味して最近接を選ぶ
                const toA = vec.toward(eye, vec.addY(a.position, 1.0));
                const toB = vec.toward(eye, vec.addY(b.position, 1.0));
                const dotA = toA.x * forward.x + toA.y * forward.y + toA.z * forward.z;
                const dotB = toB.x * forward.x + toB.y * forward.y + toB.z * forward.z;
                return da - dotA * 1.5 - (db - dotB * 1.5);
            })[0];

        if (!chosen && vec.distance(ctx.caster.position, ctx.target.position) <= range) {
            chosen = ctx.target;
        }
        if (!chosen) {
            // 6m 以内に対象がいない場合は反撃不発（被弾無効化なし）
            return {};
        }

        const targetPos = vec.addY(chosen.position, 1.0);
        const counterDir = vec.toward(eye, targetPos);
        const yaw = vec.yawFromDirection(counterDir);

        return {
            // 反撃成立: 被弾を完全無効化
            cancelDamage: true,
            commands: [
                // 現在 MP を全消費
                cmd.resource("MANA", { amount: -Math.max(1, currentMana) }),
                // シールドを最大値まで全回復
                cmd.shield({ target: "self", amount: Math.max(currentShield, maxShield) }),
                // パリィ防御障壁＋反撃斬の効果音
                cmd.sound("astralrecord:skill.swordsman_bastion_strike.parry", ctx.caster.position, 1.15, 1.0),
                cmd.sound("astralrecord:skill.swordsman_bastion_strike.counter", targetPos, 1.1, 1.05),
                // Java 版: 蒼水晶の六角盾障壁 3D モデル＋反撃閃光斬 3D モデル
                ...vfx.magicCircle({
                    origin: ctx.caster.position,
                    radius: 2.0,
                    model: "astralrecord:skill_swordsman_bastion_aegis",
                    palette: vfx.PALETTE.ASTRAL,
                    durationTicks: 14,
                    heightScale: 2.0,
                    spinDeg: 90,
                    fallbackParticle: "end_rod",
                }),
                {
                    type: "spawnDisplay",
                    kind: "item",
                    itemModel: "astralrecord:skill_swordsman_bastion_counter",
                    origin: eye,
                    yaw,
                    scale: vec.of(range * 0.65, range * 0.38, range * 0.65),
                    leftRotation: quat.mul(quat.axisZ(12), quat.axisY(42)),
                    durationTicks: 8,
                    viewers: "java",
                    keyframes: [
                        {
                            atTick: 1,
                            durationTicks: 4,
                            leftRotation: quat.mul(quat.axisZ(12), quat.axisY(-46)),
                            scale: vec.of(range * 0.78, range * 0.34, range * 0.78),
                        },
                        {
                            atTick: 5,
                            durationTicks: 3,
                            leftRotation: quat.mul(quat.axisZ(12), quat.axisY(-60)),
                            scale: vec.of(range * 0.85, 0.04, range * 0.85),
                        },
                    ],
                },
                vfx.shaderFlare(targetPos, vfx.PALETTE.ASTRAL, 0.9, 2.4, 7, 1),
                // 対象への高威力反撃ダメージ
                cmd.damageEntity(chosen.id, "MELEE", damageRatio, {
                    element: "NONE",
                    knockback: 0.65,
                    hitParticle: "crit",
                }),
            ],
        };
    },
});
