import { defineMob } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { lane, MELEE_TIMER, prepareMelee, resolveMelee } from "../shared/attack-preview.ts";

const MELEE_TICKS = 8; // 追い立てる通常打撃にも 0.4 秒の回避猶予を設ける。

/**
 * モス・トゥームの地下遺跡「モス・ラッシャー」(moss_tomb_moss_rusher) の攻撃 AI。
 * - 通常時は近接攻撃（射程 2.2m・30 tick 間隔）で追い立てる。
 * - 距離 2.8m〜8.0m で視線が通ると、約 1.5 秒（30 tick）身構えて進路を予告し、
 *   狙った位置へ向かって一直線に突進する（横へ避けられる仕様）。
 */
export default defineMob({
    id: "moss_tomb_moss_rusher",

    onStart(ctx) {
        return {
            state: {
                // 次の通常近接攻撃を許可する tick
                nextMeleeTick: ctx.tick + 16,
                // 次の突進開始を許可する tick（開幕直後の理不尽な即突進を避けるため 28 tick 待つ）
                nextRushTick: ctx.tick + 28,
                // 突進の身構え・実行が終わるまでの拘束 tick（この間は通常移動・近接攻撃を止める）
                busyUntilTick: 0,
            },
        };
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        // 調整用パラメータ（YAML の scriptParams で上書き可能）
        const meleeRange = param.num(ctx.params, "meleeRange", 2.3); // 通常近接攻撃が届く距離 (m)
        const meleeIntervalTicks = param.int(ctx.params, "meleeIntervalTicks", 30); // 通常攻撃の間隔 (30 tick = 1.5秒)
        const rushMinRange = param.num(ctx.params, "rushMinRange", 2.8); // 突進を使い始める最小距離 (m)
        const rushMaxRange = param.num(ctx.params, "rushMaxRange", 8.0); // 突進を使い始める最大距離 (m)
        const rushCastTicks = param.int(ctx.params, "rushCastTicks", 30); // 身構え時間 (30 tick = 1.5秒、説明文準拠)
        const rushCooldownTicks = param.int(ctx.params, "rushCooldownTicks", 100); // 突進の再使用間隔 (100 tick = 5.0秒)
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.28); // 通常追跡時の移動速度

        const busyUntilTick = param.num(ctx.state, "busyUntilTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);
        const nextRushTick = param.num(ctx.state, "nextRushTick", 0);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        // 突進の身構え中・突進直後は余計な移動や通常攻撃を行わない
        if (ctx.tick < busyUntilTick) {
            return {};
        }

        // 突進スキル: 中距離で視線が通っていれば、開始時の向きと距離を固定して身構える
        if (visible && dist >= rushMinRange && dist <= rushMaxRange && ctx.tick >= nextRushTick) {
            const origin = ctx.self.position;
            const rushDir = vec.toward(origin, target.position, true);
            // 標的の少し先まで走り抜ける距離（最小 4.0m、最大 9.0m）
            const rushLength = Math.max(4.0, Math.min(9.0, dist + 1.5));
            const rushWidth = 1.8; // 突進の当たり幅 (m)

            return {
                state: {
                    nextMeleeTick: ctx.tick + rushCastTicks + 16,
                    nextRushTick: ctx.tick + rushCastTicks + rushCooldownTicks,
                    busyUntilTick: ctx.tick + rushCastTicks + 10,
                },
                commands: [
                    cmd.lookAt({ position: vec.addY(target.position, 1.0) }),
                    // 身構えの合図音（ハスクの低いうなり声）
                    cmd.sound("minecraft:entity.husk.ambient", origin, 0.95, 0.75),
                    // 突進進路を 1.5 秒間、地面の矩形テレグラフで予告する
                    lane(origin, rushDir, rushLength, rushWidth, rushCastTicks, "moss_rush"),
                    // 足元に苔の粒子を巻き上げて溜め動作を分かりやすくする（全クライアント共通）
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.5),
                        particle: "composter",
                        count: 10,
                        spread: { x: 0.45, y: 0.35, z: 0.45 },
                        speed: 0.04,
                        viewers: "all",
                    }),
                    cmd.timer("moss_rush", rushCastTicks, {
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

        // 通常近接攻撃: 射程内で視線が通っていれば 30 tick 間隔で殴る
        if (visible && dist <= meleeRange && ctx.tick >= nextMeleeTick) {
            return {
                state: {
                    ...ctx.state,
                    nextMeleeTick: ctx.tick + meleeIntervalTicks,
                    busyUntilTick: ctx.tick + MELEE_TICKS,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:entity.husk.ambient", ctx.self.position, 0.75, 1.05),
                    ...prepareMelee(ctx.self.position, meleeRange, MELEE_TICKS, cmd.damageEntity(target.id, "MELEE", 1.0, {
                        knockback: 0.25,
                        hitParticle: "crit",
                        hitSound: "minecraft:entity.player.hurt",
                    })),
                ],
            };
        }

        // 非攻撃時は標的へ接近する
        return {
            commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
        };
    },

    onTimer(ctx) {
        if (ctx.timerId === MELEE_TIMER) return resolveMelee(ctx);
        if (ctx.timerId !== "moss_rush") return {};

        const origin = (ctx.state.origin as { x: number; y: number; z: number } | undefined) ?? ctx.self.position;
        const direction = vec.normalize(
            (ctx.state.direction as { x: number; y: number; z: number } | undefined) ?? ctx.self.direction,
        );
        const length = param.num(ctx.state, "length", 6.5);
        const width = param.num(ctx.state, "width", 1.8);

        // YAML 定義の既定値（speed: 1.10, damageRatio: 0.90）に揃える
        const rushSpeed = param.num(ctx.params, "speed", 1.10);
        const damageRatio = param.num(ctx.params, "damageRatio", 0.90);
        const endPos = vec.forwardFrom(origin, direction, length, true);

        return {
            commands: [
                // 固定した方向へ一直線に突進する速度を与える
                cmd.velocity({
                    x: direction.x * rushSpeed,
                    y: 0.14,
                    z: direction.z * rushSpeed,
                }),
                cmd.sound("minecraft:entity.ravager.roar", origin, 0.65, 1.25),
                cmd.sound("minecraft:block.moss.break", origin, 1.1, 0.75),
                // Java 版向けの翡翠シェーダー波紋（突進の踏み切り位置）
                vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.JADE, 0.9, 2.8, 7),
                // 突進軌道に沿って苔パーティクルを走らせる（全クライアント共通）
                cmd.particle({
                    pattern: "line",
                    origin: vec.addY(origin, 0.5),
                    end: vec.addY(endPos, 0.5),
                    particle: "composter",
                    spacing: 0.45,
                    viewers: "all",
                }),
                // 予告した直線レーン上の対象へ近接ダメージと押し出しを与える
                cmd.damageBox(origin, direction, length, width, "MELEE", damageRatio, {
                    height: 1.8, // 段差 1.8m 超には当てない
                    knockback: 0.55,
                    hitParticle: "crit",
                    hitSound: "minecraft:entity.zombie.attack_wooden_door",
                }),
            ],
        };
    },
});
