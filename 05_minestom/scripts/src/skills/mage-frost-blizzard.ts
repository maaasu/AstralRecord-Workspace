import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "advancingIceVortex",
    parameters: {
        damage: "damageRatio", radius: "radius", height: "height", speed: "movementSpeed",
        orbit: "orbitVelocity", inward: "inwardVelocity", vertical: "verticalVelocity",
        limit: "maxTargets", damageInterval: "damageIntervalTicks", duration: "durationTicks",
    },
    pattern: { startDistance: 2, clearance: 0.55, minSpawnDistance: 0.3, displays: 7,
        spiralEvery: 2, motionEvery: 4, floorOffset: -0.85, ringPoints: 16 },
    sound: { volume: 0.8, pitch: 0.65 },
} as const;
const hooks = { compileFrostBlizzard: () => definition };
export default defineSkill({ id: "mage_frost_blizzard", ...hooks });
