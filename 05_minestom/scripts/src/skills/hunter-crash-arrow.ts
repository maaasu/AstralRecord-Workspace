import { defineSkill } from "@astralrecord/api";

// Compile once. Movement, collision, critical rolls, shield and resource settlement are host-owned.
const definition = {
    version: 1,
    operation: "straightRangedShieldBreak",
    parameters: {
        range: { key: "range", fallback: 14 },
        speed: { key: "projectileSpeed", fallback: 1.35 },
        padding: { key: "projectileHitRadius", fallback: 0.45 },
        damage: { key: "damageRatio", fallback: 0.45 },
        shield: { key: "shieldBreakMultiplier", fallback: 3 },
        superCritical: { key: "superStarCriticalChance", fallback: 50 },
    },
    launch: { volume: 1.15, pitch: 0.75 },
} as const;

const hooks = { compileCrashArrow: () => definition };
export default defineSkill({ id: "hunter_crash_arrow", ...hooks });
