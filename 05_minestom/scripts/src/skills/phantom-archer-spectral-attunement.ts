import { defineSkill } from "@astralrecord/api";

// The host owns weapon/owner/target eligibility and the shared 3-stack, 120-tick mark.
const declaration = {
    version: 1,
    operation: "addSharedSpectralMark",
    phase: "effectiveNormalBowHit",
    presentation: "spectralResonance",
} as const;

const hooks = { compileSpectralAttunement: () => declaration };
export default defineSkill({ id: "phantom_archer_spectral_attunement", ...hooks });
