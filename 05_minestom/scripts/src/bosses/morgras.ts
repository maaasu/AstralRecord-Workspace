import { defineBoss } from "@astralrecord/api";
import type { ScriptCommand, Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * モス・トゥームの地下遺跡ボス「苔骸の墓守 モルグラス」(morgras) の戦闘 AI。
 * - 通常近接攻撃（射程 2.3m・30 tick 間隔）に加え、5 つの固有技を距離とクールダウンに応じて巡回使用する。
 *   1. 苔腕の叩きつけ (moss_slam): 前方 90°・半径 3.5m の扇形（横へかわす）
 *   2. 這い根の地割れ (root_lane): 長さ 14m・幅 2.4m の直線（横へかわす）
 *   3. 苔胞子だまり (spore_pool): 4m 以上離れた標的足元へ半径 2.0m の魔法円
 *   4. 墓守の棘輪 (briar_ring): 内径 2.8m〜外径 7.0m の二重輪（輪の内側へ踏み込む）
 *   5. 苔むす地鳴り (moss_quake): HP 50% 以下のフェーズ 2 で解放される周囲半径 4.5m 円（外へ離れる）
 */

type SkillKey = "moss_slam" | "root_lane" | "spore_pool" | "briar_ring" | "moss_quake";

const SKILL_ORDER: readonly SkillKey[] = [
    "moss_slam",
    "root_lane",
    "spore_pool",
    "briar_ring",
    "moss_quake",
];

const BOSS_TITLE_P1 = "苔骸の墓守 モルグラス";
const BOSS_TITLE_P2 = "苔骸の墓守 モルグラス【覚醒】";

export default defineBoss({
    id: "morgras",

    onStart(ctx) {
        return {
            phase: 1,
            state: {
                // 次にスキルを発動できる最短 tick（開幕直後は 30 tick 猶予を置く）
                nextSkillTick: ctx.tick + 30,
                // 次に通常近接攻撃できる tick
                nextMeleeTick: ctx.tick + 20,
                // 技の予告〜硬直が終わる tick（この間は追跡と通常攻撃を止める）
                busyUntilTick: 0,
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
                cmd.bossBar(BOSS_TITLE_P1, ctx.healthRatio, "green"),
                cmd.title(BOSS_TITLE_P1, "モス・トゥームの地下遺跡の番人", { stayTicks: 34 }),
                cmd.sound("minecraft:entity.zombie.ambient", ctx.self.position, 1.0, 0.55),
                // 開幕の苔胞子パーティクル（全クライアント共通）
                cmd.particle({
                    pattern: "ring",
                    origin: vec.addY(ctx.self.position, 0.25),
                    radius: 3.2,
                    points: 20,
                    particle: "composter",
                    viewers: "all",
                }),
            ],
        };
    },

    onHealthChanged(ctx) {
        const isPhase2 = ctx.phase >= 2 || ctx.healthRatio <= 0.5;
        const commands: ScriptCommand[] = [
            cmd.bossBar(isPhase2 ? BOSS_TITLE_P2 : BOSS_TITLE_P1, ctx.healthRatio, isPhase2 ? "yellow" : "green"),
        ];

        // HP 50% 以下でフェーズ 2 へ移行し、「苔むす地鳴り」を解放する
        if (ctx.phase === 1 && ctx.healthRatio <= 0.5) {
            return {
                phase: 2,
                state: {
                    ...ctx.state,
                    // フェーズ移行直後に地鳴りを狙いやすいよう、巡回位置を moss_quake に合わせる
                    cursor: SKILL_ORDER.indexOf("moss_quake"),
                },
                commands: [
                    cmd.setPhase(2),
                    cmd.bossBar(BOSS_TITLE_P2, ctx.healthRatio, "yellow"),
                    cmd.title("苔むす地鳴り", "遺跡の根がうねり始めた…", { stayTicks: 32 }),
                    cmd.sound("minecraft:entity.zombie_villager.converted", ctx.self.position, 1.0, 0.55),
                    vfx.shaderRing(vec.addY(ctx.self.position, 0.15), vfx.PALETTE.JADE, 1.2, 5.2, 10),
                    cmd.particle({
                        pattern: "helix",
                        origin: ctx.self.position,
                        radius: 2.0,
                        height: 3.2,
                        particle: "composter",
                        turns: 2,
                        points: 28,
                        viewers: "all",
                    }),
                ],
            };
        }

        return { commands };
    },

    onThink(ctx) {
        const target = ctx.target;
        if (!target) return {};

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

        // 14m 以内かつ共通インターバル経過後に、現在の距離・条件を満たす技を巡回選択する
        if (dist <= 14.0 && ctx.tick >= nextSkillTick) {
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
                        busyUntilTick: ctx.tick + plan.warningTicks + 8,
                        // 技の連続発動で回避不能にならないよう、着弾後に最低 26 tick の間を置く
                        nextSkillTick: ctx.tick + plan.warningTicks + 26,
                        nextMeleeTick: ctx.tick + plan.warningTicks + 20,
                        [`cd_${skill}`]: ctx.tick + plan.warningTicks + plan.cooldownTicks,
                    },
                    commands: plan.commands,
                };
            }
        }

        // 通常近接攻撃（射程 2.3m・30 tick 間隔、YAML 定義準拠）
        const meleeRange = param.num(ctx.params, "meleeRange", 2.3);
        const meleeInterval = param.int(ctx.params, "meleeIntervalTicks", 30);
        if (visible && dist <= meleeRange && ctx.tick >= nextMeleeTick) {
            return {
                state: {
                    ...ctx.state,
                    nextMeleeTick: ctx.tick + meleeInterval,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    cmd.sound("minecraft:entity.zombie.ambient", ctx.self.position, 0.85, 0.65),
                    cmd.damageEntity(target.id, "MELEE", 1.0, {
                        knockback: 0.25,
                        hitParticle: "crit",
                        hitSound: "minecraft:entity.player.hurt",
                    }),
                ],
            };
        }

        // 非攻撃時はプレイヤーを追跡する（フェーズ 2 はわずかに積極的）
        const moveSpeed = ctx.phase >= 2 ? 0.30 : 0.26;
        return {
            commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
        };
    },

    onTimer(ctx) {
        const origin = (ctx.state.origin as Vec3 | undefined) ?? ctx.self.position;
        const direction = vec.normalize((ctx.state.direction as Vec3 | undefined) ?? ctx.self.direction);

        // 1. 苔腕の叩きつけ: 前方 90°・半径 3.5m 扇形、近接 80% + 軽い押し出し
        if (ctx.timerId === "moss_slam") {
            const radius = 3.5;
            return {
                commands: [
                    cmd.sound("minecraft:entity.zombie.attack_wooden_door", origin, 0.9, 0.7),
                    cmd.sound("minecraft:block.moss.break", origin, 1.2, 0.6),
                    vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.JADE, 1.0, radius * 1.9, 8),
                    cmd.particle({
                        pattern: "arc",
                        origin: vec.addY(origin, 0.3),
                        direction,
                        radius: radius * 0.85,
                        startAngle: -45,
                        endAngle: 45,
                        points: 14,
                        particle: "composter",
                        viewers: "all",
                    }),
                    cmd.damageCone(origin, direction, radius, 90, "MELEE", 0.80, {
                        height: 1.5, // 高低差 1.5m 超には当てない
                        knockback: 0.35,
                        hitParticle: "crit",
                    }),
                ],
            };
        }

        // 2. 這い根の地割れ: 長さ 14m・幅 2.4m 直線、近接 55%
        if (ctx.timerId === "root_lane") {
            const length = 14.0;
            const width = 2.4;
            const endPos = vec.forwardFrom(origin, direction, length, true);
            return {
                commands: [
                    cmd.sound("minecraft:entity.zombie.attack_wooden_door", origin, 0.9, 0.7),
                    cmd.sound("minecraft:block.rooted_dirt.break", origin, 1.2, 0.6),
                    vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.JADE, 0.9, 3.0, 7),
                    cmd.particle({
                        pattern: "line",
                        origin: vec.addY(origin, 0.25),
                        end: vec.addY(endPos, 0.25),
                        particle: "composter",
                        spacing: 0.55,
                        viewers: "all",
                    }),
                    cmd.damageBox(origin, direction, length, width, "MELEE", 0.55, {
                        height: 1.5,
                        hitParticle: "crit",
                    }),
                ],
            };
        }

        // 3. 苔胞子だまり: 標的足元 半径 2.0m 円、魔法 60%
        if (ctx.timerId === "spore_pool") {
            const radius = 2.0;
            return {
                commands: [
                    cmd.sound("minecraft:block.slime_block.break", origin, 0.9, 0.9),
                    vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.JADE, 0.8, radius * 2.1, 8),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.2),
                        radius,
                        points: 18,
                        particle: "spore_blossom_air",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.6),
                        particle: "composter",
                        count: 14,
                        spread: { x: 0.7, y: 0.5, z: 0.7 },
                        speed: 0.05,
                        viewers: "all",
                    }),
                    cmd.damageArea({
                        shape: "radius",
                        origin,
                        radius,
                        height: 1.5,
                        attack: "MAGIC",
                        ratio: 0.60,
                        hitParticle: "spore_blossom_air",
                    }),
                ],
            };
        }

        // 4. 墓守の棘輪: 内径 2.8m〜外径 7.0m ドーナツリング、近接 60%（内側は安全地帯）
        if (ctx.timerId === "briar_ring") {
            const innerRadius = 2.8;
            const outerRadius = 7.0;
            return {
                commands: [
                    cmd.sound("minecraft:block.moss.break", origin, 1.15, 0.6),
                    cmd.sound("minecraft:block.azalea_leaves.break", origin, 1.1, 0.7),
                    vfx.shaderRing(vec.addY(origin, 0.12), vfx.PALETTE.JADE, innerRadius * 2.0, outerRadius * 2.0, 9),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.25),
                        radius: outerRadius,
                        points: 32,
                        particle: "composter",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.25),
                        radius: innerRadius,
                        points: 16,
                        particle: "spore_blossom_air",
                        viewers: "all",
                    }),
                    cmd.damageRing(origin, innerRadius, outerRadius, "MELEE", 0.60, {
                        height: 1.5,
                        hitParticle: "crit",
                    }),
                ],
            };
        }

        // 5. 苔むす地鳴り: 周囲 半径 4.5m 円、近接 90% + 外向き押し出し
        if (ctx.timerId === "moss_quake") {
            const radius = 4.5;
            return {
                commands: [
                    cmd.sound("minecraft:entity.generic.explode", origin, 0.75, 0.6),
                    cmd.sound("minecraft:block.moss.break", origin, 1.4, 0.5),
                    vfx.shaderRing(vec.addY(origin, 0.14), vfx.PALETTE.AMBER, 1.2, radius * 2.1, 9),
                    cmd.particle({
                        pattern: "ring",
                        origin: vec.addY(origin, 0.25),
                        radius,
                        points: 28,
                        particle: "composter",
                        viewers: "all",
                    }),
                    cmd.particle({
                        pattern: "cloud",
                        origin: vec.addY(origin, 0.4),
                        particle: "crit",
                        count: 14,
                        spread: { x: 1.4, y: 0.4, z: 1.4 },
                        speed: 0.08,
                        viewers: "all",
                    }),
                    cmd.damageArea({
                        shape: "radius",
                        origin,
                        radius,
                        height: 1.5,
                        attack: "MELEE",
                        ratio: 0.90,
                        knockback: 0.55,
                        hitParticle: "crit",
                    }),
                ],
            };
        }

        return {};
    },

    onEnd() {
        return {
            commands: [cmd.clearBossBar()],
        };
    },
});

