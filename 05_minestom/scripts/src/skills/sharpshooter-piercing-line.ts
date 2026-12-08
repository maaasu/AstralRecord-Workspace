import { defineSkill } from "@astralrecord/api";

// Only the typed cast descriptor is evaluated by Graal; the host owns flight and hit handling.
const definition = {
    version: 1,
    operation: "directAndInheritedPiercingLine",
    parameters: {
        range: { key: "range", fallback: 23 },
        speed: { key: "projectileSpeed", fallback: 2 },
        padding: { key: "projectileHitRadius", fallback: 0.55 },
        damage: { key: "damageRatio", fallback: 1.5 },
        decay: { key: "pierceDecay", fallback: 0.8 },
        maxHits: { key: "maxHits", fallback: 3 },
    },
    direct: { volume: 1, pitch: 0.8, impactRadius: 0.55, impactPoints: 12, impactVolume: 0.8, pitchStep: 0.13 },
    inherited: { advance: 0.1, impactRadius: 0.3, impactPoints: 8 },
} as const;

const hooks = { compilePiercingLine: () => definition };
export default defineSkill({ id: "sharpshooter_piercing_line", ...hooks });
