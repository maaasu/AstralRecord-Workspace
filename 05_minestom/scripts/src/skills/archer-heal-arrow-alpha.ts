import { defineSkill } from "@astralrecord/api";

// REST is the source of healing, damage, and range parameters.
const definition = {
    version: 1,
    operation: "piercingHealingArrow",
    healing: { mode: "percentMaxHealth", parameter: "healPercent", receivedBuffTicks: 60 },
    flight: { gravity: 0.14, ticks: 80, range: 48 },
    area: { ringInterval: 5, ringPoints: 20 },
    launch: { volume: 1, pitch: 0.78 },
    landing: { volume: 0.8, pitch: 1.35 },
} as const;
const hooks = { compileHealArrow: () => definition };
export default defineSkill({ id: "archer_heal_arrow_alpha", ...hooks });
