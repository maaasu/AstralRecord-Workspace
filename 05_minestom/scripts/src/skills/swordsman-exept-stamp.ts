import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

// 滞空・急降下・着地の監視間隔（1 tick = 0.05秒ごとに同期判定して入力遅延を抑える）
const FLIGHT_POLL_TICKS = 1;
// 跳躍パケット反映を待つ上限（束縛や低天井で離陸できないまま同期監視が空回りするのを防ぐ）
const MAX_TAKEOFF_WAIT_TICKS = 12;
const DIVING_TAG = "exept_stamp_diving";
const SLOW_DEBUFF_ID = "debuff:swordsman_exept_stamp_slow";

/**
 * ソードマン Tier 1 スキル: エクゼプトスタンプ (swordsman_exept_stamp)
 * 前方へ大きく飛び上がり、空中でしゃがむ（スニーク）と急降下して地面を叩き潰す。
 * 着弾半径（Lv1: 1m 〜 Lv5: 5m）の敵へ近接ダメージ（110%〜150%）＋ 5 秒間の移動速度低下を与える。
 */
export default defineSkill({
    id: "swordsman_exept_stamp",
    onCast(ctx) {
        const radius = param.num(ctx.params, "radius", 1.0); // 着弾衝撃波半径 (Lv1: 1m 〜 Lv5: 5m)
        const damageRatio = param.num(ctx.params, "damageRatio", 1.1); // 近接ダメージ倍率 (Lv1: 110% 〜 Lv5: 150%)
        const slowPercent = param.num(ctx.params, "movementSpeedReduction", 10.0); // 移動速度低下率 (Lv1: 10% 〜 Lv5: 50%)
        const slowTicks = param.int(ctx.params, "movementSpeedDebuffDurationTicks", 100); // 移動速度低下持続 (5秒)
        const launchH = param.num(ctx.params, "launchHorizontalVelocity", 1.3); // 跳躍の水平速度
        const launchV = param.num(ctx.params, "launchVerticalVelocity", 1.05); // 跳躍の上昇速度
        const diveVelocity = param.num(ctx.params, "diveVelocity", 2.4); // 急降下時の下向き速度
        const maxFlightTicks = param.int(ctx.params, "maxFlightTicks", 100); // 最大滞空監視時間 (5秒)

        const feet = ctx.caster.position;
        const maxRuns = Math.max(4, Math.ceil(maxFlightTicks / FLIGHT_POLL_TICKS));

        return {
            accepted: true,
            commands: [
                cmd.clearTag({ key: DIVING_TAG }),
                // 前方上空へ大きく跳躍
                cmd.velocity({ forward: launchH, up: launchV }),
                cmd.sound("astralrecord:skill.swordsman_exept_stamp.leap", feet, 1.05, 1.0),
                // 踏み切り時の琥珀シェーダーリング＋土煙
                vfx.shaderRing(vec.addY(feet, 0.12), vfx.PALETTE.AMBER, 0.8, 2.8, 7),
                cmd.ringFx(vec.addY(feet, 0.15), 1.4, "cloud", 12),
                // 滞空中のスニーク急降下＆着地を毎 tick 同期監視（周囲探索を省いて軽量化）
                cmd.timer("stamp_flight", FLIGHT_POLL_TICKS, {
                    repeatTicks: FLIGHT_POLL_TICKS,
                    maxRuns,
                    sync: true,
                    includeNearby: false,
                    state: {
                        radius,
                        damageRatio,
                        slowPercent,
                        slowTicks,
                        diveVelocity,
                        maxFlightTicks,
                        leftGround: false,
                        takeoffWaitTicks: 0,
                        previousSneaking: ctx.caster.sneaking === true,
                    },
                }),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "stamp_flight") return {};

        const radius = param.num(ctx.state, "radius", 1.0);
        const damageRatio = param.num(ctx.state, "damageRatio", 1.1);
        const slowPercent = param.num(ctx.state, "slowPercent", 10.0);
        const slowTicks = param.int(ctx.state, "slowTicks", 100);
        const diveVelocity = param.num(ctx.state, "diveVelocity", 2.4);
        const maxFlightTicks = param.int(ctx.state, "maxFlightTicks", 100);
        const leftGround = ctx.state?.leftGround === true;
        const previousSneaking = ctx.state?.previousSneaking === true;

        const pos = ctx.caster.position;
        const isDiving = (ctx.caster.tags?.[DIVING_TAG] ?? 0) > 0;
        const onGround = ctx.caster.onGround === true;
        const sneaking = ctx.caster.sneaking === true;
        const baseState = { radius, damageRatio, slowPercent, slowTicks, diveVelocity, maxFlightTicks };

        // 0. 跳躍パケット反映前の地上判定で誤終了しないよう、離陸するまで待機する。
        // 離陸前に押されたスニーク（早押し）は維持し、地上スニークのまま発動したときだけ誤発動を防ぐ。
        if (!leftGround && onGround) {
            const takeoffWaitTicks = param.int(ctx.state, "takeoffWaitTicks", 0) + 1;
            if (takeoffWaitTicks >= MAX_TAKEOFF_WAIT_TICKS) {
                return {
                    commands: [
                        cmd.cancelTimer("stamp_flight"),
                        cmd.clearTag({ key: DIVING_TAG }),
                    ],
                };
            }
            return {
                state: {
                    ...baseState,
                    leftGround: false,
                    takeoffWaitTicks,
                    previousSneaking: previousSneaking && sneaking,
                },
            };
        }

        const nextState = { ...baseState, leftGround: true, previousSneaking: sneaking };

        // 1. 空中スニークの立ち上がりを検知したら即座に急降下を開始
        if (!onGround && sneaking && !previousSneaking && !isDiving) {
            return {
                state: nextState,
                commands: [
                    cmd.setTag({ key: DIVING_TAG, value: 1, durationTicks: maxFlightTicks }),
                    cmd.velocity({ x: 0, y: -diveVelocity, z: 0 }),
                    cmd.sound("astralrecord:skill.swordsman_exept_stamp.dive", pos, 1.1, 1.05),
                    vfx.shaderFlare(vec.addY(pos, 0.6), vfx.PALETTE.AMBER, 0.7, 1.8, 5, 1),
                    cmd.cloudFx(pos, "flame", 8, vec.of(0.35, 0.4, 0.35), 0.08),
                ],
            };
        }

        // 2. 急降下中にまだ空中なら落下トレイルを描画
        if (!onGround && isDiving) {
            return {
                state: nextState,
                commands: [
                    cmd.dust(vec.addY(pos, 0.6), [245, 148, 38], 1.15, 5, vec.of(0.3, 0.3, 0.3)),
                ],
            };
        }

        // 3. 着地したらタイマー終了（急降下着地なら叩き潰し発動、通常着地でも安全終了）
        if (onGround) {
            const commands: ScriptCommand[] = [
                cmd.cancelTimer("stamp_flight"),
                cmd.clearTag({ key: DIVING_TAG }),
            ];
            if (isDiving) {
                const effectiveRadius = Math.max(1.0, radius);
                commands.push(
                    cmd.sound("astralrecord:skill.swordsman_exept_stamp.impact", pos, 1.2, 0.92),
                    // 琥珀・紅蓮の 3D 重落下クレーター衝撃波ドーム＋水平シェーダーリング＋爆塵
                    ...vfx.groundShockwave({
                        origin: pos,
                        radius: Math.max(1.6, effectiveRadius),
                        model: "astralrecord:skill_swordsman_exept_stamp_crater",
                        palette: vfx.PALETTE.AMBER,
                        fallbackParticle: "explosion",
                    }),
                    vfx.shaderFlare(vec.addY(pos, 0.4), vfx.PALETTE.AMBER, 1.0, Math.max(2.6, effectiveRadius * 1.2), 7, 1),
                    cmd.cloudFx(vec.addY(pos, 0.35), "flame", 10, vec.of(effectiveRadius * 0.45, 0.25, effectiveRadius * 0.45), 0.09),
                    // 着弾範囲ダメージ
                    cmd.damageArea({
                        shape: "radius",
                        origin: pos,
                        radius: effectiveRadius,
                        height: 3.0,
                        maxTargets: 12,
                        requireLineOfSight: false,
                        attack: "MELEE",
                        element: "NONE",
                        ratio: damageRatio,
                        knockback: 0.45,
                        hitParticle: "crit",
                    }),
                    // 5 秒間の移動速度低下デバフ
                    cmd.debuffArea(pos, effectiveRadius, SLOW_DEBUFF_ID, slowTicks, [
                        { status: "MOVEMENT_SPEED", operation: "SCALAR", value: -(slowPercent / 100.0) },
                    ]),
                );
            }
            return { state: nextState, commands };
        }

        return { state: nextState };
    },
});
