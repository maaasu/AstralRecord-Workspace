import { defineMob } from "@astralrecord/api";
import type { ScriptCommand, Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { circle, MELEE_TIMER, prepareMelee, resolveMelee } from "../shared/attack-preview.ts";

const MELEE_TICKS = 8; // 通常噛みつきの予備動作 (0.4秒)
const HOWL_TIMER = "hyena_howl_call";
const MAX_TOTAL_HOWLS = 2; // 1個体あたりの累計増援呼び上限（無限ファーム・スポナー枠圧迫を防止）

/**
 * アルネリア・サバンナ「サンド・ハイエナ」(arneria_sand_hyena) の攻撃 AI。
 * - フィールド敵として索敵 (13m) / 追尾解除 (18m) / 活動限界 (18m) を守る。
 * - 近接噛みつきで追い詰めつつ、HP が 70% 以下で視線が通ると遠吠えの予備動作（22 tick）の後に
 *   自身の足元へダスト・ジャッカルを増援召喚する（同時最大 2 体・個体あたり累計 2 回まで）。
 */
export default defineMob({
    id: "arneria_sand_hyena",

    onStart(ctx) {
        return {
            state: {
                homePos: ctx.self.position,
                engaged: false,
                returning: false,
                nextMeleeTick: ctx.tick + 14,
                nextHowlTick: ctx.tick + 30,
                busyUntilTick: 0,
                howlCount: 0,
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
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.30); // 移動速度 (MOVEMENT_SPEED 108 準拠)

        const distFromHome = vec.horizontalDistance(ctx.self.position, homePos);
        if (returning) {
            if (distFromHome <= 2.0) {
                return {
                    state: { ...ctx.state, returning: false, engaged: false, busyUntilTick: 0 },
                    commands: [cmd.cancelTimer(HOWL_TIMER), cmd.cancelTimer(MELEE_TIMER)],
                };
            }
            return { commands: [cmd.moveToward({ position: homePos, speed: moveSpeed })] };
        }

        if (distFromHome > leashRange) {
            return {
                state: { ...ctx.state, returning: true, engaged: false, busyUntilTick: 0 },
                commands: [
                    cmd.cancelTimer(HOWL_TIMER),
                    cmd.cancelTimer(MELEE_TIMER),
                    cmd.moveToward({ position: homePos, speed: moveSpeed }),
                ],
            };
        }

        const target = ctx.target;
        const dist = target?.distance ?? 99;
        const targetDistFromHome = target ? vec.horizontalDistance(target.position, homePos) : 99;
        const activeRange = engaged ? deaggroRange : aggroRange;

        // 遠吠え予備動作中であっても標的が離れたら即座に取り消し、無人フィールドへの増援湧きを防ぐ。
        if (!target || dist > activeRange || targetDistFromHome > leashRange) {
            const shouldReset = engaged || busyUntilTick > 0;
            const commands: ScriptCommand[] = [];
            if (shouldReset) {
                commands.push(cmd.cancelTimer(HOWL_TIMER), cmd.cancelTimer(MELEE_TIMER));
            }
            if (distFromHome > 2.0) commands.push(cmd.moveToward({ position: homePos, speed: moveSpeed }));
            return {
                ...(shouldReset ? { state: { ...ctx.state, engaged: false, busyUntilTick: 0 } } : {}),
                ...(commands.length > 0 ? { commands } : {}),
            };
        }

        if (ctx.tick < busyUntilTick) return {};

        const visible = target.visible !== false;
        const nextHowlTick = param.num(ctx.state, "nextHowlTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);
        const howlCount = param.int(ctx.state, "howlCount", 0);
        const hpRatio = ctx.self.maxHealth > 0 ? ctx.self.health / ctx.self.maxHealth : 1.0;
        const hpThreshold = param.num(ctx.params, "hpThreshold", 0.70); // 遠吠え開始 HP しきい値 (70%)
        const howlRange = param.num(ctx.params, "activationRange", 12.0); // 遠吠え発動距離 (m)
        const howlCastTicks = param.int(ctx.params, "castTimeTicks", 22); // 遠吠え予備動作 (1.1秒)
        const howlCooldown = param.int(ctx.params, "cooldownTicks", 160); // 遠吠えクールダウン (8秒)

        if (visible && howlCount < MAX_TOTAL_HOWLS && hpRatio <= hpThreshold && dist <= howlRange && ctx.tick >= nextHowlTick) {
            const origin = ctx.self.position;
            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    howlCount: howlCount + 1,
                    nextHowlTick: ctx.tick + howlCastTicks + howlCooldown,
                    busyUntilTick: ctx.tick + howlCastTicks + 6,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:entity.wolf.howl", origin, 1.05, 0.9),
                    circle(origin, 2.5, howlCastTicks, HOWL_TIMER),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.3),
                        radius: 2.2,
                        points: 16,
                        particle: "angry_villager",
                        viewers: "all",
                    }),
                    cmd.timer(HOWL_TIMER, howlCastTicks, { state: { origin } }),
                ],
            };
        }

        const meleeRange = param.num(ctx.params, "meleeRange", 2.3);
        if (visible && dist <= meleeRange && ctx.tick >= nextMeleeTick) {
            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    nextMeleeTick: ctx.tick + 30,
                    busyUntilTick: ctx.tick + MELEE_TICKS,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:entity.fox.aggro", ctx.self.position, 0.9, 0.85),
                    ...prepareMelee(
                        ctx.self.position,
                        meleeRange,
                        MELEE_TICKS,
                        cmd.damageEntity(target.id, "MELEE", 1.0, {
                            knockback: 0.28,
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
        if (ctx.timerId !== HOWL_TIMER) return {};

        // 壁めり込みや崖外湧きを防ぐため、現在ハイエナが立っている安全な足元へ増援を出す。
        const spawnPos = ctx.self.position;
        const maxCount = param.int(ctx.params, "maxCount", 2);

        return {
            commands: [
                cmd.sound("minecraft:entity.wolf.howl", spawnPos, 1.1, 1.1),
                vfx.shaderRing(vec.addY(spawnPos, 0.15), vfx.PALETTE.AMBER, 0.75, 4.0, 9),
                cmd.particle({
                    pattern: "dust",
                    origin: vec.addY(spawnPos, 0.5),
                    rgb: [215, 165, 105],
                    size: 1.3,
                    count: 14,
                    spread: { x: 0.6, y: 0.4, z: 0.6 },
                    viewers: "all",
                }),
                cmd.spawnMob("arneria_dust_jackal", spawnPos, maxCount),
            ],
        };
    },
});
