import { defineSkill } from "@astralrecord/api";

type DefenseRollup = Readonly<{
    schemaVersion: 1;
    phase: "incomingDefenseBeforeModifiers";
    sourceStat: "ATTACK";
    targetStat: "DEFENSE";
    operation: "add_nonnegative_scaled";
    multiplier: number;
}>;

const declarative = {
    compileDefense: (): DefenseRollup => ({
        schemaVersion: 1,
        phase: "incomingDefenseBeforeModifiers",
        sourceStat: "ATTACK",
        targetStat: "DEFENSE",
        operation: "add_nonnegative_scaled",
        multiplier: 0.2, // The legacy mechanic, not a duplicate of an API-master value.
    }),
};

// Only the trusted preparation path invokes this hook. The combat thread runs a compiled host operation.
export default defineSkill({ id: "paladin_defense_conversion", ...declarative });
