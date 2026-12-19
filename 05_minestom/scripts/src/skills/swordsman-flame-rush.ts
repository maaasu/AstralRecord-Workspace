import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, quat, vec, vfx } from "@astralrecord/kit";

/**
 * ソードマン Tier 1 スキル: フレイムラッシュ (swordsman_flame_rush)
 * 前方 6m・角度 60° の最大 5 体へ火属性の近接 2 連撃（横薙ぎ 78% → 4 tick 後に縦一閃 90%）を叩き込む。
 * Lv8 以上では 2 撃目で 35%〜45% の確率で 5 秒間の炎上を付与する。
 */
export default defineSkill({
    id: "swordsman_flame_rush",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 6.0); // 攻撃射程 (6m)
        const targetAngle = param.num(ctx.params, "targetAngle", 60.0); // 前方扇形角度 (60° = 左右 ±30°)
        const maxTargets = param.int(ctx.params, "maxTargets", 5); // 同時命中上限 (5体)
        const firstRatio = param.numAt(ctx.params, "damageRatios", 0, 0.78); // 1撃目（横薙ぎ）倍率 (78%)
        const secondRatio = param.numAt(ctx.params, "damageRatios", 1, 0.9); // 2撃目（縦斬り）倍率 (90%)
        const secondHitDelayTicks = Math.max(1, param.int(ctx.params, "secondHitDelayTicks", 4)); // 2撃目までの遅延 (4 tick = 0.2秒)
        const burningChance = param.num(ctx.params, "burningChance", 0.0); // 2撃目の炎上確率 (Lv1〜7: 0%, Lv8: 35% 〜 Lv10: 45%)
        const burningDurationTicks = param.int(ctx.params, "burningDurationTicks", 100); // 炎上持続時間 (5秒)

        const eye = ctx.caster.eyePosition;
        const origin = vec.addY(ctx.caster.position, 1.0);
        const forward = ctx.caster.direction;
        const halfAngle = targetAngle * 0.5;
        const yaw = vec.yawFromDirection(forward);

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.swordsman_flame_rush.sweep", origin, 1.05, 1.0),
                // 1撃目 Java 版: 深紅・黄金の 3D 横薙ぎ炎刃＋足元琥珀シェーダーリング
                {
                    type: "spawnDisplay",
                    kind: "item",
                    itemModel: "astralrecord:skill_swordsman_flame_rush_sweep",
                    origin: eye,
                    yaw,
                    scale: vec.of(range * 0.85, range * 0.45, range * 0.85),
                    leftRotation: quat.mul(quat.axisZ(14), quat.axisY(36)),
                    durationTicks: 7,
                    viewers: "java",
                    keyframes: [
                        {
                            atTick: 1,
                            durationTicks: 3,
                            leftRotation: quat.mul(quat.axisZ(14), quat.axisY(-38)),
                            scale: vec.of(range * 1.02, range * 0.38, range * 1.02),
                        },
                        {
                            atTick: 4,
                            durationTicks: 3,
                            leftRotation: quat.mul(quat.axisZ(14), quat.axisY(-54)),
                            scale: vec.of(range * 1.12, 0.04, range * 1.12),
                        },
                    ],
                },
                vfx.shaderRing(vec.forwardFrom(ctx.caster.position, forward, range * 0.35, true), vfx.PALETTE.AMBER, 1.2, range * 0.95, 7),
                // 全版共通: 炎の弧パーティクル
                cmd.arcFx(vec.addY(ctx.caster.position, 0.9), forward, range * 0.78, -halfAngle, halfAngle, "flame", 12),
                // 1撃目の火属性近接ダメージ判定
                cmd.damageArc(origin, forward, range, -halfAngle, halfAngle, "MELEE", firstRatio, {
                    element: "FIRE",
                    maxTargets,
                    requireLineOfSight: true,
                    hitParticle: "flame",
                }),
                // 4 tick 後に 2 撃目（縦斬り）を発動
                cmd.timer("flame_cleave", secondHitDelayTicks, {
                    state: { range, targetAngle, maxTargets, secondRatio, burningChance, burningDurationTicks },
                }),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "flame_cleave") return {};

        const range = param.num(ctx.state, "range", 6.0);
        const targetAngle = param.num(ctx.state, "targetAngle", 60.0);
        const maxTargets = param.int(ctx.state, "maxTargets", 5);
        const secondRatio = param.num(ctx.state, "secondRatio", 0.9);
        const burningChance = param.num(ctx.state, "burningChance", 0.0);
        const burningDurationTicks = param.int(ctx.state, "burningDurationTicks", 100);

        const eye = ctx.caster.eyePosition;
        const origin = vec.addY(ctx.caster.position, 1.0);
        const forward = ctx.caster.direction;
        const halfAngle = targetAngle * 0.5;
        const impactPoint = vec.forwardFrom(ctx.caster.position, forward, Math.min(range * 0.65, 3.8), true);

        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.swordsman_flame_rush.cleave", origin, 1.1, 0.96),
            // 2撃目 Java 版: 頭上から叩き斬る業火の 3D 縦斬りクレセント＋着弾琥珀シェーダーリング
            vfx.smashArc(eye, forward, "astralrecord:skill_swordsman_flame_rush_cleave", Math.min(3.6, range * 0.62)),
            vfx.shaderRing(vec.addY(impactPoint, 0.12), vfx.PALETTE.AMBER, 1.0, range * 0.85, 8),
            vfx.shaderFlare(vec.addY(impactPoint, 0.7), vfx.PALETTE.AMBER, 0.8, 2.2, 6, 1),
            // 全版共通: 縦斬りの炎柱・火花パーティクル
            cmd.lineFx(origin, vec.addY(impactPoint, 0.6), "flame", 0.45),
            cmd.cloudFx(vec.addY(impactPoint, 0.5), "lava", 6, vec.of(0.5, 0.4, 0.5), 0.08),
            // 2撃目の火属性近接ダメージ判定
            cmd.damageArc(origin, forward, range, -halfAngle, halfAngle, "MELEE", secondRatio, {
                element: "FIRE",
                maxTargets,
                requireLineOfSight: true,
                knockback: 0.28,
                hitParticle: "flame",
            }),
        ];

        // Lv8 以上は確率で 5 秒間の炎上を付与
        if (burningChance > 0) {
            commands.push(
                cmd.conditionArea(impactPoint, range * 0.65, "BURNING", burningDurationTicks, {
                    chance: burningChance,
                    attack: "MELEE",
                }),
            );
        }

        return { commands };
    },
});
