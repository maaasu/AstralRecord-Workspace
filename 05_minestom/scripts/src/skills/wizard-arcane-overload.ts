import { defineSkill } from "@astralrecord/api";

// The host supplies the release-time mana ratio before settlement and resolves the current ground target.
const definition = {
    version: 1,
    operation: "immediateNeutralMagicGroundBurst",
    manaPolicy: "atLeastThresholdBeforeSettlement",
    parameters: {
        threshold: { key: "manaThreshold", fallback: 0.6 },
        ratio: { key: "damageRatio", fallback: 3.8 },
        multiplier: { key: "empoweredMultiplier", fallback: 1.4 },
        radius: { key: "radius", fallback: 3.5 },
        limit: { key: "maxTargets", fallback: 5 },
        range: { key: "range", fallback: 16 },
    },
    blast: { particle: "explosion", height: 0.45, sound: "block.amethyst_block.resonate",
        volume: 1.1, normalPitch: 0.8, empoweredPitch: 1.3 },
    waves: { frames: 4, interval: 2, primaryPoints: 24, secondaryPoints: 18, secondaryHeight: 0.24,
        secondaryScale: 0.78, normal: "enchant", empowered: "end_rod", secondary: "enchanted_hit" },
} as const;

const hooks = { compileArcaneOverload: () => definition };
export default defineSkill({ id: "wizard_arcane_overload", ...hooks });
