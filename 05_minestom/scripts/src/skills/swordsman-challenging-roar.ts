import { defineSkill } from "@astralrecord/api";

// The runtime owns target queries and taunt settlement; the script declares the pulse schedule.
const definition = {
    version: 1,
    operation: "repeatedAreaTaunt",
    parameters: {
        radius: { key: "radius", fallback: 8 },
        height: { key: "height", fallback: 8 },
        limit: { key: "maxTargets", fallback: 24 },
        duration: { key: "durationTicks", fallback: 80 },
        visualInterval: { key: "visualIntervalTicks", fallback: 5 },
        tauntInterval: { key: "tauntIntervalTicks", fallback: 20 },
        hold: { key: "tauntHoldTicks", fallback: 21 },
    },
    visuals: { centerOffset: 1, viewerDistance: 32 },
    sound: { volume: 1.35, pitch: 0.85 },
} as const;
const hooks = { compileChallengingRoar: () => definition };
export default defineSkill({ id: "swordsman_challenging_roar", ...hooks });
