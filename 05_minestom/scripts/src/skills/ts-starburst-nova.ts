import { defineSkill } from "@astralrecord/api";

/**
 * 完全 TypeScript 汎用スキルのリファレンス実装。
 * catalog.json への手動追記なしで自動検出・ホットリロードされる。
 */
export default defineSkill({
    id: "ts_starburst_nova",
    onCast(ctx) {
        const range = typeof ctx.params.range === "number" ? ctx.params.range : 18;
        const speed = typeof ctx.params.speed === "number" ? ctx.params.speed : 1.6;
        return {
            accepted: true,
            commands: [
                {
                    type: "sound",
                    sound: "minecraft:entity.blaze.shoot",
                    volume: 0.9,
                    pitch: 1.2,
                },
                {
                    type: "spawnProjectile",
                    speed,
                    range,
                    hitRadius: 0.55,
                    trailParticle: "end_rod",
                    hitParticle: "explosion",
                    onHitTag: "starburst",
                    state: { ratio: typeof ctx.params.damageRatio === "number" ? ctx.params.damageRatio : 1.4 },
                },
            ],
        };
    },
    onProjectileHit(ctx) {
        const ratio = typeof ctx.state.ratio === "number" ? ctx.state.ratio : 1.4;
        return {
            commands: [
                {
                    type: "particle",
                    pattern: "ring",
                    particle: "flame",
                    origin: ctx.impactPosition,
                    radius: 3.2,
                    points: 24,
                },
                {
                    type: "sound",
                    sound: "minecraft:entity.generic.explode",
                    origin: ctx.impactPosition,
                    volume: 0.7,
                    pitch: 1.35,
                },
                {
                    type: "damageArea",
                    shape: "sphere",
                    origin: ctx.impactPosition,
                    radius: 3.2,
                    maxTargets: 6,
                    attack: "MAGIC",
                    element: "FIRE",
                    ratio,
                    knockback: 0.45,
                },
                {
                    type: "telegraph",
                    shape: "circle",
                    origin: ctx.impactPosition,
                    radius: 3.8,
                    durationTicks: 16,
                    particle: "soul_fire_flame",
                },
                {
                    type: "scheduleTimer",
                    timerId: "aftershock",
                    delayTicks: 16,
                    state: { center: ctx.impactPosition, ratio: ratio * 0.65 },
                },
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "aftershock") return {};
        const center = ctx.state.center as { x: number; y: number; z: number } | undefined;
        const ratio = typeof ctx.state.ratio === "number" ? ctx.state.ratio : 0.9;
        return {
            commands: [
                {
                    type: "particle",
                    pattern: "ring",
                    particle: "soul_fire_flame",
                    origin: center,
                    radius: 3.8,
                    points: 28,
                },
                {
                    type: "sound",
                    sound: "minecraft:block.amethyst_block.chime",
                    origin: center,
                    volume: 1.0,
                    pitch: 0.85,
                },
                {
                    type: "damageArea",
                    shape: "sphere",
                    origin: center,
                    radius: 3.8,
                    maxTargets: 8,
                    attack: "MAGIC",
                    element: "LIGHT",
                    ratio,
                },
            ],
        };
    },
});
