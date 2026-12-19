import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, quat, vec, vfx } from "@astralrecord/kit";

/**
 * メイジ Tier 1 スキル: フロストブリザード (mage_frost_blizzard)
 * 視点の水平方向へ進む巨大な氷の竜巻を 10 秒間発生させ、範囲内（半径 5.25m・最大 8 体）の敵へ
 * 0.5 秒ごとに氷属性ダメージ（24%）＋中心への引き寄せ回転を与える大技。
 */
export default defineSkill({
    id: "mage_frost_blizzard",
    onCast(ctx) {
        const damageRatio = param.num(ctx.params, "damageRatio", 0.24); // 0.5秒ごとの氷魔法倍率 (24%)
        const radius = param.num(ctx.params, "radius", 5.25); // 竜巻の吸い込み・ダメージ半径 (m)
        const height = param.num(ctx.params, "height", 2.5); // 判定高さ (m)
        const movementSpeed = param.num(ctx.params, "movementSpeed", 0.18); // 1 tick あたりの前進速度 (m/tick)
        const durationTicks = param.int(ctx.params, "durationTicks", 200); // 竜巻持続時間 (200 tick = 10秒)
        const damageIntervalTicks = Math.max(5, param.int(ctx.params, "damageIntervalTicks", 10)); // 判定間隔 (10 tick = 0.5秒)
        const maxTargets = param.int(ctx.params, "maxTargets", 8); // 同時対象上限 (8体)
        const inwardVelocity = param.num(ctx.params, "inwardVelocity", 0.08); // 中心引き寄せ強度
        const verticalVelocity = param.num(ctx.params, "verticalVelocity", 0.04); // 軽い巻き上げ強度

        const dir = vec.normalize(vec.horizontal(ctx.caster.direction));
        const startPos = vec.forwardFrom(ctx.caster.position, dir, 1.8, true);
        const totalSteps = Math.max(1, Math.floor(durationTicks / damageIntervalTicks));

        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.mage_frost_blizzard.cast", startPos, 1.1, 1.0),
                // 竜巻発生の水平シェーダーリング＋吹雪の渦
                vfx.shaderRing(vec.addY(startPos, 0.15), vfx.PALETTE.ASTRAL, 1.4, radius * 2.0, 12),
                cmd.helix(startPos, radius * 0.55, height + 1.5, "snowflake", 3, 28),
                // 10 tick ごとに前進＋3D 竜巻移動＋範囲ダメージ＆引き寄せを実行
                cmd.timer("blizzard_step", 1, {
                    repeatTicks: damageIntervalTicks,
                    maxRuns: totalSteps,
                    state: {
                        sx: startPos.x,
                        sy: startPos.y,
                        sz: startPos.z,
                        dx: dir.x,
                        dz: dir.z,
                        stepDist: movementSpeed * damageIntervalTicks,
                        radius,
                        height,
                        damageRatio,
                        damageIntervalTicks,
                        maxTargets,
                        inwardVelocity,
                        verticalVelocity,
                    },
                }),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "blizzard_step") return {};

        const sx = param.num(ctx.state, "sx", ctx.caster.position.x);
        const sy = param.num(ctx.state, "sy", ctx.caster.position.y);
        const sz = param.num(ctx.state, "sz", ctx.caster.position.z);
        const dx = param.num(ctx.state, "dx", 0);
        const dz = param.num(ctx.state, "dz", 1);
        const stepDist = param.num(ctx.state, "stepDist", 1.8);
        const radius = param.num(ctx.state, "radius", 5.25);
        const height = param.num(ctx.state, "height", 2.5);
        const damageRatio = param.num(ctx.state, "damageRatio", 0.24);
        const interval = param.int(ctx.state, "damageIntervalTicks", 10);
        const maxTargets = param.int(ctx.state, "maxTargets", 8);
        const inwardVelocity = param.num(ctx.state, "inwardVelocity", 0.08);
        const verticalVelocity = param.num(ctx.state, "verticalVelocity", 0.04);

        const pos = vec.of(sx + dx * stepDist * ctx.runIndex, sy, sz + dz * stepDist * ctx.runIndex);
        const nextPos = vec.of(sx + dx * stepDist * (ctx.runIndex + 1), sy, sz + dz * stepDist * (ctx.runIndex + 1));
        const diam = radius * 1.45; // 視覚的な竜巻幅（当たり判定より少し内側に収めて視界を確保）

        const commands: ScriptCommand[] = [
            // Java 版: 3D 立体氷竜巻モデルを回転しながら次ステップ座標へ滑らかに補間移動
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: "astralrecord:skill_mage_frost_blizzard_vortex",
                origin: vec.addY(pos, 0.2),
                scale: vec.of(diam, height * 1.55, diam),
                leftRotation: quat.axisY((ctx.runIndex * 120) % 360),
                durationTicks: interval + 2,
                viewers: "java",
                keyframes: [
                    {
                        atTick: 1,
                        durationTicks: interval,
                        position: vec.addY(nextPos, 0.2),
                        leftRotation: quat.axisY((ctx.runIndex * 120 + 140) % 360),
                        scale: vec.of(diam * 1.05, height * 1.65, diam * 1.05),
                    },
                ],
            },
            // 全版共通: 吹雪の輪郭リングと舞い上がる雪片パーティクル
            cmd.ringFx(vec.addY(pos, 0.25), radius * 0.85, "snowflake", 16),
            cmd.dust(vec.addY(pos, 1.3), [158, 232, 255], 1.2, 8, vec.of(radius * 0.45, 1.0, radius * 0.45)),
            // 氷属性範囲ダメージ
            cmd.damageArea({
                shape: "radius",
                origin: pos,
                radius,
                height,
                maxTargets,
                requireLineOfSight: false,
                attack: "MAGIC",
                element: "ICE",
                ratio: damageRatio,
                hitParticle: "snowflake",
            }),
            // 中心への引き寄せ＋軽い巻き上げ（ノックバック耐性で自動減衰）
            cmd.pull(pos, radius, Math.min(1.2, inwardVelocity * 5.5), Math.min(0.45, verticalVelocity * 3.5), maxTargets),
        ];

        // 2 ステップ (1秒) ごとに風鳴音と足元シェーダーリングを重ねて迫力を維持
        if (ctx.runIndex % 2 === 0) {
            commands.push(
                cmd.sound("astralrecord:skill.mage_frost_blizzard.swirl", pos, 0.85, 0.95 + (ctx.runIndex % 3) * 0.06),
                vfx.shaderRing(vec.addY(pos, 0.12), vfx.PALETTE.ASTRAL, radius * 0.8, radius * 2.0, 9),
            );
        }

        return { commands };
    },
});
