import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * 冒険者パッシブスキル: メディテーション (adventurer_meditation)
 * - スニークを chargeTicks (3秒) 維持すると瞑想が発動し、移動速度 +120% (7秒間) を付与
 * - 発動中、MP / ENG 自然回復量が 2.0倍から 1秒ごとに +0.5倍ずつ上昇（計 7 段階、最大 5.0倍）
 * - スニーク解除・被弾（環境ダメージ含む）・通常攻撃・他スキル使用で即中断
 * - activeDurationTicks (7秒) 完走すると MP / ENG を全回復（回復阻害中は自然回復増加・全回復を抑止）
 */
export default defineSkill({
    id: "adventurer_meditation",
    // パッシブ枠解除・クラス切替・忘却時に移動速度バフを残さないための後始末
    onDeactivate(ctx) {
        const buffId = param.str(ctx.state, "activeBuffId", param.str(ctx.params, "buffId", "buff:adventurer_meditation"));
        return { commands: [cmd.removeBuff(buffId)] };
    },
    onTick(ctx) {
        // YAML の params からタイミング・倍率設定を読み出す（5 tick = 0.25秒周期で呼ばれる）
        const chargeTicks = Math.max(5, param.int(ctx.params, "chargeTicks", 60)); // 発動までのスニーク溜め時間 (60 tick = 3秒)
        const initialMult = param.num(ctx.params, "initialRegenMultiplier", 2.0); // 瞑想開始時の自然回復倍率 (2.0倍)
        const multIncrement = param.num(ctx.params, "regenMultiplierIncrement", 0.5); // 1秒ごとの倍率加算 (+0.5倍)
        const activeDuration = Math.max(20, param.int(ctx.params, "activeDurationTicks", 140)); // 瞑想の完走時間 (140 tick = 7秒)
        const buffId = param.str(ctx.params, "buffId", "buff:adventurer_meditation"); // 移動速度バフの識別 ID
        const chargeFxInterval = Math.max(5, param.int(ctx.params, "chargeParticleIntervalTicks", 10)); // 溜め中パーティクル間隔 (0.5秒)
        const activeFxInterval = Math.max(5, param.int(ctx.params, "activeParticleIntervalTicks", 5)); // 瞑想中パーティクル間隔 (0.25秒)
        const activeSoundInterval = Math.max(5, param.int(ctx.params, "activeSoundIntervalTicks", 40)); // 瞑想中チャイム音間隔 (2秒)

        // プレイヤー×スキル単位の永続状態
        const startTick = param.int(ctx.state, "startTick", -1);
        const active = param.bool(ctx.state, "active", false);
        const completed = param.bool(ctx.state, "completed", false);
        const regenStepsApplied = param.int(ctx.state, "regenStepsApplied", 0);

        // 5 tick 間の瞬間スニーク解除も逃さないよう lastUnsneakTick > startTick で判定
        const releasedSneak = !ctx.sneaking || (startTick >= 0 && ctx.lastUnsneakTick > startTick);

        // 完了後はスニークを一度離すまで再チャージさせない
        if (completed) {
            if (!ctx.sneaking) {
                return { state: { startTick: -1, active: false, completed: false, regenStepsApplied: 0 } };
            }
            return {};
        }

        // スニーク解除・詠唱中・GUI入力中・通常攻撃・他スキル使用・被弾のいずれかで中断
        const interrupted =
            releasedSneak ||
            ctx.casting ||
            ctx.inInputSeat ||
            (startTick >= 0 &&
                (ctx.lastAttackTick > startTick || ctx.lastSkillCastTick > startTick || ctx.lastDamagedTick > startTick));

        if (interrupted) {
            if (startTick >= 0 || active) {
                return {
                    state: { startTick: -1, active: false, completed: false, regenStepsApplied: 0 },
                    commands: active ? [cmd.removeBuff(buffId)] : [],
                };
            }
            return {};
        }

        // スニーク開始フレームを記録
        if (startTick < 0) {
            return { state: { startTick: ctx.tick, active: false, completed: false, regenStepsApplied: 0 } };
        }

        const elapsed = ctx.tick - startTick;
        const commands: ScriptCommand[] = [];

        // チャージ中（3秒未満）: 紫系の淡い集中ダストを表示
        if (elapsed < chargeTicks) {
            if (elapsed % chargeFxInterval < 5) {
                commands.push(cmd.dust(vec.addY(ctx.caster.position, 0.9), [180, 140, 255], 1.0, 6, vec.of(0.5, 0.4, 0.5)));
            }
            return { commands };
        }

        const activeElapsed = elapsed - chargeTicks;

        // 瞑想完走（7秒経過）: バフ解除＋MP/ENG 全回復＋星光リング＆螺旋演出
        if (activeElapsed >= activeDuration) {
            commands.push(
                cmd.removeBuff(buffId),
                cmd.resource("MANA", { ratio: 1.0, respectHealingBlocked: true }),
                cmd.resource("ENERGY", { ratio: 1.0, respectHealingBlocked: true }),
                vfx.shaderRing(vec.addY(ctx.caster.position, 0.15), vfx.PALETTE.ASTRAL, 0.8, 3.2, 8),
                cmd.helix(ctx.caster.position, 1.3, 2.2, "end_rod", 2, 24),
                cmd.sound("minecraft:block.beacon.power_select", ctx.caster.position, 0.8, 1.25),
                cmd.actionBar("瞑想完了 — MP / ENG 全回復"),
            );
            return { state: { startTick, active: false, completed: true, regenStepsApplied }, commands };
        }

        // 瞑想開始フレーム: 移動速度 +120% バフ (SCALAR: 1.2)＋開始チャイム＋シェーダーリング
        if (!active) {
            commands.push(
                cmd.buffSelf(buffId, activeDuration, [{ status: "MOVEMENT_SPEED", operation: "SCALAR", value: 1.2 }]),
                cmd.sound("minecraft:block.amethyst_block.chime", ctx.caster.position, 0.9, 1.1),
                vfx.shaderRing(vec.addY(ctx.caster.position, 0.15), vfx.PALETTE.ASTRAL, 0.6, 2.6, 8),
            );
        }

        // 開始時 (step 0 = 2.0倍) から 1秒 (20 tick) ごとに +0.5倍ずつ追加自然回復（通常 1.0倍分を除いた差分を加算）
        const targetSteps = Math.floor(activeElapsed / 20) + 1;
        let appliedSteps = regenStepsApplied;
        if (!ctx.healingBlocked && appliedSteps < targetSteps) {
            const support = 1.0 + Math.max(0, ctx.stats.SUPPORT_POWER ?? 0) / 100.0; // 支援力補正
            const baseMp = ((ctx.stats.MP_REGEN ?? 0) / 5.0) * support; // 1秒あたりの基礎 MP 自然回復量
            const baseEng = ((ctx.stats.ENERGY_REGEN ?? 0) / 5.0) * support; // 1秒あたりの基礎 ENG 自然回復量
            while (appliedSteps < targetSteps) {
                const extraFactor = Math.max(0, initialMult + appliedSteps * multIncrement - 1.0);
                if (baseMp * extraFactor > 0) commands.push(cmd.resource("MANA", { amount: baseMp * extraFactor, respectHealingBlocked: true }));
                if (baseEng * extraFactor > 0) commands.push(cmd.resource("ENERGY", { amount: baseEng * extraFactor, respectHealingBlocked: true }));
                appliedSteps++;
            }
        } else if (appliedSteps < targetSteps) {
            appliedSteps = targetSteps; // 回復阻害中はその秒のステップを消費のみ行う
        }

        if (activeElapsed % activeFxInterval < 5) {
            commands.push(cmd.dust(vec.addY(ctx.caster.position, 1.0), [120, 210, 255], 1.1, 8, vec.of(0.6, 0.5, 0.6)));
        }
        if (activeElapsed > 0 && activeElapsed % activeSoundInterval < 5) {
            commands.push(cmd.sound("minecraft:block.amethyst_block.chime", ctx.caster.position, 0.45, 1.3));
        }

        return {
            state: { startTick, active: true, completed: false, regenStepsApplied: appliedSteps, activeBuffId: buffId },
            commands,
        };
    },
});
