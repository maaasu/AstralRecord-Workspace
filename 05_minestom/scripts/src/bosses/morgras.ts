import { defineBoss } from "@astralrecord/api";
import type { DisplayKeyframe, EntitySnapshot, ScriptCommand, Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";
import { areaDamageFromState, prepareAreaAttack } from "../shared/attack-preview.ts";
import type { AttackAreaSpec } from "../shared/attack-preview.ts";

/**
 * モス・トゥームの地下遺跡ボス「苔骸の墓守 モルグラス」(morgras) のリメイク版戦闘 AI。
 *
 * 1. 専用関節モデルアニメーション（Java 版）
 *    - バニラゾンビの描画・発光枠を Java 閲覧者ごとに隠し、`astralrecord:midgard_moss_zombie` を足元追従で表示する。
 *    - 移動距離に応じた 16 段階の歩行サイクル（walk_a / walk_b）で手足を個別に動かし、
 *      技の予告〜着弾〜復帰には raise / slam / roar の中間フレームと脚の踏ん張り姿勢を連動させる。
 *    - 被弾時は 4 tick の赤いフラッシュテクスチャを重ねる。
 *    - 統合版閲覧者には元エンティティと分かりやすいパーティクル予告を維持する。
 *
 * 2. 回避可能な攻撃範囲とシェーダー当たり判定表示の一元化（ボス部屋 15×15〜21×21 基準）
 *    - すべての攻撃技で `prepareAreaAttack` を使い、当たり判定の定義と同一形状の床テレグラフ（充填＋シェーダー発光警告）を一体生成する。
 *    - 通常近接: 射程 2.2m・32 tick 間隔（10 tick の振り上げ予兆＋扇形テレグラフ付き）
 *    - 苔腕の叩きつけ (moss_slam): 前方 70°・半径 3.0m 扇形 / 予告 34t
 *    - 這い根の地割れ (root_lane): 長さ 9.5m・幅 1.5m 直線 / 予告 34t
 *    - 苔胞子だまり (spore_pool): 標的足元 半径 1.8m 円 / 予告 34t
 *    - 墓守の棘輪 (briar_ring): 内径 2.5m〜外径 4.8m 帯 / 予告 40t
 *    - 苔むす地鳴り (moss_quake, P2): 周囲 半径 3.4m 円 / 予告 44t
 *    - 墓守の安息陣 (spore_ritual, HP30% 1回限定): 3 波の安全床避難ギミック（ボス位置は安全地帯にならない）
 *
 * 3. リソースパック演出の全面活用（Java 版専用 3D モデル + コアシェーダー VFX）
 *    - warning_ring / warning_spore / warning_vine / impact_spikes / impact_spores（各 4 フレーム）
 *    - morgras_refuge_tile / morgras_refuge_lantern / morgras_refuge_ward（HP30% 安息陣）
 *    ※ ボス HP バーは挑戦側（ChallengeBossHealth）が一元管理するため、スクリプトでは二重表示しない。
 */

type SkillKey = "moss_slam" | "root_lane" | "spore_pool" | "briar_ring" | "moss_quake";

const SKILL_ORDER: readonly SkillKey[] = [
    "moss_slam",
    "root_lane",
    "spore_pool",
    "briar_ring",
    "moss_quake",
];

// 戦闘モデルの共通定義（1 歩行周期 2.4m、左右各 8 段階の歩行フレーム、被弾赤点滅 4 tick）
const BODY_MODEL = "astralrecord:midgard_moss_zombie";

// 墓守の安息陣（HP 30% で一度だけ発動）の基本定数
const RITUAL_TOTAL_WAVES = 3;
const RITUAL_WAVE_WARNING_TICKS = 56; // 2.8 秒: 部屋端からでも安全床へ間に合う猶予
const RITUAL_SAFE_RADIUS = 2.6; // 安全床の半径（5 タイル十字 + 外周の余裕）
const RITUAL_MAX_DANGER_RADIUS = 18.0; // 最大 21×21 部屋の対角隅まで覆い、安全床外への逃避抜け穴を防ぐ半径
const RITUAL_MIN_DIST_FROM_BOSS = RITUAL_SAFE_RADIUS + 1.2; // ボス位置が安全地帯に入らない最小離隔 (3.8m)
const RITUAL_RING_OFFSET = 4.2; // 部屋中央から安全床候補を並べる半径（最小 15×15 部屋でも壁から余裕あり）
const RITUAL_MAX_FROM_SPAWN = 4.4; // 最小 15×15 部屋でも安全床（半径 2.6m）が壁へめり込まない最大距離

// 各技の調整済み寸法・予告時間定数
const MELEE_WARNING_TICKS = 10; // 通常近接の振り上げ猶予
const MELEE_CONE_RADIUS = 2.5;
const MELEE_CONE_ANGLE = 75;

const SLAM_RADIUS = 3.0;
const SLAM_ANGLE = 70;
const SLAM_WARNING_TICKS = 34;

const LANE_LENGTH = 9.5;
const LANE_WIDTH = 1.5;
const LANE_WARNING_TICKS = 34;

const SPORE_RADIUS = 1.8;
const SPORE_WARNING_TICKS = 34;

const RING_INNER = 2.5;
const RING_OUTER = 4.8;
const RING_WARNING_TICKS = 40;

const QUAKE_RADIUS = 3.4;
const QUAKE_WARNING_TICKS = 44;

export default defineBoss({
    id: "morgras",

    onStart(ctx) {
        return {
            phase: 1,
            state: {
                // ボス部屋中央の基準位置と床高さ（安息陣の安全床を部屋内へ収める基準）
                spawnOrigin: ctx.self.position,
                // 次にスキルを発動できる最短 tick（開幕直後は 34 tick 猶予を置く）
                nextSkillTick: ctx.tick + 34,
                // 次に通常近接攻撃できる tick
                nextMeleeTick: ctx.tick + 24,
                // 技の予告〜硬直が終わる tick（この間は追跡と通常攻撃を止める）
                busyUntilTick: 0,
                // HP 30% 墓守の安息陣の実行管理（1 戦闘につき 1 回限定）
                ritualActive: false,
                ritualDone: false,
                // 次に優先して判定する技の巡回インデックス (0..4)
                cursor: 0,
                // 各技の個別クールダウン終了 tick
                cd_moss_slam: 0,
                cd_root_lane: 0,
                cd_spore_pool: 0,
                cd_briar_ring: 0,
                cd_moss_quake: 0,
            },
            commands: [
                // Java 版専用: 通常ゾンビの動きを置き換え、四肢が個別に動く関節モデルを足元へ追従させる
                cmd.entityModel({
                    itemModel: BODY_MODEL,
                    animated: true,
                    mode: "animated",
                    viewers: "java",
                    hideBaseForJava: true,
                    cycleBlocks: 2.4,
                    gaitLevels: 8,
                    walkForwardKey: "walk_a",
                    walkBackwardKey: "walk_b",
                    hurtFlashTicks: 4,
                    poses: {
                        raise: { frames: 9, curve: "raise" },
                        slam: { frames: 5, curve: "slam" },
                        roar: { frames: 3, curve: "roar" },
                    },
                }),
                cmd.title("苔骸の墓守 モルグラス", "モス・トゥームの地下遺跡の番人", { stayTicks: 34 }),
                cmd.sound("minecraft:entity.zombie.ambient", ctx.self.position, 1.0, 0.55),
                // 開幕の苔の予告輪と胞子（全クライアントに存在感を示す）
                animatedEffect({
                    itemModel: "astralrecord:midgard_moss_zombie_warning_ring",
                    origin: vec.addY(ctx.self.position, 0.06),
                    scale: { x: 4.8, y: 0.9, z: 4.8 },
                    durationTicks: 24,
                    impact: false,
                }),
                cmd.particle({
                    pattern: "ring",
                    origin: vec.addY(ctx.self.position, 0.25),
                    radius: 2.6,
                    points: 18,
                    particle: "composter",
                    viewers: "all",
                }),
            ],
        };
    },

    onHealthChanged(ctx) {
        const ritualActive = param.bool(ctx.state, "ritualActive", false);
        const ritualDone = param.bool(ctx.state, "ritualDone", false);

        // HP 30% 以下で一度だけ「墓守の安息陣」を開始する（無敵化して 3 波の回避フェーズへ）
        if (!ritualDone && !ritualActive && ctx.healthRatio <= 0.30) {
            const spawnOrigin = (ctx.state.spawnOrigin as Vec3 | undefined) ?? ctx.self.position;
            // ボスの現在位置を除外し、部屋内の別地点へ安全床を配置する
            const safeCenter = pickRefugeCenter(1, spawnOrigin, ctx.self.position, null, ctx.nearbyPlayers);
            return {
                phase: 3,
                state: {
                    ...ctx.state,
                    spawnOrigin,
                    ritualActive: true,
                    ritualWave: 1,
                    ritualSafeCenter: safeCenter,
                    // 進行中の他スキル硬直を上書きし、安息陣中は追跡・通常攻撃を止める
                    busyUntilTick: ctx.tick + RITUAL_WAVE_WARNING_TICKS * RITUAL_TOTAL_WAVES + 60,
                    nextSkillTick: ctx.tick + RITUAL_WAVE_WARNING_TICKS * RITUAL_TOTAL_WAVES + 80,
                },
                commands: [
                    // 安息陣へ強制移行する際、直前に予約していた通常攻撃やスキル着弾・予告をキャンセルする
                    cmd.cancelTimer("melee_hit"),
                    cmd.cancelTimer("moss_slam"),
                    cmd.cancelTimer("root_lane"),
                    cmd.cancelTimer("spore_pool"),
                    cmd.cancelTimer("briar_ring"),
                    cmd.cancelTimer("moss_quake"),
                    cmd.setPhase(3),
                    cmd.setImmune(true),
                    cmd.entityPose("roar", RITUAL_WAVE_WARNING_TICKS),
                    cmd.title("墓守の安息陣", "墓火の灯る苔石へ急げ！ (1/3)", { stayTicks: 38 }),
                    cmd.actionBar("安息の苔石の上へ避難しろ！", { radius: 40 }),
                    cmd.sound("minecraft:entity.zombie_villager.converted", ctx.self.position, 1.0, 0.55),
                    cmd.sound("minecraft:block.soul_soil.break", safeCenter, 1.1, 0.7),
                    cmd.sound("minecraft:block.lantern.place", safeCenter, 1.0, 0.65),
                    ...refugeSanctuaryCommands(safeCenter, RITUAL_WAVE_WARNING_TICKS),
                    ...prepareRitualWave(safeCenter, 1, spawnOrigin),
                ],
            };
        }

        // 安息陣中はフェーズ 2 遷移などの二重発火を行わない
        if (ritualActive) {
            return {};
        }

        // HP 50% 以下でフェーズ 2 へ移行し、「苔むす地鳴り」を解放する
        if (ctx.phase === 1 && ctx.healthRatio <= 0.50) {
            return {
                phase: 2,
                state: {
                    ...ctx.state,
                    cursor: SKILL_ORDER.indexOf("moss_quake"),
                },
                commands: [
                    cmd.setPhase(2),
                    cmd.entityPose("roar", 28),
                    cmd.title("苔むす地鳴り", "遺跡の根がうねり始めた…", { stayTicks: 32 }),
                    cmd.sound("minecraft:entity.zombie_villager.converted", ctx.self.position, 1.0, 0.55),
                    vfx.shaderRing(vec.addY(ctx.self.position, 0.14), vfx.PALETTE.JADE, 1.2, 5.2, 10),
                    cmd.particle({
                        pattern: "helix",
                        origin: ctx.self.position,
                        radius: 1.8,
                        height: 3.0,
                        particle: "composter",
                        turns: 2,
                        points: 24,
                        viewers: "all",
                    }),
                ],
            };
        }

        return {};
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

        // 安息陣中はその場で咆哮し、移動・通常攻撃を行わない
        if (param.bool(ctx.state, "ritualActive", false)) {
            return {
                commands: [cmd.lookAt({ targetId: target.id })],
            };
        }

        const busyUntilTick = param.num(ctx.state, "busyUntilTick", 0);
        // 予告〜着弾硬直中は通常移動・通常攻撃を止めて回避の公平性を保つ
        if (ctx.tick < busyUntilTick) {
            return {};
        }

        const nextSkillTick = param.num(ctx.state, "nextSkillTick", 0);
        const nextMeleeTick = param.num(ctx.state, "nextMeleeTick", 0);
        const cursor = param.int(ctx.state, "cursor", 0);
        const dist = target.distance ?? 99;
        const visible = target.visible !== false;

        // 12m 以内かつ共通インターバル経過後に、現在の距離・条件を満たす技を巡回選択する
        if (dist <= 12.0 && ctx.tick >= nextSkillTick) {
            for (let offset = 0; offset < SKILL_ORDER.length; offset++) {
                const idx = (cursor + offset) % SKILL_ORDER.length;
                const skill = SKILL_ORDER[idx];
                const cdUntil = param.num(ctx.state, `cd_${skill}`, 0);
                if (ctx.tick < cdUntil) continue;

                const plan = tryStartSkill(skill, ctx.phase, ctx.self.position, target.position, dist, visible);
                if (!plan) continue;

                return {
                    state: {
                        ...ctx.state,
                        cursor: (idx + 1) % SKILL_ORDER.length,
                        busyUntilTick: ctx.tick + plan.warningTicks + 10,
                        // 技の連続発動で回避不能にならないよう、着弾後に最低 30 tick の間を置く
                        nextSkillTick: ctx.tick + plan.warningTicks + 30,
                        nextMeleeTick: ctx.tick + plan.warningTicks + 22,
                        [`cd_${skill}`]: ctx.tick + plan.warningTicks + plan.cooldownTicks,
                    },
                    commands: plan.commands,
                };
            }
        }

        // 通常近接攻撃（射程 2.2m・32 tick 間隔）: 10 tick の振り上げ予兆＋扇形シェーダー予告付き
        const meleeRange = param.num(ctx.params, "meleeRange", 2.2);
        const meleeInterval = param.int(ctx.params, "meleeIntervalTicks", 32);
        if (visible && dist <= meleeRange && ctx.tick >= nextMeleeTick) {
            const facing = vec.toward(ctx.self.position, target.position, true);
            const meleeArea: AttackAreaSpec = {
                shape: "cone",
                origin: ctx.self.position,
                direction: facing,
                radius: MELEE_CONE_RADIUS,
                angle: MELEE_CONE_ANGLE,
                height: 1.5,
            };
            return {
                state: {
                    ...ctx.state,
                    busyUntilTick: ctx.tick + 16,
                    nextMeleeTick: ctx.tick + meleeInterval,
                },
                commands: [
                    cmd.lookAt({ position: vec.addY(target.position, 1.0) }),
                    cmd.entityPose("raise", MELEE_WARNING_TICKS),
                    cmd.sound("minecraft:entity.zombie.ambient", ctx.self.position, 0.8, 0.65),
                    ...prepareAreaAttack({
                        timerId: "melee_hit",
                        area: meleeArea,
                        warningTicks: MELEE_WARNING_TICKS,
                        damage: {
                            attack: "MELEE",
                            ratio: 0.95,
                            knockback: 0.22,
                            hitParticle: "crit",
                            hitSound: "minecraft:entity.player.hurt",
                        },
                    }),
                ],
            };
        }

        // 非攻撃時はプレイヤーを追跡する（フェーズ 2 以降はわずかに積極的、歩行サイクルが距離に応じて再生される）
        const moveSpeed = ctx.phase >= 2 ? 0.29 : 0.25;
        return {
            commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
        };
    },

    onTimer(ctx) {
        const origin = (ctx.state.origin as Vec3 | undefined) ?? ctx.self.position;
        const direction = vec.normalize((ctx.state.direction as Vec3 | undefined) ?? ctx.self.direction);

        // 通常近接攻撃の着弾（振り下ろし姿勢に切り替え、予告と同じ前方扇形判定でダメージ）
        if (ctx.timerId === "melee_hit") {
            return {
                commands: [
                    cmd.entityPose("slam", 12),
                    cmd.sound("minecraft:block.moss.break", origin, 0.9, 0.75),
                    cmd.particle({
                        pattern: "arc",
                        origin: vec.addY(origin, 0.9),
                        direction,
                        radius: 2.0,
                        startAngle: -32,
                        endAngle: 32,
                        points: 8,
                        particle: "composter",
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        // 1. 苔腕の叩きつけ: 前方 70°・半径 3.0m 扇形、近接 75% + 軽い押し出し
        if (ctx.timerId === "moss_slam") {
            const spikePositions = coneSpikePoints(origin, direction, SLAM_RADIUS, SLAM_ANGLE);
            return {
                commands: [
                    cmd.entityPose("slam", 16),
                    cmd.sound("minecraft:entity.zombie.attack_wooden_door", origin, 0.9, 0.7),
                    cmd.sound("minecraft:block.moss.break", origin, 1.2, 0.6),
                    vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.JADE, 1.0, SLAM_RADIUS * 1.9, 8),
                    // 扇形の内側 5 か所に苔の棘が連続的に突き出す（Java 版専用 3D モデル）
                    ...spikePositions.map(pos =>
                        animatedEffect({
                            itemModel: "astralrecord:midgard_moss_zombie_impact_spikes",
                            origin: vec.addY(pos, 0.04),
                            scale: { x: 1.15, y: 1.15, z: 1.15 },
                            durationTicks: 14,
                            impact: true,
                        }),
                    ),
                    cmd.particle({
                        pattern: "arc",
                        origin: vec.addY(origin, 0.3),
                        direction,
                        radius: SLAM_RADIUS * 0.88,
                        startAngle: -SLAM_ANGLE / 2,
                        endAngle: SLAM_ANGLE / 2,
                        points: 12,
                        particle: "composter",
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        // 2. 這い根の地割れ: 長さ 9.5m・幅 1.5m 直線、近接 55% + 順次突き出す棘の波
        if (ctx.timerId === "root_lane") {
            const endPos = vec.forwardFrom(origin, direction, LANE_LENGTH, true);
            const laneSteps = [1.8, 3.6, 5.4, 7.2, 8.8];
            return {
                commands: [
                    cmd.entityPose("slam", 16),
                    cmd.sound("minecraft:entity.zombie.attack_wooden_door", origin, 0.9, 0.7),
                    cmd.sound("minecraft:block.rooted_dirt.break", origin, 1.2, 0.6),
                    vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.JADE, 0.8, 2.4, 7),
                    cmd.particle({
                        pattern: "line",
                        origin: vec.addY(origin, 0.25),
                        end: vec.addY(endPos, 0.25),
                        particle: "composter",
                        spacing: 0.55,
                        viewers: "all",
                    }),
                    // 根が前へ走る見た目を表現するため、棘の 3D モデルをわずかに時間差で噴出させる
                    ...laneSteps.flatMap((dist, index) => {
                        const pos = vec.forwardFrom(origin, direction, dist, true);
                        if (index === 0) {
                            return [
                                animatedEffect({
                                    itemModel: "astralrecord:midgard_moss_zombie_impact_spikes",
                                    origin: vec.addY(pos, 0.04),
                                    scale: { x: 1.2, y: 1.1, z: 1.2 },
                                    durationTicks: 14,
                                    impact: true,
                                }),
                            ];
                        }
                        return [
                            cmd.timer(`lane_spike_${index}`, index * 2, {
                                state: { pos, yaw: vec.yawFromDirection(direction) },
                            }),
                        ];
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        if ((ctx.timerId ?? "").startsWith("lane_spike_")) {
            const pos = (ctx.state.pos as Vec3 | undefined) ?? ctx.self.position;
            const yaw = param.num(ctx.state, "yaw", 0);
            return {
                commands: [
                    animatedEffect({
                        itemModel: "astralrecord:midgard_moss_zombie_impact_spikes",
                        origin: vec.addY(pos, 0.04),
                        yaw,
                        scale: { x: 1.2, y: 1.15, z: 1.2 },
                        durationTicks: 12,
                        impact: true,
                    }),
                    cmd.sound("minecraft:block.rooted_dirt.break", pos, 0.6, 0.8),
                ],
            };
        }

        // 3. 苔胞子だまり: 標的足元 半径 1.8m 円、魔法 55% + 短い毒
        if (ctx.timerId === "spore_pool") {
            return {
                commands: [
                    cmd.sound("minecraft:block.slime_block.break", origin, 0.9, 0.9),
                    animatedEffect({
                        itemModel: "astralrecord:midgard_moss_zombie_impact_spores",
                        origin: vec.addY(origin, 0.06),
                        scale: { x: SPORE_RADIUS * 2.0, y: 1.2, z: SPORE_RADIUS * 2.0 },
                        durationTicks: 16,
                        impact: true,
                    }),
                    vfx.shaderFlare(vec.addY(origin, 0.4), vfx.PALETTE.JADE, 0.9, SPORE_RADIUS * 1.6, 7),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.2),
                        radius: SPORE_RADIUS,
                        points: 16,
                        particle: "spore_blossom_air",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.55),
                        particle: "composter",
                        count: 10,
                        spread: { x: 0.6, y: 0.4, z: 0.6 },
                        speed: 0.05,
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                    cmd.conditionArea(origin, SPORE_RADIUS, "POISON", 36, {
                        power: 0.6,
                        chance: 100,
                        attack: "MAGIC",
                    }),
                ],
            };
        }

        // 4. 墓守の棘輪: 内径 2.5m〜外径 4.8m ドーナツリング、近接 60%（内側も外側も明確に逃げられる）
        if (ctx.timerId === "briar_ring") {
            const midRadius = (RING_INNER + RING_OUTER) * 0.5;
            const ringSpikes = vec.ringPoints(origin, midRadius, 8, 22.5);
            return {
                commands: [
                    cmd.sound("minecraft:block.moss.break", origin, 1.15, 0.6),
                    cmd.sound("minecraft:block.azalea_leaves.break", origin, 1.1, 0.7),
                    vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.JADE, RING_INNER * 2.0, RING_OUTER * 2.0, 9),
                    ...ringSpikes.map(pos =>
                        animatedEffect({
                            itemModel: "astralrecord:midgard_moss_zombie_impact_spikes",
                            origin: vec.addY(pos, 0.04),
                            scale: { x: 1.25, y: 1.2, z: 1.25 },
                            durationTicks: 14,
                            impact: true,
                        }),
                    ),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.25),
                        radius: RING_OUTER,
                        points: 26,
                        particle: "composter",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.25),
                        radius: RING_INNER,
                        points: 16,
                        particle: "spore_blossom_air",
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        // 5. 苔むす地鳴り: 周囲 半径 3.4m 円、近接 85% + 押し出し
        if (ctx.timerId === "moss_quake") {
            const spikeRing = vec.ringPoints(origin, QUAKE_RADIUS * 0.68, 6);
            return {
                commands: [
                    cmd.entityPose("slam", 20),
                    cmd.sound("minecraft:entity.generic.explode", origin, 0.7, 0.6),
                    cmd.sound("minecraft:block.moss.break", origin, 1.4, 0.5),
                    vfx.shaderRing(vec.addY(origin, 0.14), vfx.PALETTE.AMBER, 1.0, QUAKE_RADIUS * 2.05, 9),
                    animatedEffect({
                        itemModel: "astralrecord:midgard_moss_zombie_impact_spikes",
                        origin: vec.addY(origin, 0.04),
                        scale: { x: 1.6, y: 1.45, z: 1.6 },
                        durationTicks: 16,
                        impact: true,
                    }),
                    ...spikeRing.map(pos =>
                        animatedEffect({
                            itemModel: "astralrecord:midgard_moss_zombie_impact_spikes",
                            origin: vec.addY(pos, 0.04),
                            scale: { x: 1.25, y: 1.2, z: 1.25 },
                            durationTicks: 14,
                            impact: true,
                        }),
                    ),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.25),
                        radius: QUAKE_RADIUS,
                        points: 24,
                        particle: "composter",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.4),
                        particle: "crit",
                        count: 12,
                        spread: { x: 1.2, y: 0.4, z: 1.2 },
                        speed: 0.08,
                        viewers: "all",
                    }),
                    ...areaDamageFromState(ctx),
                ],
            };
        }

        // 6. 墓守の安息陣（HP 30%）: 着弾判定 → 護り壁の展開 → 次波 or 終了
        if (ctx.timerId === "ritual_impact") {
            const safeCenter = (ctx.state.safeCenter as Vec3 | undefined) ?? origin;
            const spawnOrigin = (ctx.state.spawnOrigin as Vec3 | undefined) ?? ctx.self.position;
            const wave = param.int(ctx.state, "wave", 1);
            const impactCmds: ScriptCommand[] = [
                cmd.sound("minecraft:block.rooted_dirt.break", safeCenter, 1.25, 0.6),
                cmd.sound("minecraft:block.moss.break", safeCenter, 1.2, 0.55),
                ...refugeImpactCommands(safeCenter),
                // 安全床（半径 2.6m）の外側〜18.0m に胞子ダメージ（予告リングと完全一致）
                ...areaDamageFromState(ctx),
            ];

            if (wave >= RITUAL_TOTAL_WAVES) {
                return {
                    commands: [
                        ...impactCmds,
                        cmd.timer("ritual_finish", 14),
                    ],
                };
            }

            const nextWave = wave + 1;
            const nextSafe = pickRefugeCenter(nextWave, spawnOrigin, ctx.self.position, safeCenter, ctx.nearbyPlayers);
            return {
                commands: [
                    ...impactCmds,
                    cmd.timer("ritual_next", 12, {
                        state: { safeCenter: nextSafe, wave: nextWave, spawnOrigin },
                    }),
                ],
            };
        }

        if (ctx.timerId === "ritual_next") {
            const spawnOrigin = (ctx.state.spawnOrigin as Vec3 | undefined) ?? ctx.self.position;
            const wave = param.int(ctx.state, "wave", 2);
            const safeCenter = (ctx.state.safeCenter as Vec3 | undefined)
                ?? pickRefugeCenter(wave, spawnOrigin, ctx.self.position, null, ctx.nearbyPlayers);
            return {
                commands: [
                    cmd.entityPose("roar", RITUAL_WAVE_WARNING_TICKS),
                    cmd.actionBar(`墓守の安息陣 (${wave}/${RITUAL_TOTAL_WAVES})！次の墓火の苔石へ移動しろ！`, { radius: 40 }),
                    cmd.sound("minecraft:block.soul_soil.break", safeCenter, 1.0, 0.7),
                    cmd.sound("minecraft:block.lantern.place", safeCenter, 0.9, 0.65),
                    ...refugeSanctuaryCommands(safeCenter, RITUAL_WAVE_WARNING_TICKS),
                    ...prepareRitualWave(safeCenter, wave, spawnOrigin),
                ],
            };
        }

        if (ctx.timerId === "ritual_finish") {
            return {
                state: {
                    ...ctx.state,
                    ritualActive: false,
                    ritualDone: true,
                    busyUntilTick: ctx.tick + 12,
                    nextSkillTick: ctx.tick + 32,
                    nextMeleeTick: ctx.tick + 24,
                },
                commands: [
                    cmd.setImmune(false),
                    cmd.actionBar("墓火が消えた！攻撃の好機だ！", { radius: 40 }),
                    cmd.sound("minecraft:block.candle.extinguish", ctx.self.position, 1.0, 0.7),
                    cmd.sound("minecraft:block.rooted_dirt.break", ctx.self.position, 0.9, 0.65),
                    vfx.shaderRing(vec.addY(ctx.self.position, 0.14), vfx.PALETTE.JADE, 1.0, 4.8, 9),
                ],
            };
        }

        return {};
    },

    onEnd() {
        return {
            commands: [cmd.setImmune(false)],
        };
    },
});

interface SkillStartPlan {
    readonly warningTicks: number;
    readonly cooldownTicks: number;
    readonly commands: ScriptCommand[];
}

/** 安息陣 1 波分の危険帯（安全床の外側〜18.0m）の予告表示と着弾判定を一体生成する。 */
function prepareRitualWave(safeCenter: Vec3, wave: number, spawnOrigin: Vec3): ScriptCommand[] {
    const dangerArea: AttackAreaSpec = {
        shape: "ring",
        origin: safeCenter,
        innerRadius: RITUAL_SAFE_RADIUS,
        outerRadius: RITUAL_MAX_DANGER_RADIUS,
        height: 2.2,
    };
    return prepareAreaAttack({
        timerId: "ritual_impact",
        area: dangerArea,
        warningTicks: RITUAL_WAVE_WARNING_TICKS,
        damage: {
            attack: "MAGIC",
            ratio: 0.65,
            hitParticle: "spore_blossom_air",
        },
        state: { safeCenter, wave, spawnOrigin },
    });
}

/**
 * 技ごとの発動条件を確認し、関節ポーズ・3D 予告モデル・当たり判定＋シェーダー予告・着弾タイマーを組み立てる。
 */
function tryStartSkill(
    skill: SkillKey,
    phase: number,
    selfPos: Vec3,
    targetPos: Vec3,
    dist: number,
    visible: boolean,
): SkillStartPlan | null {
    const facing = vec.toward(selfPos, targetPos, true);

    if (skill === "moss_slam") {
        if (dist > SLAM_RADIUS + 0.3) return null;
        const leftDir = vec.rotateY(facing, -SLAM_ANGLE / 2);
        const rightDir = vec.rotateY(facing, SLAM_ANGLE / 2);
        const leftEnd = vec.forwardFrom(selfPos, leftDir, SLAM_RADIUS, true);
        const rightEnd = vec.forwardFrom(selfPos, rightDir, SLAM_RADIUS, true);
        const arcPoints = [
            leftEnd,
            vec.forwardFrom(selfPos, vec.rotateY(facing, -SLAM_ANGLE / 6), SLAM_RADIUS, true),
            vec.forwardFrom(selfPos, vec.rotateY(facing, SLAM_ANGLE / 6), SLAM_RADIUS, true),
            rightEnd,
        ];
        const slamArea: AttackAreaSpec = {
            shape: "cone",
            origin: selfPos,
            direction: facing,
            radius: SLAM_RADIUS,
            angle: SLAM_ANGLE,
            height: 1.5,
        };
        return {
            warningTicks: SLAM_WARNING_TICKS,
            cooldownTicks: 135,
            commands: [
                cmd.lookAt({ position: vec.addY(targetPos, 1.0) }),
                cmd.entityPose("raise", SLAM_WARNING_TICKS),
                cmd.sound("minecraft:entity.zombie.ambient", selfPos, 1.0, 0.6),
                // 扇形の左右の縁と先端の弧を這う苔の帯（warning_vine）で正確になぞる
                vineStrip(selfPos, leftEnd, 0.55, 0.9, SLAM_WARNING_TICKS),
                vineStrip(selfPos, rightEnd, 0.55, 0.9, SLAM_WARNING_TICKS),
                vineStrip(arcPoints[0], arcPoints[1], 0.5, 0.9, SLAM_WARNING_TICKS),
                vineStrip(arcPoints[1], arcPoints[2], 0.5, 0.9, SLAM_WARNING_TICKS),
                vineStrip(arcPoints[2], arcPoints[3], 0.5, 0.9, SLAM_WARNING_TICKS),
                ...prepareAreaAttack({
                    timerId: "moss_slam",
                    area: slamArea,
                    warningTicks: SLAM_WARNING_TICKS,
                    damage: {
                        attack: "MELEE",
                        ratio: 0.75,
                        knockback: 0.30,
                        hitParticle: "crit",
                    },
                    preview: { rgb: [90, 190, 75] },
                }),
            ],
        };
    }

    if (skill === "root_lane") {
        if (!visible || dist > LANE_LENGTH + 1.0 || dist < 1.2) return null;
        const laneEnd = vec.forwardFrom(selfPos, facing, LANE_LENGTH, true);
        const laneArea: AttackAreaSpec = {
            shape: "box",
            origin: selfPos,
            direction: facing,
            length: LANE_LENGTH,
            width: LANE_WIDTH,
            height: 1.5,
        };
        return {
            warningTicks: LANE_WARNING_TICKS,
            cooldownTicks: 125,
            commands: [
                cmd.lookAt({ position: vec.addY(targetPos, 1.0) }),
                cmd.entityPose("raise", LANE_WARNING_TICKS),
                cmd.sound("minecraft:block.rooted_dirt.break", selfPos, 1.1, 0.65),
                // 直線判定（長さ 9.5m × 幅 1.5m）にぴったり合わせた這い根の予告帯
                vineStrip(selfPos, laneEnd, LANE_WIDTH, 1.0, LANE_WARNING_TICKS),
                ...prepareAreaAttack({
                    timerId: "root_lane",
                    area: laneArea,
                    warningTicks: LANE_WARNING_TICKS,
                    damage: {
                        attack: "MELEE",
                        ratio: 0.55,
                        hitParticle: "crit",
                    },
                    preview: { rgb: [105, 175, 70] },
                }),
            ],
        };
    }

    if (skill === "spore_pool") {
        if (!visible || dist < 3.2 || dist > 12.0) return null;
        const sporeArea: AttackAreaSpec = {
            shape: "circle",
            origin: targetPos,
            radius: SPORE_RADIUS,
            height: 1.5,
        };
        return {
            warningTicks: SPORE_WARNING_TICKS,
            cooldownTicks: 180,
            commands: [
                cmd.lookAt({ position: vec.addY(targetPos, 1.0) }),
                cmd.entityPose("roar", SPORE_WARNING_TICKS),
                cmd.sound("minecraft:entity.zombie.ambient", selfPos, 1.0, 0.8),
                cmd.sound("minecraft:block.fungus.place", targetPos, 0.9, 0.65),
                // 胞子が舞う 4 フレームアニメーションの 3D 予告輪（直径 = 半径 × 2）
                animatedEffect({
                    itemModel: "astralrecord:midgard_moss_zombie_warning_spore",
                    origin: vec.addY(targetPos, 0.06),
                    scale: { x: SPORE_RADIUS * 2.0, y: 1.0, z: SPORE_RADIUS * 2.0 },
                    durationTicks: SPORE_WARNING_TICKS,
                    impact: false,
                }),
                ...prepareAreaAttack({
                    timerId: "spore_pool",
                    area: sporeArea,
                    warningTicks: SPORE_WARNING_TICKS,
                    damage: {
                        attack: "MAGIC",
                        ratio: 0.55,
                        hitParticle: "spore_blossom_air",
                    },
                    preview: { rgb: [150, 220, 95] },
                }),
            ],
        };
    }

    if (skill === "briar_ring") {
        if (!visible || dist < 2.2 || dist > 6.5) return null;
        const ringArea: AttackAreaSpec = {
            shape: "ring",
            origin: selfPos,
            innerRadius: RING_INNER,
            outerRadius: RING_OUTER,
            height: 1.5,
        };
        return {
            warningTicks: RING_WARNING_TICKS,
            cooldownTicks: 150,
            commands: [
                cmd.entityPose("roar", RING_WARNING_TICKS),
                cmd.sound("minecraft:block.azalea_leaves.break", selfPos, 1.2, 0.6),
                cmd.actionBar("墓守の棘輪！輪の内側か外側へ避けろ！", { radius: 36 }),
                // 危険帯の外縁に合わせた 3D 予告輪 + 内側安全地帯の緑胞子マーカー
                animatedEffect({
                    itemModel: "astralrecord:midgard_moss_zombie_warning_ring",
                    origin: vec.addY(selfPos, 0.05),
                    scale: { x: RING_OUTER * 2.0, y: 0.9, z: RING_OUTER * 2.0 },
                    durationTicks: RING_WARNING_TICKS,
                    impact: false,
                }),
                cmd.particle({
                    pattern: "ring",
                    origin: vec.addY(selfPos, 0.2),
                    radius: RING_INNER,
                    points: 16,
                    particle: "spore_blossom_air",
                    viewers: "all",
                }),
                ...prepareAreaAttack({
                    timerId: "briar_ring",
                    area: ringArea,
                    warningTicks: RING_WARNING_TICKS,
                    damage: {
                        attack: "MELEE",
                        ratio: 0.60,
                        hitParticle: "crit",
                    },
                    preview: { rgb: [185, 225, 75] },
                }),
            ],
        };
    }

    if (skill === "moss_quake") {
        if (phase < 2 || dist > 4.0) return null;
        const quakeArea: AttackAreaSpec = {
            shape: "circle",
            origin: selfPos,
            radius: QUAKE_RADIUS,
            height: 1.5,
        };
        return {
            warningTicks: QUAKE_WARNING_TICKS,
            cooldownTicks: 260,
            commands: [
                cmd.entityPose("raise", QUAKE_WARNING_TICKS),
                cmd.sound("minecraft:entity.zombie_villager.converted", selfPos, 1.0, 0.55),
                cmd.actionBar("苔むす地鳴り！円の外へ離れろ！", { radius: 36 }),
                animatedEffect({
                    itemModel: "astralrecord:midgard_moss_zombie_warning_ring",
                    origin: vec.addY(selfPos, 0.06),
                    scale: { x: QUAKE_RADIUS * 2.0, y: 1.15, z: QUAKE_RADIUS * 2.0 },
                    durationTicks: QUAKE_WARNING_TICKS,
                    impact: false,
                }),
                ...prepareAreaAttack({
                    timerId: "moss_quake",
                    area: quakeArea,
                    warningTicks: QUAKE_WARNING_TICKS,
                    damage: {
                        attack: "MELEE",
                        ratio: 0.85,
                        knockback: 0.45,
                        hitParticle: "crit",
                    },
                    preview: { rgb: [220, 175, 55] },
                }),
            ],
        };
    }

    return null;
}

/**
 * 4 フレームの苔ゾンビ専用 3D 演出（warning_* は 3 tick 周期ループ、impact_* は 2 tick ごとに進み最終フレーム保持）。
 */
function animatedEffect(opts: {
    itemModel: string;
    origin: Vec3;
    yaw?: number;
    scale: Vec3;
    durationTicks: number;
    impact: boolean;
}): ScriptCommand {
    const dur = Math.max(4, Math.trunc(opts.durationTicks));
    const keyframes: DisplayKeyframe[] = [];
    if (opts.impact) {
        for (let frame = 1; frame <= 3; frame++) {
            const atTick = frame * 2;
            if (atTick >= dur) break;
            keyframes.push({
                atTick,
                durationTicks: 1,
                customModelData: { floats: [frame] },
            });
        }
    } else {
        for (let atTick = 3, step = 1; atTick < dur; atTick += 3, step++) {
            const frame = step % 4;
            keyframes.push({
                atTick,
                durationTicks: 1,
                customModelData: { floats: frame === 0 ? [] : [frame] },
            });
        }
    }
    return cmd.display({
        kind: "item",
        material: "minecraft:paper",
        itemModel: opts.itemModel,
        origin: opts.origin,
        yaw: opts.yaw ?? 0,
        pitch: 0,
        scale: opts.scale,
        billboard: "fixed",
        brightness: [15, 15],
        durationTicks: dur,
        interpolationTicks: 1,
        viewers: "java",
        keyframes,
    });
}

/**
 * 2 点間を結ぶ這い根の予告帯（`midgard_moss_zombie_warning_vine`、長さ方向に対称）。
 */
function vineStrip(first: Vec3, last: Vec3, width: number, height: number, durationTicks: number): ScriptCommand {
    const delta = vec.sub(last, first);
    const flatLen = Math.hypot(delta.x, delta.z);
    const mid = vec.lerp(first, last, 0.5);
    return animatedEffect({
        itemModel: "astralrecord:midgard_moss_zombie_warning_vine",
        origin: vec.addY(mid, 0.06),
        yaw: vec.yawFromDirection({ x: delta.x, y: 0, z: delta.z }),
        scale: { x: width, y: height, z: Math.max(0.4, flatLen) },
        durationTicks,
        impact: false,
    });
}

/** 扇形の内部へ 5 か所の苔棘着弾位置を並べる（2 列構成）。 */
function coneSpikePoints(origin: Vec3, direction: Vec3, radius: number, angleDeg: number): Vec3[] {
    const pts: Vec3[] = [];
    for (const deg of [-angleDeg * 0.25, angleDeg * 0.25]) {
        pts.push(vec.forwardFrom(origin, vec.rotateY(direction, deg), radius * 0.52, true));
    }
    for (const deg of [-angleDeg * 0.34, 0, angleDeg * 0.34]) {
        pts.push(vec.forwardFrom(origin, vec.rotateY(direction, deg), radius * 0.84, true));
    }
    return pts;
}

/**
 * 安息陣の安全床中心を選ぶ。
 * - ボス現在位置から必ず `RITUAL_MIN_DIST_FROM_BOSS` (3.8m) 以上離し、ボスの足元が安全地帯にならないことを保証する。
 * - ボス部屋中央（`spawnOrigin`）周辺の実足場から選び、前波から移動しつつ 2.8 秒で十分到達できる地点を優先する。
 */
function pickRefugeCenter(
    wave: number,
    spawnOrigin: Vec3,
    bossPos: Vec3,
    prevSafe: Vec3 | null,
    nearbyPlayers: readonly EntitySnapshot[],
): Vec3 {
    const floorY = spawnOrigin.y;
    const onFloor = (p: Vec3): Vec3 => ({ x: p.x, y: floorY, z: p.z });

    // ボス部屋内（最小 15×15 でも壁から余裕のある範囲）の候補点を集める
    const candidates: Vec3[] = [
        onFloor(spawnOrigin),
        ...vec.ringPoints(onFloor(spawnOrigin), RITUAL_RING_OFFSET, 8, (wave - 1) * 45),
    ];
    for (const player of nearbyPlayers) {
        if (vec.horizontalDistance(player.position, spawnOrigin) <= RITUAL_MAX_FROM_SPAWN) {
            candidates.push(onFloor(player.position));
        }
    }

    // ボスの位置が安全床内に入らない候補だけを残す
    const awayFromBoss = candidates.filter(
        point => vec.horizontalDistance(point, bossPos) >= RITUAL_MIN_DIST_FROM_BOSS,
    );

    if (awayFromBoss.length === 0) {
        // 極端に部屋外へ誘導された場合でもボス位置は避け、部屋中央側へオフセットした地点へ逃がす
        const dir = vec.horizontalDistance(bossPos, spawnOrigin) > 0.2
            ? vec.toward(bossPos, spawnOrigin, true)
            : vec.rotateY({ x: 1, y: 0, z: 0 }, wave * 120);
        return onFloor(vec.forwardFrom(bossPos, dir, RITUAL_RING_OFFSET, true));
    }

    // 第 2 波以降は前波と同じ位置を避け、移動ギミックとして成立させる
    const pool = prevSafe
        ? awayFromBoss.filter(point => vec.horizontalDistance(point, prevSafe) >= 3.5)
        : awayFromBoss;
    const finalists = pool.length > 0 ? pool : awayFromBoss;

    let best = finalists[0];
    let bestScore = -Infinity;
    for (const point of finalists) {
        const fromBoss = vec.horizontalDistance(point, bossPos);
        const fromPrev = prevSafe ? vec.horizontalDistance(point, prevSafe) : 4.5;
        let nearestPlayerDist = 5.0;
        if (nearbyPlayers.length > 0) {
            nearestPlayerDist = Math.min(
                ...nearbyPlayers.map(player => vec.horizontalDistance(point, player.position)),
            );
        }
        // ボスから十分離れ、前波からも離れ、かつ 2.8 秒の猶予で確実に走り込める距離 (3.0m〜7.5m) を高評価にする
        const bossScore = Math.min(fromBoss, 6.5) * 1.1;
        const moveScore = Math.min(fromPrev, 7.0) * 1.4;
        const reachScore = nearestPlayerDist > 8.5
            ? -(nearestPlayerDist - 8.5) * 3.0
            : nearestPlayerDist < 2.2
                ? -(2.2 - nearestPlayerDist) * 1.2
                : 2.0;
        const score = bossScore + moveScore + reachScore;
        if (score > bestScore) {
            bestScore = score;
            best = point;
        }
    }
    return best;
}

/**
 * HP 30% 安息陣の 1 波分の演出（苔石タイル点灯 0→1→2 + 墓火の灯籠が回転降下 0→1→2 + 安全境界リング粒子）。
 */
function refugeSanctuaryCommands(center: Vec3, warningTicks: number): ScriptCommand[] {
    const stage1At = Math.max(2, Math.round(warningTicks * 0.45));
    const stage2At = Math.max(stage1At + 2, Math.round(warningTicks * 0.78));
    // 5 タイル十字に安息の苔石を敷き、半径 2.6m の安全床を明確に示す
    const tileOffsets: readonly Vec3[] = [
        { x: 0, y: 0, z: 0 },
        { x: 1.5, y: 0, z: 0 },
        { x: -1.5, y: 0, z: 0 },
        { x: 0, y: 0, z: 1.5 },
        { x: 0, y: 0, z: -1.5 },
    ];
    const tileKeyframes: DisplayKeyframe[] = [
        { atTick: stage1At, durationTicks: 1, customModelData: { floats: [1] } },
        { atTick: stage2At, durationTicks: 1, customModelData: { floats: [2] } },
    ];
    const tiles = tileOffsets.map(off =>
        cmd.display({
            kind: "item",
            material: "minecraft:paper",
            itemModel: "astralrecord:morgras_refuge_tile",
            origin: vec.add(center, { x: off.x, y: 0.04, z: off.z }),
            scale: 1.5,
            billboard: "fixed",
            brightness: [15, 15],
            durationTicks: warningTicks + 4,
            interpolationTicks: 1,
            viewers: "java",
            keyframes: tileKeyframes,
        }),
    );
    // 回転しながら降りてくる灯籠（ステージ進行に合わせて翼が開く）
    const lantern = cmd.display({
        kind: "item",
        material: "minecraft:paper",
        itemModel: "astralrecord:morgras_refuge_lantern",
        origin: vec.addY(center, 3.2),
        yaw: 0,
        scale: 1.35,
        billboard: "fixed",
        brightness: [15, 15],
        durationTicks: warningTicks + 4,
        interpolationTicks: 1,
        viewers: "java",
        keyframes: [
            {
                atTick: 1,
                durationTicks: warningTicks,
                position: vec.addY(center, 1.9),
                yaw: 150,
            },
            { atTick: stage1At, durationTicks: 1, customModelData: { floats: [1] } },
            { atTick: stage2At, durationTicks: 1, customModelData: { floats: [2] } },
        ],
    });
    // 全閲覧者向け: 安全地帯の境界が地下墓所の雰囲気を壊さずひと目でわかる魂火リング粒子（統合版でも迷わない）
    const safeRing = cmd.particle({
        pattern: "ring",
        origin: vec.addY(center, 0.22),
        radius: RITUAL_SAFE_RADIUS,
        points: 20,
        particle: "soul_fire_flame",
        viewers: "all",
    });
    return [...tiles, lantern, safeRing];
}

/** 安息陣の着弾演出（苔石と古根の護り壁が立ち上がり、外側へ胞子が破裂する）。 */
function refugeImpactCommands(center: Vec3): ScriptCommand[] {
    const sporePoints = vec.ringPoints(center, 4.6, 6);
    return [
        // 護符の 4 面シールドが安全床から立ち上がる（Java 版専用）
        cmd.display({
            kind: "item",
            material: "minecraft:paper",
            itemModel: "astralrecord:morgras_refuge_ward",
            origin: vec.addY(center, 0.1),
            scale: 2.2,
            billboard: "fixed",
            brightness: [15, 15],
            durationTicks: 14,
            interpolationTicks: 1,
            viewers: "java",
            keyframes: [
                { atTick: 1, durationTicks: 10, position: vec.addY(center, 0.9), scale: 2.6 },
            ],
        }),
        vfx.shaderRing(vec.addY(center, 0.14), vfx.PALETTE.JADE, RITUAL_SAFE_RADIUS * 2.0, 12.5, 10),
        ...sporePoints.map(pos =>
            animatedEffect({
                itemModel: "astralrecord:midgard_moss_zombie_impact_spores",
                origin: vec.addY(pos, 0.08),
                scale: { x: 2.8, y: 1.2, z: 2.8 },
                durationTicks: 14,
                impact: true,
            }),
        ),
        cmd.particle({
            pattern: "ring",
            origin: vec.addY(center, 0.3),
            radius: 4.8,
            points: 22,
            particle: "spore_blossom_air",
            viewers: "all",
        }),
    ];
}
