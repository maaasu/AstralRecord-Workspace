import { defineMob } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { lockedShot, prepareShot } from "../shared/attack-preview.ts";

const SHOT_TIMER_ID = "elite_bow_shot";

/**
 * モス・トゥームの地下遺跡「[精鋭] 深苔の狙撃手」(moss_tomb_elite_stalker) の攻撃 AI。
 * - 推奨距離（12m 前後）を素早く保ち、約 0.5 秒（10 tick）の構えのあとに高速の矢を放つ。
 * - 通常射手よりも再装填が短く（28 tick）、射程（18m）と弾速（1.35）が高い精鋭仕様。
 */
export default defineMob({
    id: "moss_tomb_elite_stalker",

    onStart(ctx) {
        return {
            state: {
                // スポーン直後の即撃ちを防ぐ待機 tick
                nextShotTick: ctx.tick + 14,
                // 弓を構えている終了予定 tick（この間は照準方向を固定）
                aimUntilTick: 0,
            },
        };
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        // 調整用パラメータ（YAML の scriptParams で上書き可能）
        const activationRange = param.num(ctx.params, "activationRange", 18.0); // 狙撃を始める最大射程 (m)
        const preferredRange = param.num(ctx.params, "preferredRange", 12.0); // 維持したい間合い (m)
        const retreatRange = param.num(ctx.params, "retreatRange", 6.0); // これより近いと距離を取る後退しきい値 (m)
        const castTimeTicks = param.int(ctx.params, "castTimeTicks", 10); // 構え時間 (10 tick = 0.5秒、精鋭らしい鋭い照準)
        const cooldownTicks = param.int(ctx.params, "cooldownTicks", 28); // 発射後の再装填待ち (28 tick = 1.4秒)
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.32); // 位置取り時の移動速度

        const aimUntilTick = param.num(ctx.state, "aimUntilTick", 0);
        const nextShotTick = param.num(ctx.state, "nextShotTick", 0);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        if (ctx.tick < aimUntilTick) return {};

        if (!visible || dist > activationRange) {
            return {
                commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
            };
        }

        // 精鋭狙撃: 10 tick の構え予告のあとに高速矢を放つ
        if (ctx.tick >= nextShotTick) {
            const aimPos = vec.addY(target.position, 1.0);
            const aimDir = vec.toward(ctx.self.eyePosition, aimPos);
            // プレイヤー半幅 0.30m に YAML の追加半径 0.22m を足して予告と判定を揃える
            const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.22) + 0.30;
            const shot = { origin: ctx.self.eyePosition, direction: aimDir, range: 22, hitRadius };
            return {
                state: {
                    nextShotTick: ctx.tick + castTimeTicks + cooldownTicks,
                    aimUntilTick: ctx.tick + castTimeTicks,
                },
                commands: [
                    cmd.lookAt({ position: aimPos }),
                    cmd.sound("minecraft:item.crossbow.loading_start", ctx.self.position, 0.9, 1.1),
                    // 構えを知らせる深紅の光粒（全クライアント共通）
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.forwardFrom(ctx.self.eyePosition, aimDir, 0.75),
                        rgb: [235, 110, 95],
                        size: 1.0,
                        count: 6,
                        spread: { x: 0.14, y: 0.14, z: 0.14 },
                        viewers: "all",
                    }),
                    ...prepareShot(ctx.self.position, shot, castTimeTicks, SHOT_TIMER_ID),
                ],
            };
        }

        // 間合い調整（近すぎたら後退、遠すぎたら接近）
        if (dist < retreatRange) {
            const away = vec.toward(target.position, ctx.self.position, true);
            return {
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.velocity({ x: away.x * 0.26, y: 0.0, z: away.z * 0.26 }),
                ],
            };
        }
        if (dist > preferredRange + 2.0) {
            return {
                commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed * 0.9 })],
            };
        }

        return {
            commands: [cmd.lookAt({ targetId: target.id })],
        };
    },

    onTimer(ctx) {
        if (ctx.timerId !== SHOT_TIMER_ID) return {};
        const shot = lockedShot(ctx);
        if (!shot) return {};

        const damageRatio = param.num(ctx.params, "damageRatio", 1.0); // YAML 既定値（1.0）
        const projectileSpeed = param.num(ctx.params, "projectileSpeed", 1.35); // YAML 既定値（1.35）

        return {
            commands: [
                cmd.sound("minecraft:entity.arrow.shoot", ctx.self.position, 1.0, 1.05),
                // Java 版向けの発射フレア（琥珀パレットで精鋭狙撃を明示）
                vfx.shaderFlare(vec.forwardFrom(shot.origin, shot.direction, 0.5), vfx.PALETTE.AMBER, 0.4, 0.95, 5, 1),
                cmd.projectile({
                    ...shot,
                    speed: projectileSpeed,
                    attack: "RANGED",
                    ratio: damageRatio,
                    itemModel: "minecraft:arrow",
                    material: "minecraft:arrow",
                    modelScale: 0.95,
                    trailParticle: "crit",
                    hitParticle: "crit",
                }),
            ],
        };
    },
});
