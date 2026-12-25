import { defineMob } from "@astralrecord/api";
import type { ScriptCommand, Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { circle, MELEE_TIMER, prepareMelee, resolveMelee } from "../shared/attack-preview.ts";

const MELEE_TICKS = 9; // 通常打撃の予備動作 (0.45秒)
const GUARD_SLAM_TIMER = "dry_bone_slam";

/**
 * アルネリア・サバンナ「ドライ・ボーン」(arneria_dry_bone) の攻撃 AI。
 * - フィールド敵として索敵 (12m) / 追尾解除 (17m) / 活動限界 (17m) を守る。
 * - 厚い骨板を盾のように構えて 50 tick (2.5秒) の防御強化を発動し、24 tick (1.2秒) の溜め予告のあとに
 *   周囲半径 2.6m へ重い叩きつけ（115% 倍率）を繰り出す重装近接型。
 */
export default defineMob({
    id: "arneria_dry_bone",

    onStart(ctx) {
        return {
            state: {
                homePos: ctx.self.position,
                engaged: false,
                returning: false,
                nextMeleeTick: ctx.tick + 18,
                nextSlamTick: ctx.tick + 28,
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

        const aggroRange = param.num(ctx.params, "aggroRange", 12.0); // 索敵開始距離 (m)
        const deaggroRange = param.num(ctx.params, "deaggroRange", 17.0); // 追跡解除距離 (m)
        const leashRange = param.num(ctx.params, "leashRange", 17.0); // 活動限界半径 (m)
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.25); // 重装型の歩速 (MOVEMENT_SPEED 86 準拠)

        const distFromHome = vec.horizontalDistance(ctx.self.position, homePos);
        if (returning) {
            if (distFromHome <= 2.0) {
                return {
                    state: { ...ctx.state, returning: false, engaged: false, busyUntilTick: 0 },
                    commands: [cmd.cancelTimer(GUARD_SLAM_TIMER), cmd.cancelTimer(MELEE_TIMER)],
                };
            }
            return { commands: [cmd.moveToward({ position: homePos, speed: moveSpeed })] };
        }

        if (distFromHome > leashRange) {
            return {
                state: { ...ctx.state, returning: true, engaged: false, busyUntilTick: 0 },
                commands: [
                    cmd.cancelTimer(GUARD_SLAM_TIMER),
                    cmd.cancelTimer(MELEE_TIMER),
                    cmd.moveToward({ position: homePos, speed: moveSpeed }),
                ],
            };
        }

        const target = ctx.target;
        const dist = target?.distance ?? 99;
        const targetDistFromHome = target ? vec.horizontalDistance(target.position, homePos) : 99;
        const activeRange = engaged ? deaggroRange : aggroRange;

        // 防御叩きつけの溜め中であっても標的が離れたら即座に予告を取り消す。
        if (!target || dist > activeRange || targetDistFromHome > leashRange) {
            const shouldReset = engaged || busyUntilTick > 0;
            const commands: ScriptCommand[] = [];
            if (shouldReset) {
                commands.push(cmd.cancelTimer(GUARD_SLAM_TIMER), cmd.cancelTimer(MELEE_TIMER));
            }
            if (distFromHome > 2.0) commands.push(cmd.moveToward({ position: homePos, speed: moveSpeed }));
            return {
                ...(shouldReset ? { state: { ...ctx.state, engaged: false, busyUntilTick: 0 } } : {}),
                ...(commands.length > 0 ? { commands } : {}),
            };
        }

        if (ctx.tick < busyUntilTick) return {};

        const visible = target.visible !== false;
        const nextSlamTick = param.num(ctx.state, "nextSlamTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);
        const slamRange = param.num(ctx.params, "activationRange", 4.0); // 叩きつけ発動距離 (m)
        const slamCastTicks = param.int(ctx.params, "castTimeTicks", 24); // 溜め予告時間 (1.2秒)
        const slamCooldown = param.int(ctx.params, "cooldownTicks", 110); // 再使用間隔 (5.5秒)
        const guardDuration = param.int(ctx.params, "guardDurationTicks", 50); // 骨盾防御バフ時間 (2.5秒)
        const radius = param.num(ctx.params, "radius", 2.6); // 叩きつけ衝撃半径 (m)

        if (visible && dist <= slamRange && ctx.tick >= nextSlamTick) {
            const origin = ctx.self.position;
            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    nextSlamTick: ctx.tick + slamCastTicks + slamCooldown,
                    nextMeleeTick: ctx.tick + slamCastTicks + 20,
                    busyUntilTick: ctx.tick + slamCastTicks + 14, // 叩きつけ後 0.7秒の隙
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:item.shield.block", origin, 1.0, 0.85),
                    cmd.buffSelf("dry_bone_guard", guardDuration, [
                        { status: "DEFENSE", operation: "FLAT", value: 25 },
                        { status: "DAMAGE_REDUCTION_RATE", operation: "FLAT", value: 25 },
                    ]),
                    circle(origin, radius, slamCastTicks, GUARD_SLAM_TIMER),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.addY(origin, 0.9),
                        rgb: [240, 232, 210], // 日焼けした白骨色
                        size: 1.2,
                        count: 12,
                        spread: { x: 0.45, y: 0.45, z: 0.45 },
                        viewers: "all",
                    }),
                    cmd.timer(GUARD_SLAM_TIMER, slamCastTicks, { state: { origin, radius } }),
                ],
            };
        }

        const meleeRange = param.num(ctx.params, "meleeRange", 2.3);
        if (visible && dist <= meleeRange && ctx.tick >= nextMeleeTick) {
            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    nextMeleeTick: ctx.tick + 34,
                    busyUntilTick: ctx.tick + MELEE_TICKS,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:entity.skeleton.ambient", ctx.self.position, 0.8, 0.78),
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
        if (ctx.timerId !== GUARD_SLAM_TIMER) return {};

        const origin = (ctx.state.origin as Vec3 | undefined) ?? ctx.self.position;
        const radius = param.num(ctx.state, "radius", param.num(ctx.params, "radius", 2.6));
        const damageRatio = param.num(ctx.params, "damageRatio", 1.15); // 叩きつけ倍率 (115%)

        return {
            commands: [
                cmd.sound("minecraft:block.bone_block.break", origin, 1.1, 0.75),
                cmd.sound("minecraft:item.shield.block", origin, 0.85, 0.7),
                vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.AMBER, 0.85, radius * 2.0, 8),
                cmd.particle({
                    pattern: "ring",
                    origin: vec.addY(origin, 0.2),
                    radius,
                    points: 18,
                    particle: "crit",
                    viewers: "all",
                }),
                cmd.damageArea({
                    shape: "radius",
                    origin,
                    radius,
                    height: 1.5, // 段差 1.5m 超には当てない
                    attack: "MELEE",
                    ratio: damageRatio,
                    knockback: 0.45,
                    hitParticle: "crit",
                }),
            ],
        };
    },
});
