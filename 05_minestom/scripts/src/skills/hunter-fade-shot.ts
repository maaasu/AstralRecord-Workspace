import { defineSkill } from "@astralrecord/api";

// The rules are compiled once; the engine owns collision, combat, and movement.
const definition = {
    version: 1,
    operation: "fanThenBackstep",
    parameters: {
        range: { key: "range", fallback: 9 },
        speed: { key: "projectileSpeed", fallback: 1.8 },
        padding: { key: "projectileHitRadius", fallback: 0.30 },
        damage: { key: "damageRatio", fallback: 0.384 },
        spread: { key: "spreadAngle", fallback: 30 },
        pellets: { key: "pelletCount", fallback: 9 },
        backstep: { key: "backstepVelocity", fallback: 1.35 },
    },
    fan: { maxSpread: 60, minPellets: 3, maxPellets: 9 },
    trail: { eyeOffset: 1.47, spacing: 0.35 },
    sound: { volume: 1, pitch: 0.85 },
} as const;

const hooks = { compileFadeShot: () => definition };
export default defineSkill({ id: "hunter_fade_shot", ...hooks });
