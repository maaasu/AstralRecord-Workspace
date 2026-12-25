import { defineMob } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { lockedShot, prepareShot } from "../shared/attack-preview.ts";

const SHOT_TIMER_ID = "thorn_shot";

/**
 * アルネリア・サバンナ「スパイク・ウィード」(arneria_spike_weed) の攻撃 AI。
 * - YAML 側で KNOCKBACK_RESISTANCE: 100 を持ち、その場から動かず根を張る固定砲台型。
 * - 14m 以内で視線が通る標的へ 14 tick のビーム予告の後に硬いトゲ（100% 倍率）を飛ばす。
 * - 範囲外へ離れたら予約中の発射を取り消す。
 */
export default defineMob({
    id: "arneria_spike_weed",

    onStart(ctx) {
        return {
            state: {
                engaged: false,
                nextShotTick: ctx.tick + 16, // スポーン直後の即射撃を防ぐ猶予
                aimUntilTick: 0,
            },
        };
    },

    onDamaged(ctx) {
        return { state: { ...ctx.state, engaged: true } };
    },

    onThink(ctx) {
        const engaged = param.bool(ctx.state, "engaged", false);
        const aimUntilTick = param.num(ctx.state, "aimUntilTick", 0);
        const nextShotTick = param.num(ctx.state, "nextShotTick", 0);

        const aggroRange = param.num(ctx.params, "aggroRange", 14.0); // 索敵開始距離 (m)
        const deaggroRange = param.num(ctx.params, "deaggroRange", 18.0); // 標的解除距離 (m)
        const activationRange = param.num(ctx.params, "activationRange", 14.0); // トゲ射撃射程 (m)
        const castTimeTicks = param.int(ctx.params, "castTimeTicks", 14); // 照準予告時間 (0.7秒)
        const cooldownTicks = param.int(ctx.params, "cooldownTicks", 44); // 再射撃間隔 (2.2秒)

        const target = ctx.target;
        const dist = target?.distance ?? 99;
        const activeRange = engaged ? deaggroRange : aggroRange;

        if (!target || dist > activeRange) {
            const commands: ScriptCommand[] = [];
            if (aimUntilTick > 0) commands.push(cmd.cancelTimer(SHOT_TIMER_ID));
            return {
                ...(engaged || aimUntilTick > 0 ? { state: { ...ctx.state, engaged: false, aimUntilTick: 0 } } : {}),
                ...(commands.length > 0 ? { commands } : {}),
            };
        }

        if (ctx.tick < aimUntilTick) return {};

        const visible = target.visible !== false;
        if (!visible || dist > activationRange) {
            return {
                state: engaged ? ctx.state : { ...ctx.state, engaged: true },
                commands: [cmd.lookAt({ targetId: target.id })],
            };
        }

        if (ctx.tick >= nextShotTick) {
            const aimPos = vec.addY(target.position, 1.0); // 標的の胴体高さに照準
            const aimDir = vec.toward(ctx.self.eyePosition, aimPos);
            const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.22) + 0.30; // プレイヤー半幅 0.30m を合算
            const shot = { origin: ctx.self.eyePosition, direction: aimDir, range: 18, hitRadius };
            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    nextShotTick: ctx.tick + castTimeTicks + cooldownTicks,
                    aimUntilTick: ctx.tick + castTimeTicks + 2,
                },
                commands: [
                    cmd.lookAt({ position: aimPos }),
                    cmd.sound("minecraft:block.azalea_leaves.hit", ctx.self.position, 0.9, 1.2),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.forwardFrom(ctx.self.eyePosition, aimDir, 0.65),
                        rgb: [120, 155, 70], // 乾燥草のトゲ色
                        size: 1.0,
                        count: 6,
                        spread: { x: 0.14, y: 0.14, z: 0.14 },
                        viewers: "all",
                    }),
                    ...prepareShot(ctx.self.position, shot, castTimeTicks, SHOT_TIMER_ID),
                ],
            };
        }

        return {
            state: engaged ? ctx.state : { ...ctx.state, engaged: true },
            commands: [cmd.lookAt({ targetId: target.id })],
        };
    },

    onTimer(ctx) {
        if (ctx.timerId !== SHOT_TIMER_ID) return {};
        const shot = lockedShot(ctx);
        if (!shot) return {};

        const damageRatio = param.num(ctx.params, "damageRatio", 1.0); // トゲ弾ダメージ倍率 (100%)
        const projectileSpeed = param.num(ctx.params, "projectileSpeed", 1.35); // 弾速

        return {
            commands: [
                cmd.sound("minecraft:entity.arrow.shoot", ctx.self.position, 0.85, 1.35),
                vfx.shaderFlare(vec.forwardFrom(shot.origin, shot.direction, 0.5), vfx.PALETTE.JADE, 0.32, 0.8, 5, 1),
                cmd.projectile({
                    ...shot,
                    speed: projectileSpeed,
                    attack: "RANGED",
                    ratio: damageRatio,
                    itemModel: "minecraft:arrow",
                    material: "minecraft:arrow",
                    modelScale: 0.8,
                    trailParticle: "composter",
                    hitParticle: "crit",
                }),
            ],
        };
    },
});
