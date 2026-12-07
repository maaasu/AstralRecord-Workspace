import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "twoLiveAimSlashes",
    hit: { range: "range", angle: "angle", limit: "maxTargets", damage: "damageRatio" },
    first: { delayTicks: 1, particle: "PORTAL", rise: 0, pitch: 0.9 },
    follow: {
        interval: "intervalTicks", multiplier: "criticalMultiplier", condition: "anyFirstStrikeCritical",
        normal: { particle: "PORTAL", rise: 1.1, pitch: 1.4 },
        empowered: { particle: "CRIT", rise: 1.1, pitch: 1.4 },
    },
    shape: { bands: 2, segments: 12, halfAngle: 65, bandHeight: 0.14, volume: 0.8 },
} as const;
const hooks = { compileCrescentDuet: () => definition };
export default defineSkill({ id: "swordmaster_crescent_duet", ...hooks });
