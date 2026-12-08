import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "launchSneakDiveThenImpact",
    movement: { horizontal: "launchHorizontalVelocity", vertical: "launchVerticalVelocity",
        dive: "diveVelocity", timeout: "maxFlightTicks" },
    flight: { trigger: "airborneSneakPressed", impact: "groundAfterDive", timeoutWins: true },
    impact: { radius: "radius", damage: "damageRatio", slow: "movementSpeedReduction",
        slowTicks: "movementSpeedDebuffDurationTicks" },
    trail: { groundRise: 2, groundDrop: 4, floorGap: 0.05, cloudPoints: 20, critPoints: 12, critScale: 0.65 },
    diveSound: { volume: 1, pitch: 0.55 },
    impactSound: { volume: 0.9, pitch: 0.67 },
} as const;
const hooks = { compileExeptStamp: () => definition };
export default defineSkill({ id: "swordsman_exept_stamp", ...hooks });
