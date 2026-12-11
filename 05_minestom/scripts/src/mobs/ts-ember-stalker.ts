import { defineMob } from "@astralrecord/api";

/**
 * 完全 TypeScript モブ AI のリファレンス実装。
 * 対象へ接近し、近距離に入ると予告リング→炎範囲攻撃を行う。
 */
export default defineMob({
    id: "ts_ember_stalker",
    onStart() {
        return { state: { cooldownUntil: 0 } };
    },
    onThink(ctx) {
        if (!ctx.target) return {};
        const cooldownUntil = typeof ctx.state.cooldownUntil === "number" ? ctx.state.cooldownUntil : 0;
        const dist = ctx.target.distance ?? 99;
        if (dist > 4.2) {
            return {
                commands: [{ type: "moveToward", targetId: ctx.target.id, speed: 0.34 }],
            };
        }
        if (ctx.tick < cooldownUntil) return {};
        return {
            state: { cooldownUntil: ctx.tick + 50, strikeOrigin: ctx.self.position },
            commands: [
                {
                    type: "telegraph",
                    shape: "circle",
                    origin: ctx.self.position,
                    radius: 3.5,
                    durationTicks: 16,
                    particle: "flame",
                },
                {
                    type: "sound",
                    sound: "minecraft:entity.blaze.ambient",
                    volume: 0.8,
                    pitch: 1.1,
                },
                {
                    type: "scheduleTimer",
                    timerId: "ember_burst",
                    delayTicks: 16,
                    state: { cooldownUntil: ctx.tick + 50, strikeOrigin: ctx.self.position },
                },
            ],
        };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "ember_burst") return {};
        const origin = (ctx.state.strikeOrigin as { x: number; y: number; z: number } | undefined) ?? ctx.self.position;
        return {
            commands: [
                { type: "particle", pattern: "ring", particle: "flame", origin, radius: 3.5, points: 24 },
                { type: "sound", sound: "minecraft:entity.generic.explode", origin, volume: 0.7, pitch: 1.2 },
                { type: "damageArea", shape: "sphere", origin, radius: 3.5, attack: "MAGIC", element: "FIRE", ratio: 1.25, knockback: 0.5 },
            ],
        };
    },
});
