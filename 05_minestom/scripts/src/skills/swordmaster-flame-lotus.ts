import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "anchoredBurningPulses",
    pulse: { radius: "radius", limit: "maxTargets", damage: "damageRatio", count: "hitCount", interval: "intervalTicks" },
    condition: { type: "BURNING", chance: "conditionChance", duration: "conditionTicks" },
    rings: { centerHeight: 0.2, openingPoints: 40, pulsePoints: 28, pulseHeight: 0.3, heightStep: 0.25 },
    sound: { volume: 0.65, basePitch: 0.85, pitchStep: 0.2 },
} as const;
const hooks = { compileFlameLotus: () => definition };
export default defineSkill({ id: "swordmaster_flame_lotus", ...hooks });
