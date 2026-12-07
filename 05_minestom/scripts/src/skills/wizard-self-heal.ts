import { defineSkill } from "@astralrecord/api";

type SelfHealDeclaration = Readonly<{
    schemaVersion: 1;
    phase: "selfHealBeforeSettlement";
    target: "self";
    percentKey: "healPercent";
    fallbackPercent: number;
    capPercent: number;
    initialRingParticle: "end_rod";
    initialRingRadius: number;
    initialRingPoints: number;
    initialPointParticle: "heart";
    initialPointHeight: number;
    recoveredLineParticle: "end_rod";
    recoveredLineHeight: number;
    recoveredLineStep: number;
    recoveredSound: "block.beacon.activate";
    recoveredSoundVolume: number;
    recoveredSoundPitch: number;
}>;

const declarative = {
    compileSelfHeal: (): SelfHealDeclaration => ({
        schemaVersion: 1,
        phase: "selfHealBeforeSettlement",
        target: "self",
        percentKey: "healPercent",
        fallbackPercent: 25, // Legacy fallback only. The normal value is read from the resolved API master.
        capPercent: 100,
        initialRingParticle: "end_rod",
        initialRingRadius: 0.8,
        initialRingPoints: 28,
        initialPointParticle: "heart",
        initialPointHeight: 1,
        recoveredLineParticle: "end_rod",
        recoveredLineHeight: 1.8,
        recoveredLineStep: 0.35,
        recoveredSound: "block.beacon.activate",
        recoveredSoundVolume: 0.4,
        recoveredSoundPitch: 1.45,
    }),
};

export default defineSkill({ id: "wizard_self_heal", ...declarative });
