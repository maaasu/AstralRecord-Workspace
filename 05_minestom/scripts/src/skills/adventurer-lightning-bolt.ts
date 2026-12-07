import { defineSkill } from "@astralrecord/api";

const declaration = {
    version: 1,
    operation: "lightningProjectileAndShockedChain",
    tuning: { range: 14, damageRatio: 1.74, chainRadius: 5, chainDamageRatio: 0.48,
        maxChainTargets: 2, projectileSpeed: 2.8, projectileHitRadius: 0.45 },
    cues: { primaryVolume: 0.75, primaryPitch: 1.15, chainVolume: 0.55, chainPitch: 1.55, lineSpacing: 0.22 },
} as const;

const hooks = { compileLightningBolt: () => declaration };
export default defineSkill({ id: "adventurer_lightning_bolt", ...hooks });
