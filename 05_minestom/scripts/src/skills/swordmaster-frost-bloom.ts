import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "instantFrostAndShockBurst",
    strike: { radius: "radius", limit: "maxTargets", damage: "damageRatio", bonus: "shockBonusRatio" },
    condition: { apply: "CHILLED", trigger: "SHOCKED", chance: "conditionChance", duration: "conditionTicks" },
    bloom: { height: 0.6, points: 36, volume: 0.9, pitch: 0.7 },
    bonus: { radius: 0.8, points: 16 },
} as const;
const hooks = { compileFrostBloom: () => definition };
export default defineSkill({ id: "swordmaster_frost_bloom", ...hooks });
