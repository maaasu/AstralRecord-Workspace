import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "safeDashWithNeutralLineAndDirectKillReceipt",
    strike: { range: "range", padding: "hitRadius", limit: "maxTargets", damage: "damageRatio" },
    track: { height: 0.9, spacing: 0.23 },
    slash: { radius: 2.2, halfAngle: 65, segments: 12, bands: 2, bandHeight: 0.14 },
    finish: { policy: "directKill", cooldownTicks: 1, ringRadius: 1.1, ringPoints: 24 },
    sound: { arrivalVolume: 0.85, arrivalPitch: 1.3, slashVolume: 0.8, slashPitch: 0.9,
        killVolume: 0.9, killPitch: 1.8 },
} as const;
const hooks = { compileGaleReaper: () => definition };
export default defineSkill({ id: "swordmaster_gale_reaper", ...hooks });
