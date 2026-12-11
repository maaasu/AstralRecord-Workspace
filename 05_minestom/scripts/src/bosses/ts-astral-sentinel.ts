import { defineBoss } from "@astralrecord/api";

/**
 * 完全 TypeScript ボスロジックのリファレンス実装。
 * HP 50% 以下でフェーズ 2 へ移行し、予告付き範囲攻撃と放射弾幕を切り替える。
 */
export default defineBoss({
    id: "ts_astral_sentinel",
    onStart(ctx) {
        return {
            phase: 1,
            state: { nextActionTick: ctx.tick + 20 },
            commands: [
                { type: "announce", message: "星界の番人が目覚めた！" },
                { type: "sound", sound: "minecraft:entity.ender_dragon.growl", volume: 1.0, pitch: 0.9 },
            ],
        };
    },
    onHealthChanged(ctx) {
        if (ctx.phase === 1 && ctx.healthRatio <= 0.5) {
            return {
                phase: 2,
                commands: [
                    { type: "setPhase", phase: 2 },
                    { type: "announce", message: "星界の番人の魔力が暴走する！（フェーズ2）" },
                    { type: "particle", pattern: "ring", particle: "soul_fire_flame", origin: ctx.self.position, radius: 6.0, points: 36 },
                    { type: "sound", sound: "minecraft:entity.wither.spawn", volume: 1.0, pitch: 1.1 },
                ],
            };
        }
        return {};
    },
    onThink(ctx) {
        if (!ctx.target) return {};
        const nextAction = typeof ctx.state.nextActionTick === "number" ? ctx.state.nextActionTick : 0;
        if (ctx.tick < nextAction) {
            return { commands: [{ type: "moveToward", targetId: ctx.target.id, speed: ctx.phase >= 2 ? 0.36 : 0.28 }] };
        }
        const origin = ctx.target.position;
        const radius = ctx.phase >= 2 ? 5.0 : 3.8;
        const interval = ctx.phase >= 2 ? 36 : 52;
        return {
            state: { nextActionTick: ctx.tick + interval, slamOrigin: origin, slamRadius: radius },
            commands: [
                { type: "telegraph", shape: "circle", origin, radius, durationTicks: 20, particle: ctx.phase >= 2 ? "soul_fire_flame" : "flame" },
                { type: "sound", sound: "minecraft:block.beacon.activate", volume: 0.9, pitch: 1.3 },
                {
                    type: "scheduleTimer",
                    timerId: "astral_slam",
                    delayTicks: 20,
                    state: { nextActionTick: ctx.tick + interval, slamOrigin: origin, slamRadius: radius },
                },
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "astral_slam") return {};
        const origin = (ctx.state.slamOrigin as { x: number; y: number; z: number } | undefined) ?? ctx.self.position;
        const radius = typeof ctx.state.slamRadius === "number" ? ctx.state.slamRadius : 4.0;
        return {
            commands: [
                { type: "particle", pattern: "ring", particle: "end_rod", origin, radius, points: 32 },
                { type: "sound", sound: "minecraft:entity.generic.explode", origin, volume: 1.0, pitch: 0.9 },
                { type: "damageArea", shape: "sphere", origin, radius, attack: "MAGIC", element: "LIGHT", ratio: ctx.phase >= 2 ? 1.8 : 1.3, knockback: 0.7 },
            ],
        };
    },
});
