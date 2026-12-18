import { defineMob } from "@astralrecord/api";
import type { Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * アルネリア草原「クレイ・センチネル」(arneria_clay_sentinel) の攻撃 AI。
 * - フィールド敵として出現地点を中心に索敵 (12m) / 追尾限界 (16m) を守る。
 * - 7m 以内で視線が通ると着地点を円で予告して跳び上がり、着地時に周囲へ叩きつけ (MELEE 115%) を行う。
 * - 着地直後は 24 tick (1.2秒) の隙を作り、プレイヤーが反撃しやすいリズムにする。
 * - 跳躍クールダウン中は近接攻撃 (射程 2.2m・36 tick 間隔) で戦う。
 */
export default defineMob({
    id: "arneria_clay_sentinel",

    onStart(ctx) {
        return {
            state: {
                // 出現地点（フィールドで離れすぎた際の帰還先）
                homePos: ctx.self.position,
                // 交戦中フラグ（索敵 12m で交戦開始、16m 超で解除するヒステリシス用）
                engaged: false,
                // リーシュ超過による帰還中フラグ（出現地点付近に戻るまで再交戦しない）
                returning: false,
                // 次に跳躍着地を使える tick（開幕直後の即跳躍を避けるため 20 tick 待つ）
                nextLeapTick: ctx.tick + 20,
                // 次に通常近接攻撃できる tick
                nextMeleeTick: ctx.tick + 16,
                // 溜め・跳躍・着地後硬直が終わる tick（この間は移動・通常攻撃を止める）
                busyUntilTick: 0,
            },
        };
    },

    onDamaged(ctx) {
        // リーシュ超過による帰還中は再交戦しない（境界での往復を防ぐ）
        if (param.bool(ctx.state, "returning", false)) return {};
        // 遠距離攻撃などで被弾したときも交戦状態へ入り反撃・追跡する
        return {
            state: {
                ...ctx.state,
                engaged: true,
            },
        };
    },

    onThink(ctx) {
        const homePos = (ctx.state.homePos as Vec3 | undefined) ?? ctx.self.position;
        const engaged = param.bool(ctx.state, "engaged", false);
        const returning = param.bool(ctx.state, "returning", false);
        const busyUntilTick = param.num(ctx.state, "busyUntilTick", 0);

        // 跳躍の溜め・滞空・着地直後の硬直中は行動を止める（「降りた直後は次の攻撃まで間がある」仕様）
        if (ctx.tick < busyUntilTick) {
            return {};
        }

        // YAML の targeting / combat 定義に揃えた調整パラメータ
        const aggroRange = param.num(ctx.params, "aggroRange", 12.0); // 索敵開始距離 (m)
        const deaggroRange = param.num(ctx.params, "deaggroRange", 16.0); // 追跡解除距離 (m)
        const leashRange = param.num(ctx.params, "leashRange", 16.0); // 出現地点からの最大活動半径 (m)
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.24); // 粘土の番兵らしい重厚な歩速

        const distFromHome = vec.horizontalDistance(ctx.self.position, homePos);

        // リーシュ超過による帰還中: 出現地点付近 (2.0m 以内) に戻るまで標的を無視して戻り続ける
        if (returning) {
            if (distFromHome <= 2.0) {
                return { state: { ...ctx.state, returning: false, engaged: false } };
            }
            return {
                commands: [cmd.moveToward({ position: homePos, speed: moveSpeed })],
            };
        }

        // 自身が活動半径を超えたら帰還モードへ移行する
        if (distFromHome > leashRange) {
            return {
                state: { ...ctx.state, returning: true, engaged: false },
                commands: [cmd.moveToward({ position: homePos, speed: moveSpeed })],
            };
        }

        const target = ctx.target;
        const dist = target?.distance ?? 99;
        const targetDistFromHome = target ? vec.horizontalDistance(target.position, homePos) : 99;
        const activeRange = engaged ? deaggroRange : aggroRange;

        // 標的がいない／索敵範囲外／活動半径外なら交戦を解除し、出現地点付近へ戻る
        if (!target || dist > activeRange || targetDistFromHome > leashRange) {
            if (distFromHome > 2.0) {
                return {
                    state: { ...ctx.state, engaged: false },
                    commands: [cmd.moveToward({ position: homePos, speed: moveSpeed })],
                };
            }
            return engaged ? { state: { ...ctx.state, engaged: false } } : {};
        }

        const visible = target.visible !== false;
        const nextLeapTick = param.num(ctx.state, "nextLeapTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);

        // 跳躍着地パラメータ（YAML: activationRange 7, cooldownTicks 100, castTimeTicks 20, radius 2.0, damageRatio 1.15）
        const leapRange = param.num(ctx.params, "activationRange", 7.0);
        const leapCastTicks = param.int(ctx.params, "castTimeTicks", 20); // 着地予告から跳び上がるまでの溜め (1.0秒)
        const leapAirTicks = 14; // 滞空時間 (0.7秒、旧実装準拠)
        const leapRecoveryTicks = 24; // 着地直後の硬直時間 (1.2秒、反撃の隙)
        const leapCooldownTicks = param.int(ctx.params, "cooldownTicks", 100); // 再使用間隔 (5.0秒)
        const leapRadius = param.num(ctx.params, "radius", 2.0); // 着地衝撃の半径 (m)

        // 1. 跳躍着地: 7m 以内・視線あり・クールダウン明けで発動
        if (visible && dist <= leapRange && ctx.tick >= nextLeapTick) {
            const landing = target.position; // 開始時の標的足元を着地点として固定（歩いて円外へ回避可能）
            const totalWarningTicks = leapCastTicks + leapAirTicks;
            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    busyUntilTick: ctx.tick + totalWarningTicks + leapRecoveryTicks,
                    nextLeapTick: ctx.tick + totalWarningTicks + leapCooldownTicks,
                    nextMeleeTick: ctx.tick + totalWarningTicks + leapRecoveryTicks,
                },
                commands: [
                    cmd.lookAt({ position: vec.addY(landing, 1.0) }),
                    // 着地点決定の砂利・土音
                    cmd.sound("minecraft:block.gravel.place", landing, 0.85, 0.75),
                    // 溜め〜着地までの全期間、着地点を琥珀色の円テレグラフで予告する
                    cmd.telegraph({
                        shape: "circle",
                        origin: landing,
                        radius: leapRadius,
                        durationTicks: totalWarningTicks,
                        particle: "dust",
                        rgb: [210, 145, 75],
                    }),
                    // 踏み切り前の足元に粘土の砂埃を舞わせる（全クライアント共通）
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.addY(ctx.self.position, 0.35),
                        rgb: [185, 130, 80],
                        size: 1.1,
                        count: 8,
                        spread: { x: 0.4, y: 0.2, z: 0.4 },
                        viewers: "all",
                    }),
                    // 20 tick 後に跳躍開始、34 tick 後に着地衝撃を実行する
                    ...cmd.timeline([
                        {
                            timerId: "leap_launch",
                            delayTicks: leapCastTicks,
                            state: { landing },
                        },
                        {
                            timerId: "leap_impact",
                            delayTicks: totalWarningTicks,
                            state: { landing, radius: leapRadius },
                        },
                    ]),
                ],
            };
        }

        // 2. 通常近接攻撃: 跳躍クールダウン中、射程 2.2m 以内・視線ありで 36 tick ごとに打撃
        const meleeRange = param.num(ctx.params, "meleeRange", 2.2);
        const meleeInterval = param.int(ctx.params, "meleeIntervalTicks", 36);
        if (visible && dist <= meleeRange && ctx.tick >= nextMeleeTick) {
            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    nextMeleeTick: ctx.tick + meleeInterval,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:entity.husk.ambient", ctx.self.position, 0.75, 0.85),
                    cmd.damageEntity(target.id, "MELEE", 1.0, {
                        knockback: 0.25,
                        hitParticle: "crit",
                        hitSound: "minecraft:entity.player.hurt",
                    }),
                ],
            };
        }

        // 3. 追跡移動
        return {
            state: engaged ? ctx.state : { ...ctx.state, engaged: true },
            commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
        };
    },

    onTimer(ctx) {
        const landing = (ctx.state.landing as Vec3 | undefined) ?? ctx.self.position;

        // 跳躍開始: 予告した着地点へ向かって放物線を描くように跳び上がる
        if (ctx.timerId === "leap_launch") {
            const origin = ctx.self.position;
            const horizDist = vec.horizontalDistance(origin, landing);
            const dir = vec.toward(origin, landing, true);
            // 14 tick 滞空で着地点へ届く目安の水平速度（近すぎる場合は控えめ、最大 0.75）
            const horizSpeed = Math.min(0.75, Math.max(0.12, horizDist / 11.0));
            return {
                commands: [
                    cmd.lookAt({ position: vec.addY(landing, 1.0) }),
                    cmd.sound("minecraft:entity.iron_golem.damage", origin, 0.7, 1.25),
                    cmd.velocity({
                        x: dir.x * horizSpeed,
                        y: 0.56, // 粘土の番兵が弧を描いて跳び上がる上向き初速
                        z: dir.z * horizSpeed,
                    }),
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.2),
                        particle: "crit",
                        count: 8,
                        spread: { x: 0.35, y: 0.15, z: 0.35 },
                        speed: 0.05,
                        viewers: "all",
                    }),
                ],
            };
        }

        // 着地衝撃: 着地点へ位置を合わせて周囲半径 2.0m へ叩きつけダメージ
        if (ctx.timerId === "leap_impact") {
            const radius = param.num(ctx.state, "radius", param.num(ctx.params, "radius", 2.0));
            const damageRatio = param.num(ctx.params, "damageRatio", 1.15); // YAML 既定倍率 115%
            return {
                commands: [
                    cmd.teleport(landing),
                    cmd.sound("minecraft:block.stone.break", landing, 1.15, 0.8),
                    cmd.sound("minecraft:entity.iron_golem.damage", landing, 0.8, 0.65),
                    // Java 版向けの琥珀色シェーダー波紋リング
                    vfx.shaderRing(vec.addY(landing, 0.12), vfx.PALETTE.AMBER, 0.8, radius * 2.1, 8),
                    // 全クライアント向けの着地リング＆砂埃パーティクル
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(landing, 0.2),
                        radius,
                        points: 18,
                        particle: "crit",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.addY(landing, 0.45),
                        rgb: [195, 140, 85],
                        size: 1.3,
                        count: 14,
                        spread: { x: 0.8, y: 0.35, z: 0.8 },
                        viewers: "all",
                    }),
                    cmd.damageArea({
                        shape: "radius",
                        origin: landing,
                        radius,
                        height: 1.5, // 段差 1.5m 超には当てない
                        attack: "MELEE",
                        ratio: damageRatio,
                        knockback: 0.35,
                        hitParticle: "crit",
                    }),
                ],
            };
        }

        return {};
    },
});
