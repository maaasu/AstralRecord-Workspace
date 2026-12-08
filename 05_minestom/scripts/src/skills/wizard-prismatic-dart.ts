import { defineSkill } from "@astralrecord/api";

// Compile once off tick. The shared Minestom projectile owns collisions, ticks and live authorization.
const declaration = {
    version: 1,
    operation: "singleNeutralMagicProjectile",
    parameters: {
        range: { key: "range", fallback: 16 },
        ratio: { key: "damageRatio", fallback: 1.4 },
        speed: { key: "projectileSpeed", fallback: 1.6 },
        padding: { key: "hitRadius", fallback: 0.3 },
    },
    before: [
        { particle: "enchant", forward: 0, radius: 0.4 },
        { particle: "end_rod", forward: 0.25, radius: 0.23 },
    ],
    projectile: { trail: "enchant", contact: "enchanted_hit" },
    afterDamage: {
        particle: "enchant", radius: 0.45,
        sound: "block.amethyst_block.break", volume: 0.60, pitch: 1.55,
    },
} as const;

const hooks = { compilePrismaticDart: () => declaration };
export default defineSkill({
    id: "wizard_prismatic_dart",
    ...hooks,
});
