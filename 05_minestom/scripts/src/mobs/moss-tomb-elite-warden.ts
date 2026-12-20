import { defineMob } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { lane, MELEE_TIMER, prepareMelee, resolveMelee } from "../shared/attack-preview.ts";

const MELEE_TICKS = 8; // 重装番兵の振り下ろしに対する 0.4 秒の回避猶予。

/**
 * モス・トゥームの地下遺跡「[精鋭] 苔鎧の墓守番兵」(moss_tomb_elite_warden) の攻撃 AI。
 * - 近距離では重厚な近接攻撃（射程 2.5m・26 tick 間隔）で圧力をかける。
 * - 中距離（3.0m〜9.0m）で視線が通ると、約 1.3 秒（26 tick）身構えて進路を予告し、
 *   鋭い突進斬り（横回避可能）で踏み込む。
 */
export default defineMob({
    id: "moss_tomb_elite_warden",

    onStart(ctx) {
        return {
            state: {
                // 次の通常近接攻撃を許可する tick（開幕直後の即被弾を避けるため 14 tick 待つ）
                nextMeleeTick: ctx.tick + 14,
                // 次の突進開始を許可する tick（開幕の視認猶予として 24 tick 待つ）
                nextRushTick: ctx.tick + 24,
                // 突進の身構え・実行が終わるまでの拘束 tick（この間は通常移動・近接を止める）
                busyUntilTick: 0,
            },
        };
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        // 調整用パラメータ（YAML の scriptParams で上書き可能）
        const meleeRange = param.num(ctx.params, "meleeRange", 2.5); // 通常近接が届く距離 (m)
        const meleeIntervalTicks = param.int(ctx.params, "meleeIntervalTicks", 26); // 通常攻撃の間隔 (26 tick = 1.3秒、通常種よりやや速い)
        const rushMinRange = param.num(ctx.params, "rushMinRange", 3.0); // 突進を使い始める最小距離 (m)
        const rushMaxRange = param.num(ctx.params, "rushMaxRange", 9.0); // 突進を使い始める最大距離 (m)
        const rushCastTicks = param.int(ctx.params, "rushCastTicks", 26); // 身構え時間 (26 tick = 1.3秒、精鋭らしい鋭さ)
        const rushCooldownTicks = param.int(ctx.params, "rushCooldownTicks", 90); // 突進の再使用間隔 (90 tick = 4.5秒)
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.30); // 通常追跡時の移動速度

        const busyUntilTick = param.num(ctx.state, "busyUntilTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);
        const nextRushTick = param.num(ctx.state, "nextRushTick", 0);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        if (ctx.tick < busyUntilTick) {
            return {};
        }

        // 精鋭突進スキル: 進路を固定して矩形予告を出し、鋭く踏み込む
        if (visible && dist >= rushMinRange && dist <= rushMaxRange && ctx.tick >= nextRushTick) {
            const origin = ctx.self.position;
            const rushDir = vec.toward(origin, target.position, true);
            const rushLength = Math.max(4.5, Math.min(10.0, dist + 1.8)); // 標的の奥まで踏み込む距離 (m)
            const rushWidth = 2.0; // 巨躯に合わせた突進の当たり幅 (m)

            return {
                state: {
                    nextMeleeTick: ctx.tick + rushCastTicks + 14,
                    nextRushTick: ctx.tick + rushCastTicks + rushCooldownTicks,
                    busyUntilTick: ctx.tick + rushCastTicks + 10,
                },
                commands: [
                    cmd.lookAt({ position: vec.addY(target.position, 1.0) }),
                    // 重装ウィザースケルトンらしい低い威嚇音
                    cmd.sound("minecraft:entity.wither_skeleton.ambient", origin, 1.0, 0.72),
                    lane(origin, rushDir, rushLength, rushWidth, rushCastTicks, "elite_rush"),
                    // 全クライアント共通で足元に苔と黒煙の粒子を巻き上げ、溜めを明示する
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.6),
                        particle: "composter",
                        count: 12,
                        spread: { x: 0.5, y: 0.4, z: 0.5 },
                        speed: 0.04,
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.7),
                        particle: "smoke",
                        count: 8,
                        spread: { x: 0.4, y: 0.3, z: 0.4 },
                        speed: 0.03,
                        viewers: "all",
                    }),
                    cmd.timer("elite_rush", rushCastTicks, {
                        state: {
                            origin,
                            direction: rushDir,
                            length: rushLength,
                            width: rushWidth,
                        },
                    }),
                ],
            };
        }

        // 通常近接攻撃
        if (visible && dist <= meleeRange && ctx.tick >= nextMeleeTick) {
            return {
                state: {
                    ...ctx.state,
                    nextMeleeTick: ctx.tick + meleeIntervalTicks,
                    busyUntilTick: ctx.tick + MELEE_TICKS,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:entity.wither_skeleton.hurt", ctx.self.position, 0.75, 0.8),
                    ...prepareMelee(ctx.self.position, meleeRange, MELEE_TICKS, cmd.damageEntity(target.id, "MELEE", 1.05, {
                        knockback: 0.35, // 精鋭番兵らしい重めのノックバック
                        hitParticle: "crit",
                        hitSound: "minecraft:entity.player.hurt",
                    })),
                ],
            };
        }

        return {
            commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
        };
    },

    onTimer(ctx) {
        if (ctx.timerId === MELEE_TIMER) return resolveMelee(ctx);
        if (ctx.timerId !== "elite_rush") return {};

        const origin = (ctx.state.origin as { x: number; y: number; z: number } | undefined) ?? ctx.self.position;
        const direction = vec.normalize(
            (ctx.state.direction as { x: number; y: number; z: number } | undefined) ?? ctx.self.direction,
        );
        const length = param.num(ctx.state, "length", 7.0);
        const width = param.num(ctx.state, "width", 2.0);
        const rushSpeed = param.num(ctx.params, "speed", 1.15); // YAML 既定値に揃えた突進初速
        const damageRatio = param.num(ctx.params, "damageRatio", 1.05); // 精鋭突進のダメージ倍率
        const endPos = vec.forwardFrom(origin, direction, length, true);

        return {
            commands: [
                cmd.velocity({
                    x: direction.x * rushSpeed,
                    y: 0.14,
                    z: direction.z * rushSpeed,
                }),
                cmd.sound("minecraft:entity.ravager.roar", origin, 0.75, 1.1),
                cmd.sound("minecraft:block.moss.break", origin, 1.1, 0.7),
                // Java 版向けシェーダー波紋（琥珀パレットで精鋭の脅威を演出）
                vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.AMBER, 1.0, 3.2, 8),
                // 突進軌道に沿った苔＆黒煙パーティクル（全クライアント共通）
                cmd.particle({
                    pattern: "line",
                    origin: vec.addY(origin, 0.55),
                    end: vec.addY(endPos, 0.55),
                    particle: "composter",
                    spacing: 0.45,
                    viewers: "all",
                }),
                cmd.particle({
                    pattern: "line",
                    origin: vec.addY(origin, 0.8),
                    end: vec.addY(endPos, 0.8),
                    particle: "smoke",
                    spacing: 0.7,
                    viewers: "all",
                }),
                cmd.damageBox(origin, direction, length, width, "MELEE", damageRatio, {
                    height: 2.0,
                    knockback: 0.65,
                    hitParticle: "crit",
                    hitSound: "minecraft:entity.zombie.attack_wooden_door",
                }),
            ],
        };
    },
});
