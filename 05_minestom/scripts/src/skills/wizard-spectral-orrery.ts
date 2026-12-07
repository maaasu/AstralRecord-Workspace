import { defineSkill } from "@astralrecord/api";

const elements = ["FIRE", "ICE", "LIGHTNING"] as const;
const fullMask = (1 << elements.length) - 1;

function compileTransitions(): readonly number[] {
    const transitions: number[] = [];
    // The full chain is never retained: it is reset immediately when it reserves release.
    for (let previous = 0; previous < fullMask; previous++) {
        for (let incoming = 0; incoming <= fullMask; incoming++) {
            const added = incoming & ~previous;
            const combined = previous | incoming;
            const ready = added !== 0 && combined === fullMask;
            const retained = ready ? 0 : combined;
            // Lower 3 bits: retained chain, next 3: newly added cues, highest: reserve release.
            transitions.push(retained | (added << 3) | (ready ? 1 << 6 : 0));
        }
    }
    return transitions;
}

// Tick, owner/loadout, target validity, resource settlement and safe packet delivery are host-owned.
const hooks = {
    compileSpectralOrrery: () => ({
        version: 1,
        phase: "effectiveDirectMagicMobHit",
        elements,
        transitions: compileTransitions(),
        chain: { expiry: "afterWindow", start: "firstNewElement", delayedReleaseTicks: 1 },
        parameters: {
            window: { key: "chainWindowTicks", fallback: 200 },
            range: { key: "range", fallback: 24 },
            radius: { key: "radius", fallback: 2.5 },
            maxTargets: { key: "maxTargets", fallback: 3 },
            ratio: { key: "damageRatio", fallback: 0.40 },
        },
        settlement: { cost: "resolvedPassive", cooldown: "onSuccessfulSettlement", recursion: "suppress" },
        standardEffects: {
            charge: { y: -0.12, startRadius: 0.42, stepRadius: 0.15, points: 14,
                particles: ["FLAME", "SNOWFLAKE", "ELECTRIC_SPARK"] },
            release: { lowPoints: 26, highPoints: 18, highY: 0.45, highRadiusMultiplier: 0.7,
                particles: ["END_ROD", "ELECTRIC_SPARK"], sound: "block.amethyst_block.resonate",
                volume: 0.65, pitch: 1.5 },
            hitParticle: "ENCHANTED_HIT",
        },
    }),
};

export default defineSkill({ id: "wizard_spectral_orrery", ...hooks });
