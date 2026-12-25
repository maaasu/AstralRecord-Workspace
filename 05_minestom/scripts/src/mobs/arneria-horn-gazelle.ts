import { defineMob } from "@astralrecord/api";
import type { ScriptCommand, Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { lane, MELEE_TIMER, prepareMelee, resolveMelee } from "../shared/attack-preview.ts";

const MELEE_TICKS = 8; // 近接角突きの予備動作 (0.4秒)
const CHARGE_TIMER = "gazelle_charge";

/**
 * アルネリア・サバンナ「ホーン・ガゼル」(arneria_horn_gazelle) の攻撃 AI。
 * - フィールド敵として索敵 (13m) / 追尾解除 (18m) / 活動限界 (18m) を守る。
 * - 距離 3.2m〜9.0m で視線が通ると、24 tick (1.2秒) 身構えて直線レーンを予告し、
 *   鋭い角を突き出して一直線に高速突進（120% 倍率）する。
 */
export default defineMob({
    id: "arneria_horn_gazelle",

    onStart(ctx) {
        return {
            state: {
                homePos: ctx.self.position,
                engaged: false,
                returning: false,
                nextMeleeTick: ctx.tick + 16,
                nextChargeTick: ctx.tick + 24, // 出現直後の即突進を防ぐ猶予
                busyUntilTick: 0,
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
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.31); // 軽快な走行速度 (MOVEMENT_SPEED 110 準拠)

        const distFromHome = vec.horizontalDistance(ctx.self.position, homePos);
        if (returning) {
            if (distFromHome <= 2.0) {
                return {
                    state: { ...ctx.state, returning: false, engaged: false, busyUntilTick: 0 },
                    commands: [cmd.cancelTimer(CHARGE_TIMER), cmd.cancelTimer(MELEE_TIMER)],
                };
            }
            return { commands: [cmd.moveToward({ position: homePos, speed: moveSpeed })] };
        }

        if (distFromHome > leashRange) {
            return {
                state: { ...ctx.state, returning: true, engaged: false, busyUntilTick: 0 },
                commands: [
                    cmd.cancelTimer(CHARGE_TIMER),
                    cmd.cancelTimer(MELEE_TIMER),
                    cmd.moveToward({ position: homePos, speed: moveSpeed }),
                ],
            };
        }

        const target = ctx.target;
        const dist = target?.distance ?? 99;
        const targetDistFromHome = target ? vec.horizontalDistance(target.position, homePos) : 99;
        const activeRange = engaged ? deaggroRange : aggroRange;

        // 突進溜め・通常攻撃中であっても標的が離れたら即座に予告を取り消す。
        if (!target || dist > activeRange || targetDistFromHome > leashRange) {
            const shouldReset = engaged || busyUntilTick > 0;
            const commands: ScriptCommand[] = [];
            if (shouldReset) {
                commands.push(cmd.cancelTimer(CHARGE_TIMER), cmd.cancelTimer(MELEE_TIMER));
            }
            if (distFromHome > 2.0) commands.push(cmd.moveToward({ position: homePos, speed: moveSpeed }));
            return {
                ...(shouldReset ? { state: { ...ctx.state, engaged: false, busyUntilTick: 0 } } : {}),
                ...(commands.length > 0 ? { commands } : {}),
            };
        }

        if (ctx.tick < busyUntilTick) return {};

        const visible = target.visible !== false;
        const nextChargeTick = param.num(ctx.state, "nextChargeTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);
        const chargeCastTicks = param.int(ctx.params, "castTimeTicks", 24); // 突進前の溜め (1.2秒)
        const chargeCooldown = param.int(ctx.params, "cooldownTicks", 96); // 突進クールダウン (4.8秒)
        const chargeMaxRange = param.num(ctx.params, "activationRange", 9.0); // 突進開始最大距離 (m)

        if (visible && dist >= 3.2 && dist <= chargeMaxRange && ctx.tick >= nextChargeTick) {
            const origin = ctx.self.position;
            const dir = vec.toward(origin, target.position, true);
            const length = Math.max(4.5, Math.min(9.5, dist + 1.8)); // 標的の少し先まで走り抜ける距離
            const width = 1.8; // 突進レーン当たり幅 (m)

            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    nextChargeTick: ctx.tick + chargeCastTicks + chargeCooldown,
                    nextMeleeTick: ctx.tick + chargeCastTicks + 18,
                    busyUntilTick: ctx.tick + chargeCastTicks + 14, // 突進直後に 0.7秒の硬直
                },
                commands: [
                    cmd.lookAt({ position: vec.addY(target.position, 1.0) }),
                    cmd.sound("minecraft:entity.goat.prepare_ram", origin, 1.0, 1.05),
                    lane(origin, dir, length, width, chargeCastTicks, CHARGE_TIMER),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.addY(origin, 0.35),
                        rgb: [220, 185, 130], // 砂塵の溜め粒子
                        size: 1.2,
                        count: 10,
                        spread: { x: 0.45, y: 0.2, z: 0.45 },
                        viewers: "all",
                    }),
                    cmd.timer(CHARGE_TIMER, chargeCastTicks, {
                        state: { origin, direction: dir, length, width },
                    }),
                ],
            };
        }

        const meleeRange = param.num(ctx.params, "meleeRange", 2.3);
        if (visible && dist <= meleeRange && ctx.tick >= nextMeleeTick) {
            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    nextMeleeTick: ctx.tick + 32,
                    busyUntilTick: ctx.tick + MELEE_TICKS,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:entity.goat.ambient", ctx.self.position, 0.8, 1.0),
                    ...prepareMelee(
                        ctx.self.position,
                        meleeRange,
                        MELEE_TICKS,
                        cmd.damageEntity(target.id, "MELEE", 1.0, {
                            knockback: 0.35,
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
        if (ctx.timerId === MELEE_TIMER) return resolveMelee(ctx);
        if (ctx.timerId !== CHARGE_TIMER) return {};

        const origin = (ctx.state.origin as Vec3 | undefined) ?? ctx.self.position;
        const direction = vec.normalize((ctx.state.direction as Vec3 | undefined) ?? ctx.self.direction);
        const length = param.num(ctx.state, "length", 7.0);
        const width = param.num(ctx.state, "width", 1.8);
        const speed = param.num(ctx.params, "speed", 1.18); // 直線突進の初速
        const damageRatio = param.num(ctx.params, "damageRatio", 1.20); // 突進ダメージ倍率 (120%)
        const endPos = vec.forwardFrom(origin, direction, length, true);

        return {
            commands: [
                cmd.velocity({ x: direction.x * speed, y: 0.14, z: direction.z * speed }),
                cmd.sound("minecraft:entity.goat.ram_impact", origin, 0.95, 1.0),
                vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.AMBER, 0.85, 2.6, 7),
                cmd.particle({
                    pattern: "line",
                    origin: vec.addY(origin, 0.5),
                    end: vec.addY(endPos, 0.5),
                    particle: "crit",
                    spacing: 0.5,
                    viewers: "all",
                }),
                cmd.damageBox(origin, direction, length, width, "MELEE", damageRatio, {
                    height: 1.8, // 段差 1.8m 超には当てない
                    knockback: 0.60,
                    hitParticle: "crit",
                    hitSound: "minecraft:entity.goat.ram_impact",
                }),
            ],
        };
    },
});
