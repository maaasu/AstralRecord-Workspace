import { defineMob } from "@astralrecord/api";
import type { ScriptCommand, Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { MELEE_TIMER, prepareMelee, resolveMelee } from "../shared/attack-preview.ts";

const MELEE_TICKS = 7; // 噛みつきの予備動作（0.35秒、YAML の castTimeTicks: 7 と一致）

/**
 * アルネリア・サバンナ「ダスト・ジャッカル」(arneria_dust_jackal) の攻撃 AI。
 * - フィールド敵として出現地点を中心に索敵 (13m) / 追尾解除 (18m) / 活動限界 (18m) を守る。
 * - 素早く接近して噛みつき（7 tick 予告、105% 倍率）を行った直後、斜め後方へ短くステップ離脱する
 *   ヒット＆アウェイ型のリズムで戦う。
 */
export default defineMob({
    id: "arneria_dust_jackal",

    onStart(ctx) {
        return {
            state: {
                homePos: ctx.self.position,
                engaged: false,
                returning: false,
                nextBiteTick: ctx.tick + 12, // スポーン直後の即攻撃を防ぐ猶予
                busyUntilTick: 0,
                retreatUntilTick: 0,
                retreatPos: null as Vec3 | null,
                strafeSign: 1,
            },
        };
    },

    onDamaged(ctx) {
        if (param.bool(ctx.state, "returning", false)) return {};
        return { state: { ...ctx.state, engaged: true } };
    },

    onThink(ctx) {
        const homePos = (ctx.state.homePos as Vec3 | undefined) ?? ctx.self.position;
        const engaged = param.bool(ctx.state, "engaged", false);
        const returning = param.bool(ctx.state, "returning", false);
        const busyUntilTick = param.num(ctx.state, "busyUntilTick", 0);

        const aggroRange = param.num(ctx.params, "aggroRange", 13.0); // 索敵開始距離 (m)
        const deaggroRange = param.num(ctx.params, "deaggroRange", 18.0); // 追跡解除距離 (m)
        const leashRange = param.num(ctx.params, "leashRange", 18.0); // 活動限界半径 (m)
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.34); // 敏捷な狼型の移動速度 (MOVEMENT_SPEED 118 準拠)

        const distFromHome = vec.horizontalDistance(ctx.self.position, homePos);
        if (returning) {
            if (distFromHome <= 2.0) {
                return {
                    state: {
                        ...ctx.state,
                        returning: false,
                        engaged: false,
                        busyUntilTick: 0,
                        retreatUntilTick: 0,
                        retreatPos: null,
                    },
                    commands: [cmd.cancelTimer(MELEE_TIMER)],
                };
            }
            return { commands: [cmd.moveToward({ position: homePos, speed: moveSpeed })] };
        }

        if (distFromHome > leashRange) {
            return {
                state: {
                    ...ctx.state,
                    returning: true,
                    engaged: false,
                    busyUntilTick: 0,
                    retreatUntilTick: 0,
                    retreatPos: null,
                },
                commands: [cmd.cancelTimer(MELEE_TIMER), cmd.moveToward({ position: homePos, speed: moveSpeed })],
            };
        }

        const target = ctx.target;
        const dist = target?.distance ?? 99;
        const targetDistFromHome = target ? vec.horizontalDistance(target.position, homePos) : 99;
        const activeRange = engaged ? deaggroRange : aggroRange;

        // 詠唱・予備動作中であっても標的が離れたら即座に予告を取り消し、帰り際の不意打ちを防ぐ。
        if (!target || dist > activeRange || targetDistFromHome > leashRange) {
            const shouldReset = engaged || busyUntilTick > 0;
            const commands: ScriptCommand[] = [];
            if (shouldReset) commands.push(cmd.cancelTimer(MELEE_TIMER));
            if (distFromHome > 2.0) commands.push(cmd.moveToward({ position: homePos, speed: moveSpeed }));
            return {
                ...(shouldReset
                    ? {
                          state: {
                              ...ctx.state,
                              engaged: false,
                              busyUntilTick: 0,
                              retreatUntilTick: 0,
                              retreatPos: null,
                          },
                      }
                    : {}),
                ...(commands.length > 0 ? { commands } : {}),
            };
        }

        if (ctx.tick < busyUntilTick) return {};

        // 噛みつき直後の離脱ステップ中
        const retreatUntilTick = param.num(ctx.state, "retreatUntilTick", 0);
        const retreatPos = ctx.state.retreatPos as Vec3 | null | undefined;
        if (ctx.tick < retreatUntilTick && retreatPos) {
            if (vec.horizontalDistance(ctx.self.position, retreatPos) <= 1.2) {
                return {
                    state: { ...ctx.state, retreatUntilTick: 0, retreatPos: null },
                    commands: [cmd.lookAt({ targetId: target.id })],
                };
            }
            return {
                commands: [
                    cmd.moveToward({ position: retreatPos, speed: moveSpeed * 1.05 }),
                    cmd.lookAt({ targetId: target.id }),
                ],
            };
        }

        const visible = target.visible !== false;
        const nextBiteTick = param.num(ctx.state, "nextBiteTick", 0);
        const biteRange = param.num(ctx.params, "activationRange", 2.3); // 噛みつき発動距離 (m)
        const biteCooldown = param.int(ctx.params, "cooldownTicks", 42); // 再噛みつき間隔 (2.1秒)
        const damageRatio = param.num(ctx.params, "damageRatio", 1.05); // 噛みつきダメージ倍率 (105%)
        const retreatDist = param.num(ctx.params, "retreatDistance", 4.5); // 離脱ステップ距離 (m)

        if (visible && dist <= biteRange && ctx.tick >= nextBiteTick) {
            const away = vec.toward(target.position, ctx.self.position, true);
            const strafeSign = param.num(ctx.state, "strafeSign", 1) >= 0 ? 1 : -1;
            const side = { x: -away.z * strafeSign, y: 0, z: away.x * strafeSign };
            const stepDir = vec.normalize({ x: away.x * 0.8 + side.x * 0.6, y: 0, z: away.z * 0.8 + side.z * 0.6 });
            const candidateRetreat = vec.add(ctx.self.position, vec.mul(stepDir, retreatDist));
            const nextRetreatPos =
                vec.horizontalDistance(candidateRetreat, homePos) <= leashRange - 1.0 ? candidateRetreat : null;

            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    nextBiteTick: ctx.tick + biteCooldown,
                    busyUntilTick: ctx.tick + MELEE_TICKS,
                    retreatUntilTick: nextRetreatPos ? ctx.tick + MELEE_TICKS + 18 : 0, // 噛みつき後 0.9秒離脱
                    retreatPos: nextRetreatPos,
                    strafeSign: -strafeSign,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:entity.wolf.growl", ctx.self.position, 0.85, 1.15),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.addY(ctx.self.position, 0.4),
                        rgb: [210, 170, 115], // サバンナの砂埃色
                        size: 1.0,
                        count: 8,
                        spread: { x: 0.35, y: 0.2, z: 0.35 },
                        viewers: "all",
                    }),
                    ...prepareMelee(
                        ctx.self.position,
                        biteRange,
                        MELEE_TICKS,
                        cmd.damageEntity(target.id, "MELEE", damageRatio, {
                            knockback: 0.25,
                            hitParticle: "crit",
                            hitSound: "minecraft:entity.player.hurt",
                        }),
                    ),
                ],
            };
        }

        return {
            state: engaged ? ctx.state : { ...ctx.state, engaged: true },
            commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
        };
    },

    onTimer(ctx) {
        if (ctx.timerId === MELEE_TIMER) {
            const res = resolveMelee(ctx);
            return {
                ...res,
                commands: [
                    ...(res.commands ?? []),
                    vfx.shaderFlare(vec.addY(ctx.self.position, 0.6), vfx.PALETTE.AMBER, 0.3, 0.75, 4, 1),
                ],
            };
        }
        return {};
    },
});
