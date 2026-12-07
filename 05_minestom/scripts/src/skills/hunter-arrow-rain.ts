import { defineSkill } from "@astralrecord/api";

const definition = {
    version: 1,
    operation: "openingAndInheritedRain",
    parameters: {
        openingSpeed: { key: "openingSpeed", fallback: 1.6 },
        range: { key: "range", fallback: 18 },
        openingPadding: { key: "openingHitRadius", fallback: 0.45 },
        radius: { key: "radius", fallback: 3 },
        arrows: { key: "arrowCount", fallback: 45 },
        padding: { key: "rainHitRadius", fallback: 0.75 },
        ratios: { key: "damageRatios", opening: 0.84, rain: 0.36 },
    },
    opening: { gravity: 0.05, ticks: 24, volume: 1, pitch: 0.8 },
    rain: {
        gravity: 0.14, arrowsPerTick: 3, maximumArrows: 96, sourceHeight: 5, sourceRadius: 1.25,
        minJitter: -0.45, maxJitter: 0.46, minFlight: 10, maxFlightExclusive: 15,
        groundAbove: 6, groundBelow: 32, ringHeight: 0.08, ringMinimum: 16, ringDensity: 8,
    },
    shieldMultiplier: 0.1,
} as const;
const hooks = { compileArrowRain: () => definition };
export default defineSkill({ id: "hunter_arrow_rain", ...hooks });
