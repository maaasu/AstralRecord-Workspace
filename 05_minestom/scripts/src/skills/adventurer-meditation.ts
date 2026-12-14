import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

/**
 * 冒険者パッシブスキル: メディテーション (adventurer_meditation)
 * - スニークを chargeTicks (3秒) 維持すると発動し、移動速度 +120% (7秒) を付与
 * - 開始時 MP / ENG 自然回復量が initialRegenMultiplier (2.0倍) になり、1秒ごとに +0.5倍ずつ上昇（計7回）
 * - スニーク解除・被弾（環境ダメージ含む）・通常攻撃・他スキル使用で中断
 * - activeDurationTicks (7秒) 継続すると MP / ENG を全回復して完了（回復阻害中は自然回復増加・全回復を抑止）
 */
export default defineSkill({
    id: "adventurer_meditation",
    onDeactivate(ctx) {
        const buffId = param.str(ctx.state, "activeBuffId", param.str(ctx.params, "buffId", "buff:adventurer_meditation"));
        return {
            commands: [cmd.removeBuff(buffId)],
        };
    },
    onTick(ctx) {
        const chargeTicks = Math.max(5, param.int(ctx.params, "chargeTicks", 60));
        const initialMult = param.num(ctx.params, "initialRegenMultiplier", 2.0);
        const multIncrement = param.num(ctx.params, "regenMultiplierIncrement", 0.5);
        const activeDuration = Math.max(20, param.int(ctx.params, "activeDurationTicks", 140));
        const buffId = param.str(ctx.params, "buffId", "buff:adventurer_meditation");
        const chargeFxInterval = Math.max(5, param.int(ctx.params, "chargeParticleIntervalTicks", 10));
        const activeFxInterval = Math.max(5, param.int(ctx.params, "activeParticleIntervalTicks", 5));
        const activeSoundInterval = Math.max(5, param.int(ctx.params, "activeSoundIntervalTicks", 40));

        const startTick = param.int(ctx.state, "startTick", -1);
        const active = param.bool(ctx.state, "active", false);
        const completed = param.bool(ctx.state, "completed", false);
        const regenStepsApplied = param.int(ctx.state, "regenStepsApplied", 0);

        const releasedSneak = !ctx.sneaking || (startTick >= 0 && ctx.lastUnsneakTick > startTick);

        // 完了後は一度スニークを離すまで再発動しない（攻撃・被弾で再チャージ開始しない）
        if (completed) {
            if (releasedSneak) {
                return { state: { startTick: -1, active: false, completed: false, regenStepsApplied: 0 } };
            }
            return {};
        }

        const interruptedAction =
            startTick >= 0 &&
            (ctx.lastAttackTick > startTick ||
                ctx.lastSkillCastTick > startTick ||
                ctx.lastDamagedTick > startTick);

        if (releasedSneak || ctx.casting || ctx.inInputSeat || interruptedAction) {
            if (active) {
                return {
                    state: { startTick: -1, active: false, completed: false, regenStepsApplied: 0 },
                    commands: [cmd.removeBuff(buffId)],
                };
            }
            if (startTick >= 0) {
                return { state: { startTick: -1, active: false, completed: false, regenStepsApplied: 0 } };
            }
            return {};
        }

        // スニーク開始
        if (startTick < 0) {
            return {
                state: { startTick: ctx.tick, active: false, completed: false, regenStepsApplied: 0 },
            };
        }

        const elapsed = ctx.tick - startTick;
        const commands: ScriptCommand[] = [];

        // チャージ中
        if (elapsed < chargeTicks) {
            if (elapsed % chargeFxInterval < 5) {
                commands.push(
                    cmd.dust(vec.addY(ctx.caster.position, 0.9), [180, 140, 255], 1.0, 6, vec.of(0.5, 0.4, 0.5)),
                );
            }
            return { commands };
        }

        const activeElapsed = elapsed - chargeTicks;

        // 瞑想完了: MP / ENG 全回復
        if (activeElapsed >= activeDuration) {
            commands.push(
                cmd.removeBuff(buffId),
                cmd.resource("MANA", { ratio: 1.0, respectHealingBlocked: true }),
                cmd.resource("ENERGY", { ratio: 1.0, respectHealingBlocked: true }),
                cmd.helix(ctx.caster.position, 1.3, 2.2, "end_rod", 2, 24),
                cmd.sound("minecraft:block.beacon.power_select", ctx.caster.position, 0.8, 1.25),
                cmd.actionBar("瞑想完了 — MP / ENG 全回復"),
            );
            return {
                state: { startTick, active: false, completed: true, regenStepsApplied },
                commands,
            };
        }

        // 瞑想開始フレーム
        if (!active) {
            commands.push(
                cmd.buffSelf(buffId, activeDuration, [
                    { status: "MOVEMENT_SPEED", operation: "SCALAR", value: 1.2 },
                ]),
                cmd.sound("minecraft:block.amethyst_block.chime", ctx.caster.position, 0.9, 1.1),
                cmd.ringFx(vec.addY(ctx.caster.position, 0.2), 1.4, "enchant", 20),
            );
        }

        // 開始時 (step 0 = 2.0倍) を含め、1秒（20 tick）ごとに 2.0, 2.5, ..., 5.0 倍の追加回復を付与
        const targetSteps = Math.floor(activeElapsed / 20) + 1;
        let appliedSteps = regenStepsApplied;
        if (!ctx.healingBlocked && appliedSteps < targetSteps) {
            const support = 1.0 + Math.max(0, ctx.stats.SUPPORT_POWER ?? 0) / 100.0;
            const baseMp = ((ctx.stats.MP_REGEN ?? 0) / 5.0) * support;
            const baseEng = ((ctx.stats.ENERGY_REGEN ?? 0) / 5.0) * support;
            while (appliedSteps < targetSteps) {
                const multiplier = initialMult + appliedSteps * multIncrement;
                const extraFactor = Math.max(0, multiplier - 1.0);
                if (baseMp * extraFactor > 0) {
                    commands.push(cmd.resource("MANA", { amount: baseMp * extraFactor, respectHealingBlocked: true }));
                }
                if (baseEng * extraFactor > 0) {
                    commands.push(cmd.resource("ENERGY", { amount: baseEng * extraFactor, respectHealingBlocked: true }));
                }
                appliedSteps++;
            }
        } else if (appliedSteps < targetSteps) {
            appliedSteps = targetSteps;
        }

        if (activeElapsed % activeFxInterval < 5) {
            commands.push(
                cmd.dust(vec.addY(ctx.caster.position, 1.0), [120, 210, 255], 1.1, 8, vec.of(0.6, 0.5, 0.6)),
            );
        }
        if (activeElapsed > 0 && activeElapsed % activeSoundInterval < 5) {
            commands.push(
                cmd.sound("minecraft:block.amethyst_block.chime", ctx.caster.position, 0.45, 1.3),
            );
        }

        return {
            state: { startTick, active: true, completed: false, regenStepsApplied: appliedSteps, activeBuffId: buffId },
            commands,
        };
    },
});
