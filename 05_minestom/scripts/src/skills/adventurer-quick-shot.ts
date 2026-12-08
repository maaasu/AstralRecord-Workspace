import { defineSkill } from "@astralrecord/api";

// Legacy direct fire uses fixed values; the normal-arrow mastery still reads its own master parameters.
const definition = {
    version: 1,
    operation: "fixedSingleRangedShot",
    shot: { range: 12, speed: 2.2, padding: 0.45, damage: 2.25 },
    sound: { volume: 0.8, pitch: 1.25 },
} as const;
const hooks = { compileQuickShot: () => definition };
export default defineSkill({ id: "adventurer_quick_shot", ...hooks });
