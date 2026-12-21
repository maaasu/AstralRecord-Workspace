import { defineBoss } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";
import { areaDamageFromState, areaFromState, prepareAreaAttack } from "../shared/attack-preview.ts";

/**
 * 完全 TypeScript ボスロジックのリファレンス実装。
 * - ボスバー、タイトル通知、フェーズ移行 (HP 50% 以下でフェーズ 2)
 * - 範囲攻撃はすべて `prepareAreaAttack` で当たり判定とシェーダー当たり判定表示を一体生成する
 * - フェーズ 1: ターゲット追尾スラム (circle) & 扇状星弾幕
 * - フェーズ 2: ドーナツリング衝撃波 (ring) + 扇状弾幕 + 一時アリーナ障壁 (自動復元)
 */
export default defineBoss({
    id: "ts_astral_sentinel",
    onStart(ctx) {
        return {
            phase: 1,
            state: { nextActionTick: ctx.tick + 24, pattern: 0 },
            commands: [
                cmd.bossBar("星界の番人", ctx.healthRatio, "purple"),
                cmd.title("星界の番人", "古の星光が目を覚ます…", { stayTicks: 36 }),
                cmd.sound("minecraft:entity.ender_dragon.growl", ctx.self.position, 1.0, 0.9),
                cmd.sphereFx(vec.addY(ctx.self.position, 1.5), 3.0, "end_rod", 36),
            ],
        };
    },
    onHealthChanged(ctx) {
        const commands = [
            cmd.bossBar(
                ctx.phase >= 2 ? "星界の番人【暴走】" : "星界の番人",
                ctx.healthRatio,
                ctx.phase >= 2 ? "red" : "purple",
            ),
        ];
        if (ctx.phase === 1 && ctx.healthRatio <= 0.5) {
            const pillars = vec.ringPoints(ctx.self.position, 6.0, 4).flatMap(base => [
                base,
                vec.addY(base, 1),
                vec.addY(base, 2),
            ]);
            return {
                phase: 2,
                state: { ...ctx.state, nextActionTick: ctx.tick + 40 },
                commands: [
                    cmd.setPhase(2),
                    cmd.setImmune(true),
                    cmd.bossBar("星界の番人【暴走】", ctx.healthRatio, "red"),
                    cmd.title("フェーズ 2", "星界の魔力が暴走する！", { stayTicks: 36 }),
                    cmd.sound("minecraft:entity.wither.spawn", ctx.self.position, 1.0, 1.1),
                    cmd.helix(ctx.self.position, 2.6, 5.0, "soul_fire_flame", 3, 48),
                    cmd.push(ctx.self.position, 7.0, 1.1, 0.35),
                    cmd.arenaBlocks(pillars, "minecraft:amethyst_block", 240),
                    cmd.timer("phase2_ready", 30),
                ],
            };
        }
        return { commands };
    },
    onThink(ctx) {
        if (!ctx.target) return {};
        const nextAction = param.num(ctx.state, "nextActionTick", 0);
        const pattern = param.int(ctx.state, "pattern", 0);

        if (ctx.tick < nextAction) {
            return {
                commands: [cmd.moveToward({ targetId: ctx.target.id, speed: ctx.phase >= 2 ? 0.36 : 0.28 })],
            };
        }

        const interval = ctx.phase >= 2 ? 38 : 50;
        const nextPattern = (pattern + 1) % 3;

        // パターン 0: 標的地点への星落スラム（円形当たり判定＋シェーダー予告）
        if (pattern === 0) {
            const origin = ctx.target.position;
            const radius = ctx.phase >= 2 ? 4.8 : 3.8;
            return {
                state: { nextActionTick: ctx.tick + interval, pattern: nextPattern },
                commands: [
                    cmd.lookAt({ targetId: ctx.target.id }),
                    cmd.sound("minecraft:block.beacon.activate", origin, 0.9, 1.3),
                    ...prepareAreaAttack({
                        timerId: "astral_slam",
                        area: { shape: "circle", origin, radius, height: 3.0 },
                        warningTicks: 20,
                        damage: {
                            attack: "MAGIC",
                            ratio: ctx.phase >= 2 ? 1.8 : 1.3,
                            element: "LIGHT",
                            knockback: 0.7,
                        },
                        preview: { rgb: ctx.phase >= 2 ? [255, 60, 140] : [130, 190, 255] },
                    }),
                ],
            };
        }

        // パターン 1: フェーズ 2 はドーナツ衝撃波（リング当たり判定＋シェーダー予告）
        if (pattern === 1 && ctx.phase >= 2) {
            const origin = ctx.self.position;
            return {
                state: { nextActionTick: ctx.tick + interval, pattern: nextPattern },
                commands: [
                    cmd.actionBar("内側が安全地帯だ！", { radius: 40 }),
                    ...prepareAreaAttack({
                        timerId: "astral_ring",
                        area: { shape: "ring", origin, innerRadius: 3.0, outerRadius: 8.5, height: 3.0 },
                        warningTicks: 22,
                        damage: {
                            attack: "MAGIC",
                            ratio: 1.75,
                            element: "DARK",
                            knockback: 0.65,
                        },
                        preview: { rgb: [255, 90, 220] },
                    }),
                ],
            };
        }

        // パターン 2 (またはフェーズ 1 のパターン 1): 扇状星弾幕
        const forward = vec.toward(ctx.self.eyePosition, ctx.target.eyePosition, true);
        const dirs = vec.fanDirections(forward, ctx.phase >= 2 ? 5 : 3, ctx.phase >= 2 ? 70 : 40);
        return {
            state: { nextActionTick: ctx.tick + interval, pattern: nextPattern },
            commands: [
                cmd.lookAt({ targetId: ctx.target.id }),
                cmd.sound("minecraft:entity.illusioner.cast_spell", ctx.self.position, 1.0, 1.2),
                ...dirs.map(direction =>
                    cmd.projectile({
                        origin: ctx.self.eyePosition,
                        direction,
                        speed: 1.25,
                        range: 20,
                        hitRadius: 0.75,
                        ratio: ctx.phase >= 2 ? 1.2 : 0.95,
                        trailParticle: "end_rod",
                        hitParticle: "crit",
                    }),
                ),
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId === "phase2_ready") {
            return {
                commands: [
                    cmd.setImmune(false),
                    cmd.sound("minecraft:block.beacon.power_select", ctx.self.position, 1.0, 1.2),
                ],
            };
        }
        if (ctx.timerId === "astral_slam") {
            const area = areaFromState(ctx);
            const origin = area?.origin ?? ctx.self.position;
            const radius = area?.shape === "circle" ? area.radius : 4.0;
            return {
                commands: [
                    cmd.ringFx(origin, radius, "end_rod", 32),
                    cmd.sound("minecraft:entity.generic.explode", origin, 1.0, 0.9),
                    ...areaDamageFromState(ctx),
                ],
            };
        }
        if (ctx.timerId === "astral_ring") {
            const area = areaFromState(ctx);
            const origin = area?.origin ?? ctx.self.position;
            const outerRadius = area?.shape === "ring" ? area.outerRadius : 8.5;
            const innerRadius = area?.shape === "ring" ? area.innerRadius : 3.0;
            return {
                commands: [
                    cmd.ringFx(origin, outerRadius, "soul_fire_flame", 44),
                    cmd.ringFx(origin, innerRadius, "end_rod", 20),
                    cmd.sound("minecraft:entity.warden.sonic_boom", origin, 0.9, 1.1),
                    ...areaDamageFromState(ctx),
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