interface SkillStartPlan {
    readonly warningTicks: number;
    readonly cooldownTicks: number;
    readonly commands: ScriptCommand[];
}

/**
 * 技ごとの発動条件を確認し、満たしていれば予告コマンドと着弾タイマーを組み立てる。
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
        // 近距離（3.5m 以内）で発動する前方扇形叩きつけ
        if (dist > 3.5) return null;
        const warningTicks = 30;
        return {
            warningTicks,
            cooldownTicks: 140,
            commands: [
                cmd.lookAt({ position: vec.addY(targetPos, 1.0) }),
                cmd.sound("minecraft:entity.zombie.ambient", selfPos, 1.0, 0.6),
                cmd.telegraph({
                    shape: "cone",
                    origin: selfPos,
                    direction: facing,
                    radius: 3.5,
                    angle: 90,
                    durationTicks: warningTicks,
                    particle: "dust",
                    rgb: [90, 190, 75],
                }),
                cmd.timer("moss_slam", warningTicks, { state: { origin: selfPos, direction: facing } }),
            ],
        };
    }

    if (skill === "root_lane") {
        // 視線が通る 14m 以内で発動する直線地割れ
        if (!visible || dist > 14.0 || dist < 1.0) return null;
        const warningTicks = 25;
        return {
            warningTicks,
            cooldownTicks: 125,
            commands: [
                cmd.lookAt({ position: vec.addY(targetPos, 1.0) }),
                cmd.sound("minecraft:block.rooted_dirt.break", selfPos, 1.1, 0.65),
                cmd.telegraph({
                    shape: "box",
                    origin: selfPos,
                    direction: facing,
                    length: 14.0,
                    width: 2.4,
                    durationTicks: warningTicks,
                    particle: "dust",
                    rgb: [105, 175, 70],
                }),
                cmd.timer("root_lane", warningTicks, { state: { origin: selfPos, direction: facing } }),
            ],
        };
    }

    if (skill === "spore_pool") {
        // 4.0m 以上離れた標的の足元を狙う胞子だまり
        if (!visible || dist < 4.0 || dist > 14.0) return null;
        const warningTicks = 30;
        return {
            warningTicks,
            cooldownTicks: 200,
            commands: [
                cmd.lookAt({ position: vec.addY(targetPos, 1.0) }),
                cmd.sound("minecraft:entity.zombie.ambient", selfPos, 1.0, 0.8),
                cmd.sound("minecraft:block.fungus.place", targetPos, 0.9, 0.65),
                cmd.telegraph({
                    shape: "circle",
                    origin: targetPos,
                    radius: 2.0,
                    durationTicks: warningTicks,
                    particle: "dust",
                    rgb: [150, 220, 95],
                }),
                cmd.timer("spore_pool", warningTicks, { state: { origin: targetPos } }),
            ],
        };
    }

    if (skill === "briar_ring") {
        // ドーナツ帯（2.8m〜7.0m）に標的がいるときに発動し、内側への踏み込みを促す
        if (!visible || dist < 2.8 || dist > 7.0) return null;
        const warningTicks = 30;
        return {
            warningTicks,
            cooldownTicks: 155,
            commands: [
                cmd.sound("minecraft:block.azalea_leaves.break", selfPos, 1.2, 0.6),
                cmd.actionBar("墓守の棘輪！輪の内側へ踏み込め！", { radius: 36 }),
                cmd.telegraph({
                    shape: "ring",
                    origin: selfPos,
                    innerRadius: 2.8,
                    radius: 7.0,
                    durationTicks: warningTicks,
                    particle: "dust",
                    rgb: [185, 225, 75],
                }),
                cmd.timer("briar_ring", warningTicks, { state: { origin: selfPos } }),
            ],
        };
    }

    if (skill === "moss_quake") {
        // フェーズ 2（HP 50% 以下）かつ近距離（4.5m 以内）でのみ発動する周囲地鳴り
        if (phase < 2 || dist > 4.5) return null;
        const warningTicks = 40;
        return {
            warningTicks,
            cooldownTicks: 300,
            commands: [
                cmd.sound("minecraft:entity.zombie_villager.converted", selfPos, 1.0, 0.55),
                cmd.actionBar("苔むす地鳴り！円の外へ離れろ！", { radius: 36 }),
                cmd.telegraph({
                    shape: "circle",
                    origin: selfPos,
                    radius: 4.5,
                    durationTicks: warningTicks,
                    particle: "dust",
                    rgb: [220, 175, 55],
                }),
                cmd.timer("moss_quake", warningTicks, { state: { origin: selfPos } }),
            ],
        };
    }

    return null;
}
