import { defineSkill } from "@astralrecord/api";

const declaration = {
    version: 1,
    operation: "wallClippedWaveThenVisibleCone",
    damage: "magicNeutral",
    parameters: {
        range: { key: "range", fallback: 7 },
        angle: { key: "angle", fallback: 60 },
        ratio: { key: "damageRatio", fallback: 1.32 },
        limit: { key: "maxTargets", fallback: 6 },
    },
    visual: {
        forwardOffset: 0.35, verticalOffset: -0.25, minExtent: 0.5,
        firstRing: 1.8, secondRing: 3.6, points: 12,
        wave: "enchant", hit: "enchanted_hit",
        sound: "block.amethyst_block.chime", volume: 0.9, pitch: 1.35,
    },
} as const;

const hooks = { compileManaBurst: () => declaration };
export default defineSkill({ id: "adventurer_mana_burst", ...hooks });
