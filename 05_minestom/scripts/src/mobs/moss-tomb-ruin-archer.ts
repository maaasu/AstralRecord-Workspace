import { defineMob } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { lockedShot, prepareShot } from "../shared/attack-preview.ts";

const SHOT_TIMER_ID = "bow_shot";

/**
 * モス・トゥームの地下遺跡「ルイン・アーチャー」(moss_tomb_ruin_archer) の攻撃 AI。
 * - 石柱の間から推奨距離（12m 前後）を保ち、約 0.6 秒（12 tick）の構えのあとに回避可能な矢を放つ。
 * - 視線が通らないときは無理に撃たず接近し、近距離に詰められたときは軽く後退して間合いを取る。
 */
export default defineMob({
    id: "moss_tomb_ruin_archer",

    onStart(ctx) {
        return {
            state: {
                // 次の射撃開始を許可する tick（スポーン直後の即撃ちを防ぐため 16 tick 待つ）
                nextShotTick: ctx.tick + 16,
                // 弓を構えている終了予定 tick（この間は移動せず照準を維持する）
                aimUntilTick: 0,
            },
        };
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        // 調整用パラメータ（YAML の scriptParams で上書き可能）
        const activationRange = param.num(ctx.params, "activationRange", 16.0); // 弓を構え始める最大射程 (m)
        const preferredRange = param.num(ctx.params, "preferredRange", 12.0); // 維持したい理想の間合い (m)
        const retreatRange = param.num(ctx.params, "retreatRange", 5.5); // これより近いと距離を取る後退しきい値 (m)
        const castTimeTicks = param.int(ctx.params, "castTimeTicks", 12); // 構え時間 (12 tick = 0.6秒、回避の猶予)
        const cooldownTicks = param.int(ctx.params, "cooldownTicks", 36); // 発射後の再装填待ち (36 tick = 1.8秒)
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.30); // 位置取り時の移動速度

        const aimUntilTick = param.num(ctx.state, "aimUntilTick", 0);
        const nextShotTick = param.num(ctx.state, "nextShotTick", 0);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        // 予告の方向を維持し、横へ逃げた標的を追い直さない。
        if (ctx.tick < aimUntilTick) return {};

        // 視線が遮られている、または射程外なら距離を詰める
        if (!visible || dist > activationRange) {
            return {
                commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
            };
        }

        // 射撃可能タイミング: 12 tick 構えてから矢を放つ
        if (ctx.tick >= nextShotTick) {
            const aimPos = vec.addY(target.position, 1.0); // 発射予告の照準高さ（胴体付近）
            const aimDir = vec.toward(ctx.self.eyePosition, aimPos);
            // プレイヤー半幅 0.30m に YAML の追加半径を足し、予告と矢の判定を揃える。
            const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.20) + 0.30;
            const shot = { origin: ctx.self.eyePosition, direction: aimDir, range: 20, hitRadius }; // 索敵圏より少し遠くまで届く矢
            const nextState = {
                nextShotTick: ctx.tick + castTimeTicks + cooldownTicks,
                aimUntilTick: ctx.tick + castTimeTicks,
            };
            return {
                state: nextState,
                commands: [
                    cmd.lookAt({ position: aimPos }),
                    // 構え開始の合図音（少し低めのピッチで白骨の射手らしさを出す）
                    cmd.sound("minecraft:item.crossbow.loading_start", ctx.self.position, 0.8, 0.95),
                    // 矢の構えを視覚的に知らせる控えめな光粒（全クライアント共通）
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.forwardFrom(ctx.self.eyePosition, aimDir, 0.7),
                        rgb: [220, 235, 190],
                        size: 0.9,
                        count: 5,
                        spread: { x: 0.12, y: 0.12, z: 0.12 },
                        viewers: "all",
                    }),
                    ...prepareShot(ctx.self.position, shot, castTimeTicks, SHOT_TIMER_ID),
                ],
            };
        }

        // クールダウン中の間合い調整: 近すぎたら軽く後退、遠すぎたら推奨距離まで接近
        if (dist < retreatRange) {
            const away = vec.toward(target.position, ctx.self.position, true);
            return {
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.velocity({ x: away.x * 0.24, y: 0.0, z: away.z * 0.24 }),
                ],
            };
        }
        if (dist > preferredRange + 2.0) {
            return {
                commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed * 0.85 })],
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

        // YAML 定義の既定値（damageRatio: 0.85, projectileSpeed: 1.25）に揃える
        const damageRatio = param.num(ctx.params, "damageRatio", 0.85);
        const projectileSpeed = param.num(ctx.params, "projectileSpeed", 1.25);

        return {
            commands: [
                cmd.sound("minecraft:entity.arrow.shoot", ctx.self.position, 0.9, 0.95),
                // Java 版向けの発射フレア（翡翠パレットで遺跡の雰囲気を統一）
                vfx.shaderFlare(vec.forwardFrom(shot.origin, shot.direction, 0.5), vfx.PALETTE.JADE, 0.35, 0.85, 5, 1),
                cmd.projectile({
                    ...shot,
                    speed: projectileSpeed,
                    attack: "RANGED",
                    ratio: damageRatio,
                    itemModel: "minecraft:arrow", // 矢の 3D モデルを追従表示（itemModel 指定が必須）
                    material: "minecraft:arrow",
                    modelScale: 0.85,
                    trailParticle: "crit",
                    hitParticle: "crit",
                }),
            ],
        };
    },
});
