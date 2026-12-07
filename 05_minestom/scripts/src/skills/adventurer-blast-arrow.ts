import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "impactAndInheritedBlast",
    parameters: {
        range: { key: "range", fallback: 14 },
        speed: { key: "projectileSpeed", fallback: 1.35 },
        padding: { key: "projectileHitRadius", fallback: 0.45 },
        radius: { key: "radius", fallback: 4.5 },
        damage: { key: "damageRatio", fallback: 1.74 },
        limit: { key: "maxTargets", fallback: 6 },
    },
    launch: { volume: 1.15, pitch: 0.9 },
    direct: { points: 18, hitVolume: 0.9, hitPitch: 0.85, blastVolume: 0.55, blastPitch: 1.65 },
    inherited: { points: 24, blastVolume: 0.9, blastPitch: 1 },
} as const;
const hooks = { compileBlastArrow: () => definition };
export default defineSkill({ id: "adventurer_blast_arrow", ...hooks });
