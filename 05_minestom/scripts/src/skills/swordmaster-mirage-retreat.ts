import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "retreatThenAnchoredEcho",
    parameters: { movement: "range", radius: "radius", limit: "maxTargets", damage: "damageRatio",
        count: "hitCount", interval: "intervalTicks" },
    echo: { height: 0.8, trailSpacing: 0.35, stepsPerTurn: 3, ringPoints: 32 },
    sound: { volume: 0.45, pitch: 1.7 },
} as const;
const hooks = { compileMirageRetreat: () => definition };
export default defineSkill({ id: "swordmaster_mirage_retreat", ...hooks });
