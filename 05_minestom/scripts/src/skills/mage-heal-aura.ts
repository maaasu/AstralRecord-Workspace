import { defineSkill } from "@astralrecord/api";

const schema = {
    schemaVersion: 1,
    phase: "healAuraBeforeSettlement",
    targeting: "inclusiveCylinder",
    order: "uuidLexicographic",
    baseAmount: "maxFlatOrCurrentHpPercent",
    parameters: {
        radius: { key: "radius", fallback: 4 },
        height: { key: "height", fallback: 3 },
        minimum: { key: "healAmount", fallback: 5 },
        percent: { key: "healPercent", fallback: 1 },
    },
    before: [
        { visual: "ringAtCasterFeet", particle: "end_rod", points: 32, radius: "resolvedRadius" },
        { visual: "pointAboveCaster", particle: "heart", height: 1 },
    ],
    afterApplied: { visual: "pointAboveTarget", particle: "heart", height: 1 },
} as const;

type Point = Readonly<{ x: number; y: number; z: number }>;
type Target = Readonly<{ id: string; instance: string; position: Point; online: boolean; dead: boolean }>;
type BaseHealing = Readonly<{ minimum: number; percent: number }>;
type Input = Readonly<{
    instance: string;
    feet: Point;
    parameters: Readonly<Record<string, unknown>>;
    candidates: readonly Target[];
}>;
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Only resolved numeric REST values are accepted; fallbacks reproduce Cast.positive. */
function positive(values: Input["parameters"], rule: typeof schema.parameters[keyof typeof schema.parameters]): number {
    const value = values[rule.key];
    return typeof value === "number" && Number.isFinite(value) && value > 0 ? value : rule.fallback;
}

/** Pure candidate plan, not permission or healing. Consume once using current host-owned player state. */
export function planHealAura(input: Input) {
    const radius = positive(input.parameters, schema.parameters.radius);
    const height = positive(input.parameters, schema.parameters.height);
    const healing: BaseHealing = {
        minimum: positive(input.parameters, schema.parameters.minimum),
        percent: positive(input.parameters, schema.parameters.percent),
    };
    const targets = new Set<string>();
    for (const target of input.candidates) {
        if (!target.online || target.dead || target.instance !== input.instance || !uuid.test(target.id)) continue;
        const dx = target.position.x - input.feet.x;
        const dy = target.position.y - input.feet.y;
        const dz = target.position.z - input.feet.z;
        if (dx * dx + dz * dz <= radius * radius && Math.abs(dy) <= height) targets.add(target.id);
    }
    return {
        accepted: true,
        // Initial effects occur even when there is no eligible or healed target.
        before: [
            { ...schema.before[0], radius },
            schema.before[1],
        ],
        targets: Array.from(targets).sort(),
        healing,
        afterApplied: schema.afterApplied,
    } as const;
}

/**
 * Read target current HP immediately before attempting each target, not MAX_HEALTH or a cast-start HP snapshot.
 * Shared host healing owns caster/recipient stat lookups, blocking, clamping, event credit and resulting visuals.
 */
export function healAuraBaseAmount(plan: BaseHealing, currentHp: number): number {
    return Math.max(plan.minimum, currentHp * plan.percent / 100);
}

const declarative = {
    // The eventual host loads the declaration off tick; it need not call a script per target.
    compileHealAura: () => schema,
};
export default defineSkill({ id: "mage_heal_aura", ...declarative });
